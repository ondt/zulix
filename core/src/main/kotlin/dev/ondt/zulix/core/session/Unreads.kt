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
) {
    operator fun contains(messageId: Long) = messageId in conversationOf

    /** Where an unread message is. */
    fun conversationOf(messageId: Long): Conversation? = conversationOf[messageId]

    /** Every unread message. */
    val ids: Set<Long> get() = conversationOf.keys
    fun count(conversation: Conversation) = byConversation[conversation]?.size ?: 0
    fun ids(conversation: Conversation): Set<Long> = byConversation[conversation] ?: emptySet()
    fun hasMention(conversation: Conversation) = byConversation[conversation]?.any { it in mentions } == true

    fun add(messageIds: Collection<Long>, conversation: Conversation, mentioned: Boolean = false): Unreads {
        if (messageIds.isEmpty()) return this
        val old = byConversation[conversation]
        return Unreads(
            byConversation = byConversation.put(conversation, (old ?: persistentHashSetOf()).addAll(messageIds)),
            mentions = if (mentioned) mentions.addAll(messageIds) else mentions,
            conversationOf = conversationOf.putAll(messageIds.associateWith { conversation }),
        )
    }

    fun remove(messageIds: Collection<Long>): Unreads {
        val known = messageIds.filter { it in conversationOf }
        if (known.isEmpty()) return this
        val conversations = byConversation.builder()
        known.groupBy { conversationOf.getValue(it) }.forEach { (conversation, ids) ->
            val left = conversations[conversation]?.removeAll(ids)
            if (left.isNullOrEmpty()) conversations.remove(conversation) else conversations[conversation] = left
        }
        return Unreads(
            conversations.build(),
            mentions.removeAll(known),
            conversationOf.builder().apply { known.forEach(::remove) }.build(),
        )
    }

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
            return Unreads(
                byConversation = conversations.filterValues { it.isNotEmpty() }.toPersistentHashMap(),
                mentions = api.mentions.toPersistentHashSet(),
                conversationOf = conversations.flatMap { (key, ids) -> ids.map { it to key } }
                    .toMap().toPersistentHashMap(),
            )
        }
    }
}
