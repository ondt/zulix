package dev.ondt.zulix.core.crash

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The last [capacity] lines of Zulix's own debug log, kept in memory for crash reports. Lines are
 * scrubbed as they come in, so nothing secret is kept even for a moment longer than it was logged.
 */
class RecentLog(private val capacity: Int = 50) {
    private val lines = ArrayDeque<Pair<Long, String>>()

    @Volatile var secrets: Collection<String> = emptyList()

    fun add(line: String, atMillis: Long = System.currentTimeMillis()) {
        val scrubbed = CrashScrub.scrub(line.take(MAX_LINE), secrets)
        synchronized(lines) {
            if (lines.size == capacity) lines.removeFirst()
            lines.addLast(atMillis to scrubbed)
        }
    }

    /** Oldest first, each with its time of day in [zone]. */
    fun snapshot(zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val copy = synchronized(lines) { lines.toList() }
        return copy.map { (at, line) -> "${TIME.format(Instant.ofEpochMilli(at).atZone(zone))} $line" }
    }

    private companion object {
        const val MAX_LINE = 500
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}
