package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import java.time.Instant

/** A message of yours that the server sends to [conversation] at [at]. */
@Serializable
data class ScheduledMessage(
    val id: Int,
    val conversation: Conversation,
    /** In Markdown. */
    val content: String,
    /** [content] as HTML. */
    val html: String,
    @Serializable(with = InstantInMillis::class) val at: Instant,
    /** The server tried to send it and couldn't. */
    val hasFailed: Boolean = false,
)
