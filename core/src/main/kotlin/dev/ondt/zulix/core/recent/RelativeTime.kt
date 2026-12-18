package dev.ondt.zulix.core.recent

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * How long ago something was, in the words of the web app's recent conversations
 * (timerender.relative_time_string_from_date with the short form for minutes).
 */
sealed interface RelativeTime {
    data object JustNow : RelativeTime
    data class Minutes(val minutes: Int) : RelativeTime
    data object AnHour : RelativeTime
    data class Hours(val hours: Int) : RelativeTime
    data object Yesterday : RelativeTime
    data class Days(val days: Int) : RelativeTime

    /** Shown as a date: without the year in the same year ("Sep 28"), with it otherwise ("Sep 28, 2025"). */
    data class Date(val date: LocalDate, val withYear: Boolean) : RelativeTime

    companion object {
        fun of(then: Instant, now: Instant, zone: ZoneId): RelativeTime {
            // date-fns' differenceInMinutes rounds toward zero; a time in the future is "just now".
            val minutes = Duration.between(then, now).toMinutes()
            if (minutes <= 2) return JustNow
            if (minutes < 60) return Minutes(minutes.toInt())
            val thenDate = then.atZone(zone).toLocalDate()
            val today = now.atZone(zone).toLocalDate()
            val daysOld = ChronoUnit.DAYS.between(thenDate, today)
            val hours = minutes / 60
            if (hours < 24) return if (hours == 1L) AnHour else Hours(hours.toInt())
            if (daysOld == 1L) return Yesterday
            if (daysOld < 90) return Days(daysOld.toInt())
            // Exactly 90 days falls through to the date with its year, as in the web app.
            return Date(thenDate, withYear = !(daysOld > 90 && daysOld < 365 && thenDate.year == today.year))
        }
    }
}
