package dev.ondt.zulix.core.crash

import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The app and the phone, for the top of a report. */
data class DeviceInfo(
    val versionName: String,
    val versionCode: Long,
    val androidRelease: String,
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    /** The commit it was built from, as "1234abc" or "1234abc, modified". Null in a build without git. */
    val commit: String? = null,
) {
    val app get() = "Zulix $versionName (${listOfNotNull(versionCode, commit).joinToString(", ")})"
    val device get() = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
}

/** What ended Zulix: each report says which, and its file name too. */
enum class CrashKind(val id: String, val title: String) {
    JAVA("java", "Crash (uncaught exception)"),
    NATIVE("native", "Native crash"),
    ANR("anr", "App not responding (ANR)"),

    /** A Java crash that Android saw but Zulix's own handler didn't write down. */
    CRASH("crash", "Crash (seen by Android)"),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** A saved report's file: crash-<time in ms>-<kind>.txt, so listing needs no reading. */
data class CrashFile(val timeMillis: Long, val kind: CrashKind) {
    val name get() = "crash-$timeMillis-${kind.id}.txt"

    companion object {
        private val NAME = Regex("""crash-(\d{1,19})-([a-z]+)\.txt""")

        /** Null for any other name, so a name from elsewhere can't point outside the folder. */
        fun parse(name: String): CrashFile? {
            val match = NAME.matchEntire(name) ?: return null
            val time = match.groupValues[1].toLongOrNull() ?: return null
            return CrashKind.of(match.groupValues[2])?.let { CrashFile(time, it) }
        }

        /** The names of reports beyond the newest [keep], to delete. */
        fun beyond(names: Collection<String>, keep: Int): List<String> =
            names.mapNotNull { name -> parse(name)?.let { name to it.timeMillis } }
                .sortedByDescending { it.second }.drop(keep).map { it.first }
    }
}

/**
 * Crash reports as text, the same text that's saved, shown and copied. Each is scrubbed whole
 * (see [CrashScrub]) and kept under [MAX_CHARS], so that copying or sharing it always works.
 */
object CrashReports {
    const val MAX_CHARS = 48_000
    const val MAX_TRACE_CHARS = 32_000
    const val KEEP = 5

    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS xxx")

    fun time(millis: Long, zone: ZoneId): String = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))

    /** A Java exception that nothing caught, written while the app goes down. */
    fun uncaught(
        timeMillis: Long,
        zone: ZoneId,
        device: DeviceInfo,
        threadName: String,
        error: Throwable,
        screens: String?,
        log: List<String>,
        secrets: Collection<String>,
    ): String = buildString {
        header(CrashKind.JAVA, timeMillis, zone, device.app, device)
        appendLine("Thread: $threadName")
        if (screens != null) appendLine("Screens: $screens")
        appendLine()
        appendLine("Stack trace:")
        append(stackTrace(error))
        recentLog(log)
    }.let { finish(it, secrets) }

    /**
     * What Android recorded about the last run's end, found at the next start: [description] is
     * Android's, and [trace] the ANR trace or the native crash's tombstone, already made text.
     * [app] is the version that ran then, as far as Zulix knows.
     */
    fun exit(
        kind: CrashKind,
        timeMillis: Long,
        zone: ZoneId,
        app: String,
        device: DeviceInfo,
        description: String?,
        importance: String?,
        trace: String?,
        secrets: Collection<String>,
    ): String = buildString {
        header(kind, timeMillis, zone, app, device)
        appendLine("Found by: Android's record of how Zulix last ended, read at the next start")
        if (importance != null) appendLine("Zulix was: $importance")
        appendLine("Android says: ${description?.takeIf { it.isNotBlank() } ?: "(nothing)"}")
        when {
            trace != null -> {
                appendLine()
                appendLine(if (kind == CrashKind.ANR) "ANR trace:" else "Details:")
                appendLine(cap(trace.trimEnd(), MAX_TRACE_CHARS))
            }

            kind == CrashKind.CRASH -> {
                appendLine()
                appendLine("Zulix's own crash handler didn't save this one, so there's no stack trace.")
            }

            else -> {
                appendLine()
                appendLine("Android kept no trace of it.")
            }
        }
    }.let { finish(it, secrets) }

    /** The full trace, with causes and suppressed exceptions, as Java prints it. */
    fun stackTrace(error: Throwable): String = try {
        StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
    } catch (e: Throwable) {
        // A toString() that throws: the frames alone still help.
        "${error.javaClass.name} (its message couldn't be read: ${e.javaClass.name})\n" +
            error.stackTrace.joinToString("") { "\tat $it\n" }
    }

    /** [text] cut to [max] characters, saying how much was left out. */
    fun cap(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max) + "\n[... ${text.length - max} more characters left out]"

    private fun StringBuilder.header(kind: CrashKind, timeMillis: Long, zone: ZoneId, app: String, device: DeviceInfo) {
        appendLine("Zulix crash report")
        appendLine("Kind: ${kind.title}")
        appendLine("Time: ${time(timeMillis, zone)}")
        appendLine("App: $app")
        appendLine("Android: ${device.androidRelease} (API ${device.apiLevel})")
        appendLine("Device: ${device.device}")
    }

    private fun StringBuilder.recentLog(log: List<String>) {
        if (log.isEmpty()) return
        appendLine()
        appendLine("Recent Zulix log, oldest first:")
        log.forEach { appendLine(it) }
    }

    private fun finish(text: String, secrets: Collection<String>) = cap(CrashScrub.scrub(text, secrets), MAX_CHARS)
}
