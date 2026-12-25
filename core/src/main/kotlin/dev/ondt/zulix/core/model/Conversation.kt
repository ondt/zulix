package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A place messages are sent to: a topic in a channel, or a set of people. */
@Serializable
sealed interface Conversation {

    /** Topic names keep their case for display but compare case-insensitively. */
    @Serializable
    class Topic(val channelId: Int, val topic: String) : Conversation {
        override fun equals(other: Any?) = other is Topic &&
            channelId == other.channelId && topic.equals(other.topic, ignoreCase = true)

        /** Worked out once: topics are looked up in maps all the time, and lowercasing the name each time adds up. */
        @Transient private var hash = 0

        override fun hashCode(): Int {
            if (hash == 0) hash = 31 * channelId + topic.lowercase().hashCode()
            return hash
        }

        override fun toString() = "Topic($channelId, $topic)"
    }

    /** [otherUserIds] is sorted and never contains yourself. Empty means notes to self. */
    @Serializable
    @ConsistentCopyVisibility
    data class Direct private constructor(val otherUserIds: List<Int>) : Conversation {
        companion object {
            fun of(userIds: Collection<Int>, selfUserId: Int) = Direct((userIds - selfUserId).distinct().sorted())
        }

        /** Everyone the server should deliver to. */
        fun recipientIds(selfUserId: Int): List<Int> = otherUserIds.ifEmpty { listOf(selfUserId) }
    }
}

/** Channels mark resolved topics by prefixing the name. */
const val RESOLVED_TOPIC_PREFIX = "✔ "

val Conversation.Topic.isResolved get() = topic.startsWith(RESOLVED_TOPIC_PREFIX)

/** What a resolved topic starts with, which some old ones do more than once (resolved_topic.ts). */
private val ResolvedPrefix = Regex("^✔ [ ✔]*")

/** The topic once it's marked as resolved. The server shortens a name that gets too long. */
fun Conversation.Topic.resolved() = Conversation.Topic(channelId, RESOLVED_TOPIC_PREFIX + topic)

/** The topic before it was marked as resolved. */
fun Conversation.Topic.unresolved() = Conversation.Topic(channelId, topic.replace(ResolvedPrefix, ""))
