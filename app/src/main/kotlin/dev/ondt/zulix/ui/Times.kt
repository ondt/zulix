package dev.ondt.zulix.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Dates and times in the phone's zone and language. */
object Times {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val locale: Locale get() = Locale.getDefault()

    fun day(instant: Instant): LocalDate = instant.atZone(zone).toLocalDate()

    fun time(instant: Instant, use24Hour: Boolean): String =
        DateTimeFormatter.ofPattern(if (use24Hour) "HH:mm" else "h:mm a", locale).format(instant.atZone(zone))

    fun dateAndTime(instant: Instant, use24Hour: Boolean): String =
        DateTimeFormatter.ofPattern("EEE, ", locale).format(instant.atZone(zone)) +
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(instant.atZone(zone)) +
            ", " + time(instant, use24Hour)

    /** "Dec 4", or with the year when it isn't this one. */
    fun shortDate(date: LocalDate, today: LocalDate = LocalDate.now(zone)): String {
        val pattern = if (date.year == today.year) "MMMd" else "yMMMd"
        return android.text.format.DateFormat.getBestDateTimePattern(locale, pattern)
            .let { DateTimeFormatter.ofPattern(it, locale).format(date) }
    }

    /** The web app's dates in recent conversations: "Sep 28", or "Sep 28, 2025" with the year. */
    fun recentDate(date: LocalDate, withYear: Boolean): String =
        android.text.format.DateFormat.getBestDateTimePattern(locale, if (withYear) "yMMMd" else "MMMd")
            .let { DateTimeFormatter.ofPattern(it, locale).format(date) }

    /** For conversation lists: the time today, the weekday this week, the date before that. */
    fun listStamp(instant: Instant, use24Hour: Boolean, today: LocalDate = LocalDate.now(zone)): String {
        val date = day(instant)
        return when {
            date == today -> time(instant, use24Hour)
            date.isAfter(today.minusDays(7)) -> DateTimeFormatter.ofPattern("EEE", locale).format(date)
            else -> shortDate(date, today)
        }
    }
}
