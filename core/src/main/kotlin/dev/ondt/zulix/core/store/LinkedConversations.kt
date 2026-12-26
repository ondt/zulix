package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** A topic at the other end of a link, and the message to open it at: the one linked to, or the one with the link in it. */
data class LinkedConversation(val topic: Conversation.Topic, val messageId: Long?)

/** The topics that a topic's messages link to, and those with links to it. */
data class LinkedConversations(val linksTo: List<LinkedConversation>, val linkedFrom: List<LinkedConversation>) {
    fun isEmpty() = linksTo.isEmpty() && linkedFrom.isEmpty()
}

/** A saved channel message with links to messages in its [content]. */
class LinkingMessage(val id: Long, val topic: Conversation.Topic, val senderId: Int, val content: String)

/** Where a saved message is. */
class MessagePlace(val id: Long, val conversation: Conversation, val senderId: Int)

/**
 * The links between topics in the saved messages, kept in memory as the web app does (message_store.ts save_topic_links), so
 * that a topic's sheet knows at once whether there are any. Like there, links in direct messages, from and to people you
 * muted, and to a channel as a whole don't count.
 *
 * [start] collects them once, the newest first and some at a time. From then on, [onChange] takes what each commit of the store
 * changed, which is looked at after what was read before it. Who's muted and which channels there are is only asked in [of].
 */
class ConversationLinks internal constructor(private val store: MessageStore, private val onError: (Throwable) -> Unit) {
    private class Link(val to: Conversation.Topic, val messageId: Long?, val isToMessage: Boolean)

    private class Source(val id: Long, val topic: Conversation.Topic, val senderId: Int, val links: List<Link>) {
        /** The topics it's in [byTopic] under. */
        var topics: Set<Conversation.Topic> = emptySet()
    }

    // All guarded by [lock], which is only held for a moment.
    private val lock = Any()
    private val sources = HashMap<Long, Source>()

    /** The messages in a topic with links, and those with links to it. */
    private val byTopic = HashMap<Conversation.Topic, MutableSet<Source>>()

    /** Messages that links name, saved or not, with those that name them. */
    private val named = HashMap<Long, MutableSet<Source>>()

    /** Where those of [named] are that are saved, which tells where their topics are now. */
    private val places = HashMap<Long, MessagePlace>()

    /** Messages to look at again, as of their last commit. Null for those without links by now, or gone. */
    private val changed = LinkedHashMap<Long, LinkingMessage?>()
    private var isStarted = false

    /** Counts the times it started over. */
    private var round = 0

    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Starts collecting them on [dispatcher], unless it did before. */
    fun start(scope: CoroutineScope, dispatcher: CoroutineDispatcher, realmUrl: String, selfUserId: Int) {
        synchronized(lock) {
            if (isStarted) return
            isStarted = true
        }
        scope.launch(dispatcher) {
            while (true) {
                try {
                    collect(realmUrl, selfUserId)
                } catch (e: StoreException) {
                    onError(e)
                    startOver()
                    // Only once something else is written: until then, it would fail again.
                    wake.tryReceive()
                    wake.receive()
                }
            }
        }
    }

    /** Collects all, and what changes meanwhile and afterwards. Returns when all of it is to be done again. */
    private suspend fun collect(realmUrl: String, selfUserId: Int) {
        val current = synchronized(lock) { round }
        val all = ArrayDeque(store.read { linkingIds() }.chunked(AT_ONCE))
        while (true) {
            val again = synchronized(lock) {
                if (round != current) return
                changed.entries.take(AT_ONCE).associate { it.key to it.value }.also { changed.keys.removeAll(it.keys) }
            }
            if (again.isNotEmpty()) {
                look(again.keys, again.values.filterNotNull(), current, realmUrl, selfUserId)
                continue
            }
            val ids = all.removeFirstOrNull()
            if (ids == null) wake.receive() else look(ids, store.read { linking(ids) }, current, realmUrl, selfUserId)
        }
    }

    /** Takes [messages], which are those of [ids] with links in them, in place of what was known of [ids]. */
    private suspend fun look(ids: Collection<Long>, messages: List<LinkingMessage>, current: Int, realmUrl: String, selfUserId: Int) {
        val found = messages.map { message ->
            Source(message.id, message.topic, message.senderId, linksIn(message.content, realmUrl, selfUserId))
        }.filter { it.links.isNotEmpty() }
        val asked = synchronized(lock) { ids.filterTo(HashSet()) { it in named } }
        for (source in found) source.links.mapNotNullTo(asked) { it.messageId }
        val placed = if (asked.isEmpty()) emptyList() else store.read { places(asked) }
        synchronized(lock) {
            if (round != current) return
            for (id in ids) sources.remove(id)?.let(::remove)
            for (source in found) {
                sources[source.id] = source
                for (link in source.links) link.messageId?.let { named.getOrPut(it, ::HashSet) += source }
            }
            places.keys.removeAll(asked)
            placed.filter { it.id in named }.associateByTo(places) { it.id }
            (found + asked.flatMap { named[it].orEmpty() }).toSet().forEach(::file)
        }
    }

    private fun linksIn(content: String, realmUrl: String, selfUserId: Int): List<Link> = LINK.findAll(content).mapNotNull { match ->
        val url = match.groupValues[1].replace("&amp;", "&")
        val link = parseInternalLink(url, realmUrl, selfUserId)
        val topic = (link?.narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic ?: return@mapNotNull null
        // A link "with" a message is to the topic, wherever that message is now.
        Link(topic, link.messageId, isToMessage = link.isToMessage)
    }.toList()

    /** Where a link leads now, or null if that's a direct conversation. */
    private fun target(link: Link): Conversation.Topic? {
        val place = link.messageId?.let(places::get) ?: return link.to
        return place.conversation as? Conversation.Topic
    }

    /** Puts [source] in [byTopic] where it belongs now. */
    private fun file(source: Source) {
        unfile(source)
        source.topics = source.links.mapNotNullTo(hashSetOf(source.topic), ::target)
        for (topic in source.topics) byTopic.getOrPut(topic, ::HashSet) += source
    }

    private fun unfile(source: Source) {
        for (topic in source.topics) {
            val there = byTopic[topic] ?: continue
            there -= source
            if (there.isEmpty()) byTopic -= topic
        }
    }

    private fun remove(source: Source) {
        unfile(source)
        for (id in source.links.mapNotNull { it.messageId }) {
            val naming = named[id] ?: continue
            naming -= source
            if (naming.isEmpty()) {
                named -= id
                places -= id
            }
        }
    }

    /** The store committed [changes] to [db], or it isn't known what, if null. On the store's thread. */
    internal fun onChange(changes: DbChanges?, db: MessageDb) {
        if (changes == null) return startOver()
        if (!synchronized(lock) { isStarted }) return
        val ids = changes.inserted.keys + changes.updated + changes.deleted
        if (ids.isEmpty()) return
        val linking = try {
            db.linking(ids).associateBy { it.id }
        } catch (e: Exception) {
            onError(e)
            return startOver()
        }
        synchronized(lock) { ids.associateWithTo(changed, linking::get) }
        wake.trySend(Unit)
    }

    /** Forgets all of them, and collects them again if it had started. */
    internal fun startOver() {
        synchronized(lock) {
            round++
            sources.clear()
            byTopic.clear()
            named.clear()
            places.clear()
            changed.clear()
        }
        wake.trySend(Unit)
    }

    /** The links from and to [topic] that were collected so far, the oldest first. Quick enough for the main thread. */
    fun of(topic: Conversation.Topic, realm: RealmState): LinkedConversations = synchronized(lock) {
        val linksTo = LinkedHashMap<Conversation.Topic, LinkedConversation>()
        val linkedFrom = LinkedHashMap<Conversation.Topic, LinkedConversation>()
        for (source in byTopic[topic].orEmpty().sortedBy { it.id }) {
            if (source.senderId in realm.mutedUserIds || realm.channel(source.topic.channelId) == null) continue
            for (link in source.links) {
                val to = target(link) ?: continue
                if (to == source.topic || realm.channel(to.channelId) == null) continue
                if (link.isToMessage && link.messageId?.let(places::get)?.senderId in realm.mutedUserIds) continue
                if (source.topic == topic) {
                    linksTo.getOrPut(to) { LinkedConversation(to, link.messageId.takeIf { link.isToMessage }) }
                }
                if (to == topic) linkedFrom.getOrPut(source.topic) { LinkedConversation(source.topic, source.id) }
            }
        }
        LinkedConversations(linksTo.values.toList(), linkedFrom.values.toList())
    }

    private companion object {
        val LINK = Regex("href=\"([^\"]*#narrow/[^\"]*)\"")

        /** Few enough that a screen that reads from the store hardly waits for it. */
        const val AT_ONCE = 200
    }
}
