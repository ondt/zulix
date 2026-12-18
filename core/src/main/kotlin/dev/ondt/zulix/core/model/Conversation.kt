package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** A place messages are sent to: a topic in a channel, or a set of people. */
@Serializable
sealed interface Conversation {

    /** Topic names keep their case for display but compare case-insensitively. */
    @Serializable
    class Topic(val channelId: Int, val topic: String) : Conversation {
        override fun equals(other: Any?) = other is Topic &&
            channelId == other.channelId && topic.equals(other.topic, ignoreCase = true)

        override fun hashCode() = 31 * channelId + topic.lowercase().hashCode()
        override fun toString() = "Topic($channelId, $topic)"
    }

    /** [otherUserIds] is sorted and never contains yourself. Empty means notes to self. */
    @Serializable
    @ConsistentCopyVisibility
    data class Direct private constructor(val otherUserIds: List<Int>) : Conversation {
        companion object {
            fun of(userIds: Collection<Int>, selfUserId: Int) =
                Direct((userIds - selfUserId).distinct().sorted())
        }

        /** Everyone the server should deliver to. */
        fun recipientIds(selfUserId: Int): List<Int> = otherUserIds.ifEmpty { listOf(selfUserId) }
    }
}

/** Channels mark resolved topics by prefixing the name. */
const val RESOLVED_TOPIC_PREFIX = "✔ "

val Conversation.Topic.isResolved get() = topic.startsWith(RESOLVED_TOPIC_PREFIX)
