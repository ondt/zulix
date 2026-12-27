package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reaction
import java.util.TreeMap
import java.util.TreeSet

/**
 * Keeps the messages in memory, for tests and for when the phone's database can't be opened.
 * Behaves like the SQLite one, which the shared contract tests check, but a failed
 * transaction isn't rolled back.
 */
class InMemoryMessageDb : MessageDb {
    private val messages = TreeMap<Long, StoredMessage>()
    private val byConversation = HashMap<String, TreeSet<Long>>()

    private val spans = HashMap<String, Spans>()
    private val receivedFrom = HashMap<Int, Long>()
    private val opened = HashMap<String, Long>()
    private var meta: HistoryMeta? = null
    private var queues: SavedQueues? = null
    private val journal = TreeMap<Long, String>()

    private var depth = 0
    private val touched = HashSet<String>()
    private val changes = ChangeCollector()

    @Synchronized override fun <T> transaction(block: () -> T): T {
        depth++
        try {
            return block()
        } finally {
            if (--depth == 0) {
                touched.forEach(changes::conversationChanged)
                touched.clear()
            }
        }
    }

    @Synchronized override fun takeChanges(): DbChanges = changes.take()

    @Synchronized override fun meta() = meta

    @Synchronized override fun setMeta(meta: HistoryMeta) {
        this.meta = meta
    }

    @Synchronized override fun queues() = queues

    @Synchronized override fun setQueues(queues: SavedQueues?) {
        this.queues = queues
    }

    @Synchronized override fun journal(after: Long): Map<Long, String> = journal.tailMap(after, false).toMap()

    @Synchronized override fun journalSize() = journal.size

    @Synchronized override fun addToJournal(events: Map<Long, String>) = journal.putAll(events)

    @Synchronized override fun trimJournal(upTo: Long?) {
        if (upTo == null) journal.clear() else journal.headMap(upTo, true).clear()
    }

    // region Writing messages

    private fun put(message: StoredMessage, cameAgain: Boolean = false) {
        val old = messages.put(message.id, message)
        val key = MessageCodec.key(message.conversation)
        if (old == null) {
            changes.inserted(message.id, message.conversation, message.flags)
        } else {
            changes.updated(message.id)
            val oldKey = MessageCodec.key(old.conversation)
            if (oldKey != key) {
                byConversation[oldKey]?.remove(message.id)
                touched += oldKey
                if (cameAgain) {
                    changes.foundMoved(message.id, oldKey, message.conversation)
                } else {
                    changes.moved(message.id, message.conversation)
                }
            }
        }
        byConversation.getOrPut(key, ::TreeSet) += message.id
        touched += key
    }

    private fun remove(id: Long) {
        val old = messages.remove(id) ?: return
        val key = MessageCodec.key(old.conversation)
        byConversation[key]?.let { ids ->
            ids -= id
            if (ids.isEmpty()) byConversation -= key
        }
        touched += key
        changes.deleted(id)
    }

    private fun change(id: Long, change: (StoredMessage) -> StoredMessage) {
        val old = messages[id] ?: return
        val new = change(old)
        if (new != old) put(new)
    }

    @Synchronized override fun upsert(messages: Collection<StoredMessage>) = transaction {
        messages.forEach { put(it, cameAgain = true) }
    }

    @Synchronized override fun replace(range: LongRange, messages: Collection<StoredMessage>) = transaction {
        if (!range.isEmpty()) {
            val kept = messages.mapTo(HashSet()) { it.id }
            this.messages.subMap(range.first, true, range.last, true).values
                .filter { it.id !in kept && !it.isHistorical }
                .map { it.id }
                .forEach(::remove)
        }
        messages.forEach { put(it, cameAgain = true) }
    }

    private val StoredMessage.isHistorical get() = flags and MessageFlags.HISTORICAL != 0

    @Synchronized override fun deleteRange(range: LongRange) = transaction {
        if (!range.isEmpty()) messages.subMap(range.first, true, range.last, true).keys.toList().forEach(::remove)
    }

    @Synchronized override fun delete(ids: Collection<Long>) = transaction { ids.forEach(::remove) }

    @Synchronized override fun move(ids: Collection<Long>, move: Move) = transaction {
        for (id in ids) {
            change(id) {
                it.copy(
                    conversation = move.to,
                    movedAt = move.movedAt ?: it.movedAt,
                    topicLinks = if (move.replacesTopicLinks) move.topicLinks else it.topicLinks,
                )
            }
        }
    }

    @Synchronized override fun edit(id: Long, edit: ContentEdit) = transaction {
        change(id) {
            it.copy(
                content = edit.content,
                isMeMessage = edit.isMeMessage ?: it.isMeMessage,
                editedAt = edit.editedAt ?: it.editedAt,
                flags = if (edit.contentFlags == null) {
                    it.flags
                } else {
                    it.flags and MessageFlags.FROM_CONTENT.inv() or (edit.contentFlags and MessageFlags.FROM_CONTENT)
                },
            )
        }
    }

    @Synchronized override fun setReactions(id: Long, reactions: List<Reaction>) = transaction {
        change(id) { it.copy(reactions = reactions) }
    }

    @Synchronized override fun setSubmessages(id: Long, submessages: String?) = transaction {
        change(id) { it.copy(submessages = submessages) }
    }

    @Synchronized override fun setFlags(ids: Collection<Long>?, mask: Int, on: Boolean) = transaction {
        for (id in ids ?: messages.keys.toList()) {
            change(id) {
                it.copy(flags = if (on) it.flags or mask else it.flags and mask.inv())
            }
        }
    }

    // endregion

    // region Reading

    @Synchronized override fun get(ids: Collection<Long>) = ids.toSortedSet().mapNotNull(messages::get)

    @Synchronized override fun count(from: Long) = messages.tailMap(from, true).size

    @Synchronized override fun newestId(): Long? = messages.lastEntry()?.key

    @Synchronized override fun oldest(from: Long): StoredMessage? = messages.ceilingEntry(from)?.value

    @Synchronized override fun allIds(): LongArray = messages.keys.toLongArray()

    @Synchronized override fun timestamp(id: Long): Long? = messages[id]?.timestamp

    @Synchronized override fun conversations(keys: Collection<String>?): List<ListedConversation> =
        (if (keys == null) byConversation.values else keys.mapNotNull(byConversation::get)).filter { it.isNotEmpty() }.map { ids ->
            val newestFirst = ids.descendingSet().map(messages::getValue)
            val newest = newestFirst.first()
            ListedConversation(
                newest.conversation,
                newest.id,
                newest.timestamp,
                newest.senderId,
                newest.senderName,
                StoredMessage.previewOf(newest.content),
                newestFirst.map { it.senderId }.distinct(),
                newest.topicLinks,
            )
        }

    @Synchronized override fun reacted(from: Long) = messages.tailMap(from, true).values.filter { it.reactions.isNotEmpty() }.map {
        ReactedMessage(it.id, it.conversation, it.reactions)
    }

    @Synchronized override fun linkingIds() = linking(messages.keys).map { it.id }.sortedDescending()

    @Synchronized override fun linking(ids: Collection<Long>) = ids.mapNotNull(messages::get).mapNotNull { message ->
        val topic = message.conversation as? Conversation.Topic
        if (topic == null || "#narrow/" !in message.content) return@mapNotNull null
        LinkingMessage(message.id, topic, message.senderId, message.content)
    }

    @Synchronized override fun places(ids: Collection<Long>) = ids.mapNotNull(messages::get).map {
        MessagePlace(it.id, it.conversation, it.senderId)
    }

    @Synchronized override fun senders(keys: Collection<String>?): List<ConversationSender> =
        (if (keys == null) byConversation.values else keys.mapNotNull(byConversation::get))
            .flatMap { ids -> ids.map(messages::getValue) }
            .groupBy { it.conversation to it.senderId }
            .map { (key, list) -> ConversationSender(list.last().conversation, key.second, list.maxOf { it.id }) }

    @Synchronized override fun idsWithFlags(mask: Int, set: Boolean, ids: Collection<Long>?): List<Long> =
        (if (ids == null) messages.values else get(ids)).filter { (it.flags and mask != 0) == set }.map { it.id }

    @Synchronized
    override fun ids(filter: RowFilter, from: Long, to: Long, descending: Boolean, limit: Int, unreadOnly: Boolean): List<Long> {
        if (from > to) return emptyList()
        val range = messages.subMap(from, true, to, true).values
        return (if (descending) range.reversed() else range).asSequence()
            .filter { filter.matches(it) && (!unreadOnly || it.flags and MessageFlags.READ == 0) }
            .take(limit).map { it.id }.toList()
    }

    @Synchronized override fun count(filter: RowFilter, from: Long, to: Long): Int =
        if (from > to) 0 else messages.subMap(from, true, to, true).values.count { filter.matches(it) }

    private fun RowFilter.matches(message: StoredMessage): Boolean = when (this) {
        is RowFilter.InConversation -> MessageCodec.key(message.conversation) == key
        is RowFilter.InChannel -> (message.conversation as? Conversation.Topic)?.channelId == channelId
        RowFilter.Mentions -> message.flags and MessageFlags.MENTIONS != 0
        RowFilter.Starred -> message.flags and MessageFlags.STARRED != 0
        is RowFilter.Reactions -> message.senderId == senderId && message.reactions.isNotEmpty()
        is RowFilter.SentBy -> message.senderId == senderId
        RowFilter.AllDirect -> message.conversation is Conversation.Direct
        RowFilter.All -> true
    }

    // endregion

    @Synchronized override fun receivedFrom(): Map<Int, Long> = receivedFrom.toMap()

    @Synchronized override fun setReceivedFrom(channelId: Int, from: Long?) {
        if (from == null) receivedFrom -= channelId else receivedFrom[channelId] = from
    }

    @Synchronized override fun opened(limit: Int): List<String> = opened.entries.sortedByDescending { it.value }.take(limit).map { it.key }

    @Synchronized override fun touch(key: String, at: Long, keep: Int) {
        opened[key] = at
        opened.entries.sortedByDescending { it.value }.drop(keep).forEach { opened -= it.key }
    }

    /** By channel: its topics by [ListedTopic.key], and whether the list is stale. */
    private val topics = HashMap<Int, Pair<LinkedHashMap<String, ListedTopic>, Boolean>>()

    @Synchronized override fun topicList(channelId: Int): TopicList? = topics[channelId]?.let { (byKey, stale) ->
        TopicList(byKey.values.sortedWith(compareByDescending<ListedTopic> { it.maxId }.thenBy { it.key }), stale)
    }

    @Synchronized override fun setTopicList(channelId: Int, list: TopicList?) {
        if (list == null) {
            topics -= channelId
        } else {
            topics[channelId] = LinkedHashMap(list.topics.associateBy { it.key }) to list.isStale
        }
    }

    @Synchronized override fun setTopicMax(channelId: Int, name: String, maxId: Long, raiseOnly: Boolean) {
        val (byKey, _) = topics[channelId] ?: return
        val key = name.lowercase()
        val old = byKey[key]
        if (old == null) {
            byKey[key] = ListedTopic(name, maxId)
        } else if (!raiseOnly || maxId > old.maxId) {
            byKey[key] = old.copy(maxId = maxId)
        }
    }

    @Synchronized override fun removeTopic(channelId: Int, name: String) {
        topics[channelId]?.first?.remove(name.lowercase())
    }

    @Synchronized override fun topicsWithMaxIn(ids: Collection<Long>): List<Pair<Int, ListedTopic>> {
        val wanted = ids.toHashSet()
        return topics.flatMap { (channelId, list) -> list.first.values.filter { it.maxId in wanted }.map { channelId to it } }
    }

    @Synchronized override fun markTopicListsStale(channelIds: Collection<Int>?) {
        for (channelId in channelIds ?: topics.keys.toList()) topics[channelId]?.let { topics[channelId] = it.first to true }
    }

    @Synchronized override fun spans(): Map<String, Spans> = spans.toMap()

    @Synchronized override fun setSpans(narrow: String, spans: Spans) {
        if (spans.isEmpty()) this.spans -= narrow else this.spans[narrow] = spans
    }

    /** For tests. */
    @Synchronized fun ids(): List<Long> = messages.keys.toList()

    @Synchronized override fun clear() = transaction {
        messages.keys.toList().forEach(::remove)
        spans.clear()
        receivedFrom.clear()
        opened.clear()
        topics.clear()
        meta = null
        queues = null
        journal.clear()
    }
}
