package dev.ondt.zulix.core.model

import java.time.Instant

/** A message Notification Bot will send you at [at], about [messageId]. */
data class Reminder(
    val id: Int,
    val messageId: Long,
    val at: Instant,
    /** What the message will say, in Markdown: your note, and a quote of the message. */
    val content: String,
    /** [content] as HTML. */
    val html: String,
    /** The server tried to send it and couldn't. */
    val hasFailed: Boolean = false,
)
