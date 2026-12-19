package dev.ondt.zulix.core.store

/** A topic as a channel's list of topics has it: its name and its newest message. */
data class ListedTopic(val name: String, val maxId: Long) {
    /** Topics compare without case, like [dev.ondt.zulix.core.model.Conversation.Topic]. */
    val key: String get() = name.lowercase()
}

/**
 * A channel's topics as the server last listed them (GET /users/me/{stream_id}/topics), kept
 * current since by events, the newest first. [isStale] once something happened that events
 * can't fix on their own, such as the newest message of a topic going, or events stopping
 * because you left the channel: then it's still shown, and fetched again.
 */
data class TopicList(val topics: List<ListedTopic>, val isStale: Boolean = false)
