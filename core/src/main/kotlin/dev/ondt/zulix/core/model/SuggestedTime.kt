package dev.ondt.zulix.core.model

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/** A time the web app offers for a reminder or a scheduled message. */
data class SuggestedTime(val day: Day, val at: Instant) {
    enum class Day { TODAY, TOMORROW, MONDAY }

    companion object {
        /** The web app offers no time sooner than this (scheduled_messages.ts MINIMUM_SCHEDULED_MESSAGE_DELAY_SECONDS). The server takes any in the future. */
        val MINIMUM_DELAY: Duration = Duration.ofMinutes(5)

        /**
         * What the web app offers at [now], in its time zone (scheduled_messages.ts
         * get_filtered_send_opts): what's left of 9:00 and 16:00 today, both tomorrow, and on a
         * Friday or Saturday also 9:00 on Monday.
         */
        fun at(now: ZonedDateTime): List<SuggestedTime> {
            val today = now.toLocalDate()
            fun time(day: Day, inDays: Int, hour: Int) =
                SuggestedTime(day, today.plusDays(inDays.toLong()).atTime(hour, 0).atZone(now.zone).toInstant())
            return buildList {
                val earliest = now.toInstant() + MINIMUM_DELAY
                listOf(9, 16).map { time(Day.TODAY, 0, it) }.filterTo(this) { it.at > earliest }
                listOf(9, 16).mapTo(this) { time(Day.TOMORROW, 1, it) }
                if (today.dayOfWeek == DayOfWeek.FRIDAY || today.dayOfWeek == DayOfWeek.SATURDAY) {
                    add(time(Day.MONDAY, 8 - today.dayOfWeek.value, 9))
                }
            }
        }
    }
}
