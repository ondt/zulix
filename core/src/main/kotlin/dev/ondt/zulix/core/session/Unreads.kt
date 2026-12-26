package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiUnread
import dev.ondt.zulix.core.model.Conversation
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.persistentHashSetOf
import kotlinx.collections.immutable.toPersistentHashMap
import kotlinx.collections.immutable.toPersistentHashSet

/**
 * Every unread message, by conversation. The server sends the full list at
 * startup, so counts are right even for messages the app never fetched.
 */
data class Unreads(
    val byConversation: PersistentMap<Conversation, PersistentSet<Long>> = persistentHashMapOf(),
    val mentions: PersistentSet<Long> = persistentHashSetOf(),
    private val conversationOf: PersistentMap<Long, Conversation> = persistentHashMapOf(),
    private val newestOf: PersistentMap<Conversation, Long> = persistentHashMapOf(),
) {
    /**
     * The conversations with an unread mention, worked out once for these unreads rather than
     * by going over a conversation's unread messages each time a list asks.
     */
    private val mentioned: Set<Conversation> by lazy { mentions.mapNotNullTo(HashSet()) { conversationOf[it] } }

    operator fun contains(messageId: Long) = messageId in conversationOf

    /** Where an unread message is. */
    fun conversationOf(messageId: Long): Conversation? = conversationOf[messageId]

    /** Every unread message. */
    val ids: Set<Long> get() = conversationOf.keys
    fun count(conversation: Conversation) = byConversation[conversation]?.size ?: 0
    fun ids(conversation: Conversation): Set<Long> = byConversation[conversation] ?: emptySet()

    /** The oldest unread message of a channel. */
    fun firstIn(channelId: Int): Long? =
        byConversation.filterKeys { (it as? Conversation.Topic)?.channelId == channelId }.values.flatten().minOrNull()

    fun hasMention(conversation: Conversation) = conversation in mentioned

    /** The newest unread message of each conversation with any, kept as they change, so sorting by it costs no scan. */
    val newest: Map<Conversation, Long> get() = newestOf

    fun add(messageIds: Collection<Long>, conversation: Conversation, mentioned: Boolean = false): Unreads {
        if (messageIds.isEmpty()) return this
        val old = byConversation[conversation]
        val newest = maxOf(newestOf[conversation] ?: Long.MIN_VALUE, messageIds.max())
        return Unreads(
            byConversation = byConversation.put(conversation, (old ?: persistentHashSetOf()).addAll(messageIds)),
            mentions = if (mentioned) mentions.addAll(messageIds) else mentions,
            conversationOf = conversationOf.putAll(messageIds.associateWith { conversation }),
            newestOf = newestOf.put(conversation, newest),
        )
    }

    fun remove(messageIds: Collection<Long>): Unreads {
        val known = messageIds.filter { it in conversationOf }
        if (known.isEmpty()) return this
        val conversations = byConversation.builder()
        val newest = newestOf.builder()
        known.groupBy { conversationOf.getValue(it) }.forEach { (conversation, ids) ->
            val left = conversations[conversation]?.removeAll(ids)
            if (left.isNullOrEmpty()) {
                conversations.remove(conversation)
                newest.remove(conversation)
            } else {
                conversations[conversation] = left
                val top = newest[conversation]
                if (top == null || top in ids) newest[conversation] = left.max()
            }
        }
        return Unreads(
            conversations.build(),
            mentions.removeAll(known),
            conversationOf.builder().apply { known.forEach(::remove) }.build(),
            newest.build(),
        )
    }

    fun withoutChannel(channelId: Int): Unreads =
        remove(byConversation.filterKeys { (it as? Conversation.Topic)?.channelId == channelId }.values.flatten())

    fun move(messageIds: Collection<Long>, to: Conversation): Unreads {
        val unread = messageIds.filter { it in conversationOf }
        val mentioned = unread.filter { it in mentions }
        return remove(unread).add(unread, to).let { it.copy(mentions = it.mentions.addAll(mentioned)) }
    }

    companion object {
        fun from(api: ApiUnread, selfUserId: Int): Unreads {
            val conversations = HashMap<Conversation, PersistentSet<Long>>()
            for (topic in api.streams) {
                val key = Conversation.Topic(topic.channelId, topic.topic)
                conversations[key] = (conversations[key] ?: persistentHashSetOf()).addAll(topic.ids)
            }
            for (dm in api.pms) {
                conversations[Conversation.Direct.of(listOf(dm.otherUserId), selfUserId)] = dm.ids.toPersistentHashSet()
            }
            for (dm in api.huddles) {
                val ids = dm.userIds.split(',').map(String::toInt)
                conversations[Conversation.Direct.of(ids, selfUserId)] = dm.ids.toPersistentHashSet()
            }
            return of(conversations, api.mentions)
        }

        /** Unread messages by conversation, and which of them mention you. */
        fun of(conversations: Map<Conversation, PersistentSet<Long>>, mentions: Collection<Long>): Unreads {
            val nonEmpty = conversations.filterValues { it.isNotEmpty() }
            val conversationOf = persistentHashMapOf<Long, Conversation>().builder()
            for ((conversation, ids) in nonEmpty) for (id in ids) conversationOf[id] = conversation
            return Unreads(
                byConversation = nonEmpty.toPersistentHashMap(),
                mentions = mentions.toPersistentHashSet(),
                conversationOf = conversationOf.build(),
                newestOf = nonEmpty.mapValues { it.value.max() }.toPersistentHashMap(),
            )
        }
    }
}
