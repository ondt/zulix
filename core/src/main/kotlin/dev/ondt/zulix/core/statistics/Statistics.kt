package dev.ondt.zulix.core.statistics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/** An organization's usage statistics (web/src/stats/stats.ts). A chart is null if the server has no data for it. */
@Serializable
data class Statistics(
    val users: ActiveUsers? = null,
    val sent: SentMessages? = null,
    val read: ReadMessages? = null,
    val byRecipient: Breakdown? = null,
    val byClient: Breakdown? = null,
    /** How much all files of the organization take, in bytes. Null if that isn't known. */
    val uploadSpace: Long? = null,
    /** The end of the last hour or day that all charts include, in seconds. */
    val updatedAt: Long? = null,
) {
    /**
     * Whether the server has counted the organization's users yet, which it does once a day. Until then only what's counted
     * every hour is right. There's always at least one user, you.
     */
    val hasDailyCounts: Boolean get() = (users?.total?.last ?: 0) > 0

    val isEmpty: Boolean get() = !hasDailyCounts && sent?.run { humans.sum + bots.sum == 0L } != false && (read?.everyone?.sum ?: 0) == 0L
}

/** A number for each day, one day after the other, from [firstDay] on, which is counted from 1970. */
@Serializable
class DailyCounts(private val firstDay: Long, private val counts: LongArray) {
    val days: Int get() = counts.size
    val sum: Long get() = counts.sum()
    val last: Long? get() = counts.lastOrNull()

    /** How much the last [days] had in all. */
    fun sumOf(days: Int): Long = daily(days).values.sum()

    /** What each of the last [days] had. */
    fun daily(days: Int = this.days): Points {
        val from = (counts.size - days).coerceAtLeast(0)
        return Points(LongArray(counts.size - from) { firstDay + from + it }, counts.copyOfRange(from, counts.size))
    }

    /** What there was in all by the end of each of the last [days]. */
    fun cumulative(days: Int = this.days): Points {
        var sum = 0L
        val sums = LongArray(counts.size) {
            sum += counts[it]
            sum
        }
        return DailyCounts(firstDay, sums).daily(days)
    }

    /** What each week had that any of the last [days] is in. They start on Sunday, as in the web app. */
    fun weekly(days: Int = this.days): Points {
        if (counts.isEmpty()) return daily()
        val firstWeek = weekOf(firstDay)
        val sums = LongArray(((firstDay + counts.size - 1 - firstWeek) / WEEK + 1).toInt())
        counts.forEachIndexed { index, count -> sums[((firstDay + index - firstWeek) / WEEK).toInt()] += count }
        val from = ((firstDay + (counts.size - days).coerceAtLeast(0) - firstWeek) / WEEK).toInt()
        return Points(LongArray(sums.size - from) { firstWeek + (from + it) * WEEK }, sums.copyOfRange(from, sums.size))
    }

    private fun weekOf(day: Long) = LocalDate.ofEpochDay(day).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).toEpochDay()

    companion object {
        const val WEEK = 7
    }
}

/** Some [values], each with the day it's of or that its week starts on, counted from 1970. */
class Points(private val days: LongArray, val values: LongArray) {
    val size: Int get() = values.size

    fun day(index: Int): LocalDate = LocalDate.ofEpochDay(days[index])

    /** Null if [day] isn't among them. */
    fun indexOf(day: LocalDate): Int? = days.binarySearch(day.toEpochDay()).takeIf { it >= 0 }
}

/** How many people used Zulip on a day or in the 15 days up to it, and how many there were. Never bots. */
@Serializable
data class ActiveUsers(val daily: DailyCounts, val fifteenDays: DailyCounts, val total: DailyCounts)

@Serializable
data class SentMessages(val humans: DailyCounts, val bots: DailyCounts, val you: DailyCounts, val isLastDayPartial: Boolean)

@Serializable
data class ReadMessages(val everyone: DailyCounts, val you: DailyCounts, val isLastDayPartial: Boolean)

/** Sent messages by what they were sent to or with. The rows of [everyone] and [you] have the same names, in the same order. */
@Serializable
data class Breakdown(val everyone: List<Part>, val you: List<Part>, val days: Int) {
    /** [name] is null for all that has no row of its own. [counts] has each day's number, the last day at the end. */
    @Serializable
    class Part(val name: String?, private val counts: LongArray) {
        fun last(days: Int): Long {
            var sum = 0L
            for (index in (counts.size - days).coerceAtLeast(0)..<counts.size) sum += counts[index]
            return sum
        }
    }
}

/** What `analytics/chart_data` answers (analytics/views/stats.py get_chart_data): a number for each of [endTimes], by what's counted. */
@Serializable
class ApiChart(
    @SerialName("end_times") val endTimes: LongArray,
    val everyone: Map<String, LongArray> = emptyMap(),
    val user: Map<String, LongArray> = emptyMap(),
    @SerialName("display_order") val order: List<String>? = null,
)

enum class ChartName(val id: String) {
    USERS("number_of_humans"),
    SENT("messages_sent_over_time"),
    READ("messages_read_over_time"),
    BY_RECIPIENT("messages_sent_by_message_type"),
    BY_CLIENT("messages_sent_by_client"),
}

/** Makes days of the server's numbers: those it has for each hour are added up by the days of [zone], as in the web app. */
fun statisticsOf(charts: Map<ChartName, ApiChart>, uploadSpace: Long?, zone: ZoneId): Statistics {
    val filled = charts.filterValues { it.endTimes.isNotEmpty() }
    return Statistics(
        users = filled[ChartName.USERS]?.run {
            ActiveUsers(byDay(everyone["_1day"]), byDay(everyone["_15day"]), byDay(everyone["all_time"]))
        },
        sent = filled[ChartName.SENT]?.run {
            SentMessages(
                byHour(everyone["human"], zone),
                byHour(everyone["bot"], zone),
                byHour(user["human"], zone),
                endsWithinDay(zone),
            )
        },
        read = filled[ChartName.READ]?.run {
            ReadMessages(byHour(everyone["read"], zone), byHour(user["read"], zone), endsWithinDay(zone))
        },
        byRecipient = filled[ChartName.BY_RECIPIENT]?.breakdown(),
        byClient = filled[ChartName.BY_CLIENT]?.run {
            // Those with the most messages of late first, whatever period shows (populate_messages_sent_by_client).
            breakdown(CLIENTS) { name -> everyone[name]?.let { counts -> counts.takeLast(MONTH).sum() } ?: 0 }
        },
        uploadSpace = uploadSpace,
        updatedAt = filled.values.minOfOrNull { it.endTimes.last() },
    )
}

/**
 * The numbers for days, which are those of UTC. The time that comes with one is when its day ended, and the web app shows that
 * time's date, so in half the world the day after.
 */
private fun ApiChart.byDay(counts: LongArray?) = DailyCounts(
    Instant.ofEpochSecond(endTimes.first()).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() - 1,
    LongArray(endTimes.size) { counts?.getOrNull(it) ?: 0 },
)

private fun dayOfHour(end: Long, zone: ZoneId) = Instant.ofEpochSecond(end - HOUR).atZone(zone).toLocalDate().toEpochDay()

private fun ApiChart.byHour(counts: LongArray?, zone: ZoneId): DailyCounts {
    val first = dayOfHour(endTimes.first(), zone)
    val sums = LongArray((dayOfHour(endTimes.last(), zone) - first + 1).toInt())
    if (counts != null) {
        for (index in 0..<minOf(endTimes.size, counts.size)) sums[(dayOfHour(endTimes[index], zone) - first).toInt()] += counts[index]
    }
    return DailyCounts(first, sums)
}

private fun ApiChart.endsWithinDay(zone: ZoneId) = dayOfHour(endTimes.last(), zone) == dayOfHour(endTimes.last() + HOUR, zone)

/** With at most [limit] rows, the last of which is then for the rest, and the largest by [size] first. */
private fun ApiChart.breakdown(limit: Int = Int.MAX_VALUE, size: ((String) -> Long)? = null): Breakdown {
    val order = order ?: everyone.keys.toList()
    val own = if (order.size > limit) order.take(limit - 1) else order
    val rest = order.drop(own.size)
    val names = if (size == null) own else own.sortedByDescending(size)
    fun parts(counts: Map<String, LongArray>): List<Breakdown.Part> {
        fun sums(names: List<String>) = LongArray(endTimes.size) { index -> names.sumOf { counts[it]?.getOrNull(index) ?: 0 } }
        val listed = names.map { Breakdown.Part(it, sums(listOf(it))) }
        return if (rest.isEmpty()) listed else listed + Breakdown.Part(null, sums(rest))
    }
    return Breakdown(parts(everyone), parts(user), endTimes.size)
}

private const val HOUR = 60 * 60
private const val MONTH = 30
private const val CLIENTS = 12
