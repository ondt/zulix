package dev.ondt.zulix.core.model

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private const val MOST_DAYS = 4

/** How many days before and after the one closest to a boundary are considered too. */
private const val NEARBY = 2

/**
 * Up to four days to offer for scrolling to, oldest first, out of [days], which has the day of each
 * message, oldest first. As the web app chooses them (popover_menus_data.ts
 * get_scroll_to_date_suggestions): it cuts the messages into slices of the same size and takes a
 * day near each cut, best one after a long silence, where people started talking again. Never one
 * of [excluded].
 */
fun suggestedDays(days: List<LocalDate>, excluded: Set<LocalDate>): List<LocalDate> {
    class Group(val day: LocalDate, val silence: Long, val messages: Int)

    var previous: LocalDate? = null
    val groups = days.groupingBy { it }.eachCount().toSortedMap().map { (day, messages) ->
        Group(day, previous?.let { ChronoUnit.DAYS.between(it, day) } ?: 0, messages).also { previous = day }
    }.filter { it.day !in excluded }
    if (groups.size <= MOST_DAYS) return groups.map { it.day }

    val upTo = groups.runningFold(0) { sum, group -> sum + group.messages }.drop(1)
    val chosen = sortedSetOf<Int>()
    for (slice in 1..MOST_DAYS) {
        val cut = upTo.last().toDouble() * slice / (MOST_DAYS + 1)
        val nearest = upTo.indices.minBy { abs(upTo[it] - cut) }
        val nearby = (nearest - NEARBY).coerceAtLeast(0)..(nearest + NEARBY).coerceAtMost(groups.lastIndex)
        // The nearest itself first, for when none was more silent before.
        (listOf(nearest) + nearby).filter { it !in chosen }.maxByOrNull { groups[it].silence }?.let(chosen::add)
    }
    return chosen.map { groups[it].day }
}
