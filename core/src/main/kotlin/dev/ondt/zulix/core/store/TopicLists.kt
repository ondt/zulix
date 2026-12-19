package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message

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

/**
 * What a channel's screen of topics shows: its saved [TopicList], or while none is saved, the
 * topics of the channel's saved messages ([isFromHistory]). Those may miss topics and have
 * older newest messages than the server knows, so they are never saved as the channel's list.
 */
data class ShownTopics(val topics: List<ListedTopic>, val isFromHistory: Boolean)

/**
 * The topics of [channelId] among [newest] (the newest saved message of each conversation),
 * newest first like the server's list.
 */
fun topicsInHistory(channelId: Int, newest: Map<Conversation, Message>): List<ListedTopic> = newest.mapNotNull { (conversation, message) ->
    (conversation as? Conversation.Topic)?.takeIf { it.channelId == channelId }?.let { ListedTopic(it.topic, message.id) }
}.sortedWith(compareByDescending<ListedTopic> { it.maxId }.thenBy { it.key })
