package dev.ondt.zulix.core.crash

import java.util.Locale

/**
 * Android's record of a native crash (a "tombstone"), which since Android 12 comes as protobuf,
 * made readable like the classic text tombstone: the signal, the abort message, and the crashed
 * thread's backtrace, then a few frames of the other threads. Memory maps, open files and the
 * process's logcat are left out: they're long, and the log could hold anything.
 *
 * Field numbers are those of AOSP's system/core/debuggerd/proto/tombstone.proto. If the record
 * doesn't look like one, the readable strings in it are listed instead, without those parts.
 */
object Tombstone {
    private const val OTHER_THREAD_FRAMES = 6
    private const val MAX_OTHER_THREADS = 20

    // Tombstone
    private const val TID = 6
    private const val COMMAND_LINE = 9
    private const val SIGNAL = 10
    private const val ABORT_MESSAGE = 14
    private const val CAUSES = 15
    private const val THREADS = 16
    private const val MEMORY_MAPPINGS = 17
    private const val LOG_BUFFERS = 18
    private const val OPEN_FDS = 19

    /** Text as is (an ANR trace, or an older text tombstone); protobuf made readable. */
    fun toText(bytes: ByteArray): String = if (isText(bytes)) bytes.decodeToString() else format(bytes) ?: strings(bytes)

    internal fun isText(bytes: ByteArray): Boolean =
        bytes.take(256).all { it.toInt() == '\n'.code || it.toInt() == '\r'.code || it.toInt() == '\t'.code || it in 0x20..0x7e }

    /** Null when [bytes] isn't a tombstone with at least one backtrace. */
    internal fun format(bytes: ByteArray): String? {
        val fields = Proto.parse(bytes, partial = true) ?: return null
        val threads = fields.filter { it.number == THREADS }.mapNotNull { entry ->
            val parts = entry.message() ?: return@mapNotNull null
            parts.firstOrNull { it.number == 2 }?.message()?.let(::thread)
        }
        if (threads.none { it.frames.isNotEmpty() }) return null
        val tid = fields.varint(TID)?.toInt()
        val crashed = threads.firstOrNull { it.id == tid } ?: threads.first()

        return buildString {
            fields.filter { it.number == COMMAND_LINE }.mapNotNull { it.text() }.takeIf { it.isNotEmpty() }
                ?.let { appendLine("Process: ${it.joinToString(" ")}") }
            fields.firstOrNull { it.number == SIGNAL }?.message()?.let { appendLine("Signal: ${signal(it)}") }
            fields.text(ABORT_MESSAGE)?.takeIf { it.isNotBlank() }?.let { appendLine("Abort message: $it") }
            fields.filter { it.number == CAUSES }.mapNotNull { it.message()?.text(1) }
                .forEach { appendLine("Cause: $it") }
            appendLine()
            appendThread(crashed, "crashed", crashed.frames.size)
            val others = threads.filter { it !== crashed }
            for (other in others.take(MAX_OTHER_THREADS)) {
                appendLine()
                appendThread(other, null, OTHER_THREAD_FRAMES)
            }
            if (others.size > MAX_OTHER_THREADS) appendLine("\n[${others.size - MAX_OTHER_THREADS} more threads left out]")
        }
    }

    private class Thread(val id: Int, val name: String, val notes: List<String>, val frames: List<String>)

    private fun thread(fields: List<Proto.Field>): Thread {
        val frames = fields.filter { it.number == 4 }.mapNotNull { it.message() }.mapIndexed { index, frame ->
            val relPc = frame.varint(1) ?: 0
            val function = frame.text(4)?.takeIf { it.isNotEmpty() }
            val offset = frame.varint(5) ?: 0
            val file = frame.text(6)?.takeIf { it.isNotEmpty() } ?: "<unknown>"
            val buildId = frame.text(8)?.takeIf { it.isNotEmpty() }
            buildString {
                append(String.format(Locale.ROOT, "  #%02d pc %016x  %s", index, relPc, file))
                if (function != null) append(" ($function+$offset)")
                if (buildId != null) append(" (BuildId: $buildId)")
            }
        }
        return Thread(
            id = fields.varint(1)?.toInt() ?: -1,
            name = fields.text(2).orEmpty(),
            notes = fields.filter { it.number == 7 }.mapNotNull { it.text() },
            frames = frames,
        )
    }

    private fun StringBuilder.appendThread(thread: Thread, what: String?, maxFrames: Int) {
        appendLine("Thread \"${thread.name}\" (tid ${thread.id})${if (what != null) ", $what" else ""}:")
        thread.notes.forEach { appendLine("  $it") }
        thread.frames.take(maxFrames).forEach { appendLine(it) }
        if (thread.frames.size > maxFrames) appendLine("  [${thread.frames.size - maxFrames} more frames]")
    }

    private fun signal(fields: List<Proto.Field>) = buildString {
        append(fields.text(2) ?: "signal ${fields.varint(1) ?: "?"}")
        fields.text(4)?.takeIf { it.isNotEmpty() }?.let { append(" ($it)") }
        if (fields.varint(8) == 1L) append(String.format(Locale.ROOT, ", fault address 0x%x", fields.varint(9) ?: 0))
    }

    /** The readable strings in a protobuf of unknown shape, leaving out maps, files and logs. */
    internal fun strings(bytes: ByteArray): String {
        val found = LinkedHashSet<String>()
        fun walk(fields: List<Proto.Field>, top: Boolean) {
            for (field in fields) {
                if (top && field.number in listOf(MEMORY_MAPPINGS, LOG_BUFFERS, OPEN_FDS)) continue
                val text = field.text()
                if (text != null) {
                    if (text.length >= 3) found += text
                    continue
                }
                field.message()?.let { walk(it, top = false) }
            }
        }
        Proto.parse(bytes, partial = true)?.let { walk(it, top = true) }
        return if (found.isEmpty()) {
            "(Android's record of it couldn't be read)"
        } else {
            "Text found in Android's record of it:\n" + found.joinToString("\n")
        }
    }

    private fun List<Proto.Field>.varint(number: Int) = lastOrNull { it.number == number && it.wireType == 0 }?.varint
    private fun List<Proto.Field>.text(number: Int) = lastOrNull { it.number == number }?.text()
}

/** Just enough of protobuf's wire format to read a tombstone. */
internal object Proto {
    class Field(val number: Int, val wireType: Int, val varint: Long, val bytes: ByteArray?) {
        /** As a nested message, if the bytes are one. */
        fun message(): List<Field>? = bytes?.let { parse(it) }

        /** As text, if the bytes are printable UTF-8; nested messages almost never are. */
        fun text(): String? {
            val bytes = bytes ?: return null
            if (bytes.any { isControl(it.toInt()) }) return null
            val text = bytes.decodeToString()
            return text.takeIf { '\uFFFD' !in it }
        }

        private fun isControl(b: Int): Boolean = (b in 0x00..0x1f && b != 0x09 && b != 0x0a && b != 0x0d) || b == 0x7f
    }

    /**
     * Null when [bytes] isn't a well-formed message. With [partial], a message cut off partway
     * (a tombstone read only as far as needed) gives the fields before the cut.
     */
    fun parse(bytes: ByteArray, partial: Boolean = false): List<Field>? {
        val fields = mutableListOf<Field>()
        var at = 0
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (at < bytes.size && shift < 64) {
                val b = bytes[at++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
        fun field(): Field? {
            val key = varint() ?: return null
            val number = (key ushr 3).toInt()
            if (number <= 0) return null
            return when (val type = (key and 7).toInt()) {
                0 -> Field(number, type, varint() ?: return null, null)

                1, 5 -> {
                    val size = if (type == 1) 8 else 4
                    if (at + size > bytes.size) return null
                    var value = 0L
                    for (i in 0 until size) value = value or ((bytes[at + i].toLong() and 0xff) shl (8 * i))
                    at += size
                    Field(number, type, value, null)
                }

                2 -> {
                    val length = varint() ?: return null
                    if (length < 0 || length > bytes.size - at) return null
                    Field(number, type, 0, bytes.copyOfRange(at, at + length.toInt())).also { at += length.toInt() }
                }

                else -> null
            }
        }
        while (at < bytes.size) {
            fields += field() ?: return if (partial && fields.isNotEmpty()) fields else null
        }
        return fields
    }
}
