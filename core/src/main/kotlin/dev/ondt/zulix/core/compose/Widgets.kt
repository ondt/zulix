package dev.ondt.zulix.core.compose

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** The message that's a poll (widget_modal.ts frame_poll_message_content). Empty options are left out. */
fun pollMessage(question: String, options: List<String>): String =
    "/poll ${question.trim()}\n" + options.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

/** The name of a to-do list without a name, in English as the server's own. */
const val DEFAULT_LIST_NAME = "Task list"

/** The message that's a to-do list, of names and descriptions (widget_modal.ts frame_todo_message_content). Tasks without a name are left out. */
fun todoMessage(title: String, tasks: List<Pair<String, String>>): String = "/todo ${title.trim().ifEmpty { DEFAULT_LIST_NAME }}\n" +
    tasks.map { (name, description) -> name.trim() to description.trim() }
        .filter { (name, _) -> name.isNotEmpty() }
        .joinToString("\n") { (name, description) -> if (description.isEmpty()) name else "$name: $description" }

/** A time that everyone sees in their own time zone. */
fun timeMarkdown(at: ZonedDateTime): String = "<time:${at.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)}>"

/** The time in [text], which is what [timeMarkdown] writes, finished or not, or null if there's none in it yet. */
fun typedTime(text: String, zone: ZoneId): ZonedDateTime? {
    val time = text.substringAfterLast("<time:", "").removeSuffix(">").trim()
    return try {
        OffsetDateTime.parse(time).atZoneSameInstant(zone)
    } catch (_: DateTimeException) {
        try {
            LocalDateTime.parse(time).atZone(zone)
        } catch (_: DateTimeException) {
            null
        }
    }
}
