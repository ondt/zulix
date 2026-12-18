package dev.ondt.zulix.core.store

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
    /** The newest message of each conversation, as the database's conversation table. */
    private val newest = HashMap<String, Long>()
    private val spans = HashMap<String, Spans>()
    private var meta: HistoryMeta? = null
    private var queues: SavedQueues? = null

    private var depth = 0
    private val touched = HashSet<String>()
    private val changes = ChangeCollector()

    @Synchronized override fun <T> transaction(block: () -> T): T {
        depth++
        try {
            return block()
        } finally {
            if (--depth == 0) updateNewest()
        }
    }

    @Synchronized override fun takeChanges(): DbChanges = changes.take()

    private fun updateNewest() {
        for (key in touched) {
            changes.conversationTouched(key)
            val id = byConversation[key]?.lastOrNull()
            val old = if (id == null) newest.remove(key) else newest.put(key, id)
            if (old != id) changes.conversationChanged(key)
        }
        touched.clear()
    }

    @Synchronized override fun meta() = meta
    @Synchronized override fun setMeta(meta: HistoryMeta) { this.meta = meta }
    @Synchronized override fun queues() = queues
    @Synchronized override fun setQueues(queues: SavedQueues?) { this.queues = queues }

    // region Writing messages

    private fun put(message: StoredMessage) {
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
                changes.moved(message.id, message.conversation)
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

    @Synchronized override fun upsert(messages: Collection<StoredMessage>) = transaction { messages.forEach(::put) }

    @Synchronized override fun replace(range: LongRange, messages: Collection<StoredMessage>) = transaction {
        if (!range.isEmpty()) {
            val kept = messages.mapTo(HashSet()) { it.id }
            this.messages.subMap(range.first, true, range.last, true).values
                .filter { it.id !in kept && !it.isHistorical }
                .map { it.id }
                .forEach(::remove)
        }
        messages.forEach(::put)
    }

    private val StoredMessage.isHistorical get() = (flags ?: 0) and MessageFlags.HISTORICAL != 0

    @Synchronized override fun deleteRange(range: LongRange) = transaction {
        if (!range.isEmpty()) messages.subMap(range.first, true, range.last, true).keys.toList().forEach(::remove)
    }

    @Synchronized override fun delete(ids: Collection<Long>) = transaction { ids.forEach(::remove) }

    @Synchronized override fun move(ids: Collection<Long>, move: Move) = transaction {
        for (id in ids) change(id) {
            it.copy(conversation = move.to, movedAt = move.movedAt ?: it.movedAt,
                topicLinks = if (move.replacesTopicLinks) move.topicLinks else it.topicLinks)
        }
    }

    @Synchronized override fun edit(id: Long, edit: ContentEdit) = transaction {
        change(id) {
            if (it.content == null) it.copy(preview = edit.preview)
            else it.copy(
                content = edit.content,
                preview = edit.preview,
                isMeMessage = edit.isMeMessage ?: it.isMeMessage,
                editedAt = edit.editedAt ?: it.editedAt,
                flags = if (edit.contentFlags == null || it.flags == null) it.flags
                    else it.flags and MessageFlags.FROM_CONTENT.inv() or (edit.contentFlags and MessageFlags.FROM_CONTENT),
            )
        }
    }

    @Synchronized override fun setReactions(id: Long, reactions: List<Reaction>) = transaction {
        change(id) { it.copy(reactions = reactions) }
    }

    @Synchronized override fun setFlags(ids: Collection<Long>?, mask: Int, on: Boolean) = transaction {
        for (id in ids ?: messages.keys.toList()) change(id) {
            val flags = it.flags ?: 0
            it.copy(flags = if (on) flags or mask else flags and mask.inv())
        }
    }

    // endregion

    // region Reading

    @Synchronized override fun get(ids: Collection<Long>) = ids.toSortedSet().mapNotNull(messages::get)
    @Synchronized override fun count(from: Long) = messages.tailMap(from, true).size
    @Synchronized override fun newestId(): Long? = messages.lastEntry()?.key
    @Synchronized override fun oldest(from: Long): StoredMessage? = messages.ceilingEntry(from)?.value

    @Synchronized override fun nthNewestId(n: Int): Long? =
        messages.descendingKeySet().asSequence().drop(n).firstOrNull()

    @Synchronized override fun firstIdSince(from: Long, timestamp: Long): Long? =
        messages.tailMap(from, true).values.firstOrNull { it.timestamp >= timestamp }?.id

    @Synchronized override fun newestByConversation(keys: Collection<String>?): List<StoredMessage> =
        (if (keys == null) newest.values else keys.mapNotNull(newest::get))
            .map { messages.getValue(it).copy(content = null, submessages = null) }
            .sortedByDescending { it.id }

    @Synchronized override fun reacted(from: Long) =
        messages.tailMap(from, true).values.filter { it.reactions.isNotEmpty() }.map { ReactedMessage(it.id, it.conversation, it.reactions) }

    @Synchronized override fun senders(keys: Collection<String>?): List<ConversationSender> =
        (if (keys == null) byConversation.values else keys.mapNotNull(byConversation::get))
            .flatMap { ids -> ids.map(messages::getValue) }
            .groupBy { it.conversation to it.senderId }
            .map { (key, list) -> ConversationSender(list.last().conversation, key.second, list.maxOf { it.id }) }

    @Synchronized override fun idsWithFlags(mask: Int, set: Boolean): List<Long> =
        messages.values.filter { it.flags != null && (it.flags and mask != 0) == set }.map { it.id }

    @Synchronized override fun idsWithUnknownFlags(): List<Long> = messages.values.filter { it.flags == null }.map { it.id }

    // endregion

    @Synchronized override fun spans(): Map<String, Spans> = spans.toMap()

    @Synchronized override fun setSpans(narrow: String, spans: Spans) {
        if (spans.isEmpty()) this.spans -= narrow else this.spans[narrow] = spans
    }

    /** For tests. */
    @Synchronized fun ids(): List<Long> = messages.keys.toList()

    @Synchronized override fun clear() = transaction {
        messages.keys.toList().forEach(::remove)
        spans.clear()
        meta = null
        queues = null
    }
}
