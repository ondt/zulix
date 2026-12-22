package dev.ondt.zulix.data.debug

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DebugOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the debug page's logs show, written while debugging is on, on this phone only, and deleted
 * at logout. They hold times, counts, kinds of things and the IDs of messages and channels, and
 * nothing else: no text, name, topic, server address, login, token or error message. "Clear cache"
 * and backups leave them alone. An entry takes about 200 bytes at most, so together they stay
 * under 250 KB.
 */
@Singleton
class DebugLogs @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val options: DebugOptions,
    @param:AppScope private val scope: CoroutineScope,
) {
    /** The debug page's main switch, or null until it's read. */
    private val isOn = MutableStateFlow<Boolean?>(null)

    val connection = log("connection", ConnectionEntry.serializer(), keep = 500) {
        ConnectionEntry(System.currentTimeMillis(), ConnectionEntry.What.NOT_RECORDED)
    }
    val pushes = log("pushes", PushEntry.serializer(), keep = 200) {
        PushEntry(System.currentTimeMillis(), PushEntry.What.NOT_RECORDED)
    }
    val starts = log("starts", StartEntry.serializer(), keep = 20) {
        StartEntry(System.currentTimeMillis(), StartEntry.Kind.NOT_RECORDED)
    }
    private val all = listOf(connection, pushes, starts)

    init {
        scope.launch {
            options.loaded()
            options.effective.map { it.isOn }.distinctUntilChanged().collect { now ->
                val before = isOn.value
                StartTimes.isOff = !now
                if (now && before == false) all.forEach { it.resume() }
                if (!now && before == true) all.forEach { it.flush() }
                isOn.value = now
            }
        }
    }

    private fun <T : Any> log(name: String, serializer: KSerializer<T>, keep: Int, gap: () -> T) =
        LogFile({ File(folder(context), name) }, serializer, keep, isOn, scope, gap)

    /** Whether entries are taken, which they are too until it's known. */
    val isRecording get() = isOn.value != false

    /** Writes what [log] has now, for when the app may be ended before its next write. */
    suspend fun save(log: LogFile<*>) {
        isOn.first { it != null }
        log.flush()
    }

    /** Runs [block] whenever recording is on, and cancels it when it's turned off. */
    suspend fun whileOn(block: suspend CoroutineScope.() -> Unit): Unit =
        isOn.filterNotNull().collectLatest { if (it) coroutineScope(block) }

    suspend fun clear() = all.forEach { it.clear() }

    companion object {
        fun folder(context: Context) = File(context.noBackupFilesDir, "debug")
    }
}
