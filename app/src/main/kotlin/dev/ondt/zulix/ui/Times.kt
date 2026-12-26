package dev.ondt.zulix.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Dates and times in the phone's zone and language. */
object Times {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val locale: Locale get() = Locale.getDefault()

    /**
     * The formatters made so far, by what they're for and the language: a list draws a time or a
     * date in every row, and making the formatter (and asking ICU for the language's best pattern)
     * is most of the work of each.
     */
    private val formatters = ConcurrentHashMap<Pair<String, Locale>, DateTimeFormatter>()

    private fun formatter(key: String, make: (Locale) -> DateTimeFormatter): DateTimeFormatter {
        val locale = locale
        return formatters.getOrPut(key to locale) { make(locale) }
    }

    private fun pattern(pattern: String) = formatter(pattern) { DateTimeFormatter.ofPattern(pattern, it) }

    /** The language's own pattern for [skeleton], such as "MMMd". */
    private fun best(skeleton: String) = formatter("best $skeleton") {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(it, skeleton), it)
    }

    fun day(instant: Instant): LocalDate = instant.atZone(zone).toLocalDate()

    fun time(instant: Instant, use24Hour: Boolean, zone: ZoneId = this.zone): String =
        pattern(if (use24Hour) "HH:mm" else "h:mm a").format(instant.atZone(zone))

    fun timeWithSeconds(instant: Instant, use24Hour: Boolean): String =
        pattern(if (use24Hour) "HH:mm:ss" else "h:mm:ss a").format(instant.atZone(zone))

    fun dateAndTime(instant: Instant, use24Hour: Boolean): String = dateAndTime(instant, time(instant, use24Hour))

    private fun dateAndTime(instant: Instant, time: String): String = pattern("EEE, ").format(instant.atZone(zone)) +
        formatter("medium date") { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(it) }.format(instant.atZone(zone)) +
        ", " + time

    /** To the second. */
    fun exact(instant: Instant, use24Hour: Boolean): String = dateAndTime(instant, timeWithSeconds(instant, use24Hour))

    /** The phone's zone at [instant], such as "CET (UTC+01:00)" (timerender.ts get_tz_with_UTC_offset). */
    fun zone(instant: Instant): String {
        val at = instant.atZone(zone)
        val name = pattern("z").format(at)
        val offset = if (at.offset.totalSeconds == 0) "" else at.offset.id
        return when {
            name == "UTC" -> name

            // Some zones have no short name, only the offset again.
            name.startsWith("GMT") && name != "GMT" -> "UTC$offset"

            else -> "$name (UTC${offset.ifEmpty { "+00:00" }})"
        }
    }

    /** "Dec 4", or with the year when it isn't this one. */
    fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now(zone)): String {
        val pattern = if (date.year == today.year) "MMMd" else "yMMMd"
        return best(pattern).format(date)
    }

    /** "December 4", or with the year when it isn't this one. */
    fun longDate(date: LocalDate, today: LocalDate = LocalDate.now(zone)): String =
        best(if (date.year == today.year) "MMMMd" else "yMMMMd").format(date)

    /** The web app's dates in recent conversations: "Sep 28", or "Sep 28, 2025" with the year. */
    fun recentDate(date: LocalDate, withYear: Boolean): String = best(if (withYear) "yMMMd" else "MMMd").format(date)

    fun weekday(date: LocalDate): String = pattern("EEE").format(date)

    /** For conversation lists: the time today, the weekday this week, the date before that. */
    fun listStamp(instant: Instant, use24Hour: Boolean, today: LocalDate = LocalDate.now(zone)): String {
        val date = day(instant)
        return when {
            date == today -> time(instant, use24Hour)
            date.isAfter(today.minusDays(7)) -> weekday(date)
            else -> shortDate(date, today)
        }
    }
}
