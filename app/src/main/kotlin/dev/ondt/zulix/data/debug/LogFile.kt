package dev.ondt.zulix.data.debug

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/**
 * The last [keep] entries of a log, or up to half as many more, a JSON object on each line of a
 * file. [add] only puts the entry in memory, from any thread, and a moment later one write takes
 * everything added meanwhile. So at most the last [BATCH] are lost when Android ends the app.
 *
 * While [isOn] is false, it takes nothing. While it's null, because the setting isn't read yet,
 * entries stay in memory, to be written or dropped once it's known.
 */
class LogFile<T : Any>(
    /** Asked for in the background only, as finding Android's folders reads the disk. */
    file: () -> File,
    private val serializer: KSerializer<T>,
    private val keep: Int,
    private val isOn: StateFlow<Boolean?>,
    private val scope: CoroutineScope,
    /** An entry that says that nothing was recorded for a while until now. */
    private val gap: () -> T,
) {
    private val file by lazy(file)

    /** One at a time: everything that touches the file. */
    private val files = Dispatchers.IO.limitedParallelism(1)

    /** Not in the file yet. Guarded by itself. */
    private val waiting = ArrayDeque<T>()

    /** Added before [isOn] was known. Guarded by [waiting]. */
    private val early = ArrayDeque<T>()

    /** Whether a write is on its way. Guarded by [waiting]. */
    private var isScheduled = false

    /** How many lines the file has, or null before it was looked at. Only on [files]. */
    private var lines: Int? = null

    private val changes = MutableStateFlow(0)

    /** Everything in the log, oldest first, again after each change. */
    val entries: Flow<List<T>> = changes.map { read() }

    fun add(entry: T) {
        val isOn = isOn.value
        if (isOn == false) return
        val isFirst = synchronized(waiting) {
            val queue = if (isOn == null) early else waiting
            if (queue.size == keep) queue.removeFirst()
            queue += entry
            !isScheduled.also { isScheduled = true }
        }
        changes.update { it + 1 }
        if (isFirst) {
            scope.launch {
                delay(BATCH)
                this@LogFile.isOn.first { it != null }
                flush()
            }
        }
    }

    /** Goes on in the same log after nothing was recorded for a while, and says so in it. */
    suspend fun resume() = withContext(files) {
        if (readLines().isEmpty()) return@withContext
        append(listOf(gap()))
        changes.update { it + 1 }
    }

    /** Writes what's waiting now, for when the app may end any moment. */
    suspend fun flush() = withContext(files) { write() }

    suspend fun clear() = withContext(files) {
        synchronized(waiting) {
            waiting.clear()
            early.clear()
        }
        file.delete()
        lines = 0
        changes.update { it + 1 }
    }

    private suspend fun read(): List<T> = withContext(files) {
        write()
        readLines().mapNotNull { line ->
            // A line may be cut short, or come from another version of the app.
            runCatching { json.decodeFromString(serializer, line) }.getOrNull()
        }.takeLast(keep)
    }

    private fun readLines(): List<String> = try {
        if (file.exists()) file.readLines().filter { it.isNotEmpty() } else emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    private fun write() {
        val isOn = isOn.value ?: return
        val new = synchronized(waiting) {
            isScheduled = false
            val all = if (isOn) early + waiting else waiting.toList()
            early.clear()
            waiting.clear()
            all
        }
        if (new.isNotEmpty()) append(new)
    }

    private fun append(entries: List<T>) {
        val new = entries.map { json.encodeToString(serializer, it) }
        try {
            val count = (lines ?: readLines().size) + new.size
            if (count > keep + keep / 2) {
                val kept = (readLines() + new).takeLast(keep)
                val temporary = File(file.path + ".new")
                temporary.writeText(kept.joinToString("") { "\n" + it })
                if (!temporary.renameTo(file)) throw IOException()
                lines = kept.size
            } else {
                file.parentFile?.mkdirs()
                // The line break comes first, so that a line cut short can't spoil the next.
                FileOutputStream(file, true).use { out -> out.write(new.joinToString("") { "\n" + it }.toByteArray()) }
                lines = count
            }
        } catch (e: IOException) {
            lines = null
            Log.w("LogFile", "Couldn't write a debug log: ${e::class.simpleName}")
        }
    }

    private companion object {
        val BATCH = 2.seconds
        val json = Json { ignoreUnknownKeys = true }
    }
}
