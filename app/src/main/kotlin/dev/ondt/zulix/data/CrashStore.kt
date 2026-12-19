package dev.ondt.zulix.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.crash.CrashFile
import dev.ondt.zulix.core.crash.CrashKind
import dev.ondt.zulix.core.crash.CrashReports
import dev.ondt.zulix.core.crash.Tombstone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The saved crash reports, in the app's private files where "Clear cache" leaves them: those
 * [CrashRecorder] wrote, and on Android 11 and later the native crashes and ANRs that Android
 * recorded, found at the next start. Only the user ever sees them, and copies or shares them by hand.
 */
@Singleton
class CrashStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val folder = CrashRecorder.folder(context)
    private val stateFile = File(folder, "state")

    private val _unseen = MutableStateFlow<List<CrashFile>>(emptyList())

    /** Reports from since the user last looked, newest first. */
    val unseen: StateFlow<List<CrashFile>> = _unseen

    private val _all = MutableStateFlow<List<CrashFile>>(emptyList())

    /** Every saved report, newest first. */
    val all: StateFlow<List<CrashFile>> = _all

    /** Once a start: saves what Android recorded about the last run's end, then finds the unseen reports. */
    suspend fun checkAtStart() = withContext(Dispatchers.IO) {
        try {
            folder.mkdirs()
            val state = readState()
            if (Build.VERSION.SDK_INT >= 30) saveExitReasons(state)
            writeState(state.copy(checked = System.currentTimeMillis(), version = CrashRecorder.device().app))
            CrashRecorder.prune(folder)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't check for crashes", e)
        }
        refresh()
    }

    fun read(file: CrashFile): String? = try {
        File(folder, file.name).takeIf { it.isFile }?.readText()
    } catch (e: Exception) {
        null
    }

    /** All the unseen reports as one text, for copying them at once. */
    suspend fun readAll(files: List<CrashFile>): String = withContext(Dispatchers.IO) {
        files.mapNotNull(::read).joinToString("\n\n")
    }

    /** The user has seen the prompt: it doesn't come again for these. */
    suspend fun markSeen() = withContext(Dispatchers.IO) {
        val newest = list().maxOfOrNull { it.timeMillis } ?: return@withContext
        writeState(readState().let { it.copy(seen = maxOf(it.seen, newest)) })
        refresh()
    }

    suspend fun delete(file: CrashFile) = withContext(Dispatchers.IO) {
        File(folder, file.name).delete()
        refresh()
    }

    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        list().forEach { File(folder, it.name).delete() }
        refresh()
    }

    private suspend fun refresh() = withContext(Dispatchers.IO) {
        val files = list()
        val seen = readState().seen
        _all.value = files
        _unseen.value = files.filter { it.timeMillis > seen }
    }

    private fun list(): List<CrashFile> = folder.list().orEmpty().mapNotNull(CrashFile::parse).sortedByDescending { it.timeMillis }

    @RequiresApi(30)
    private fun saveExitReasons(state: State) {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return
        val now = System.currentTimeMillis()
        // The first time, only native crashes and ANRs from the last day: those come with traces.
        val firstTime = state.checked == 0L
        val since = if (firstTime) now - 24 * 60 * 60 * 1000L else state.checked
        val javaCrashes = list().filter { it.kind == CrashKind.JAVA }.map { it.timeMillis }
        for (exit in manager.getHistoricalProcessExitReasons(context.packageName, 0, 0)) {
            if (exit.timestamp <= since) continue
            val kind = when (exit.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashKind.NATIVE
                ApplicationExitInfo.REASON_ANR -> CrashKind.ANR
                ApplicationExitInfo.REASON_CRASH -> CrashKind.CRASH
                else -> continue
            }
            if (kind == CrashKind.CRASH) {
                if (firstTime) continue
                // Already written down by CrashRecorder, with much more in it.
                if (javaCrashes.any { it in exit.timestamp - 120_000..exit.timestamp + 5_000 }) continue
            }
            val trace = if (kind == CrashKind.CRASH) null else trace(exit)
            val text = CrashReports.exit(
                kind, exit.timestamp, ZoneId.systemDefault(),
                app = state.version ?: "an earlier Zulix (not known which)", device = CrashRecorder.device(),
                description = exit.description, importance = importance(exit.importance), trace = trace,
                secrets = CrashRecorder.secrets,
            )
            File(folder, CrashFile(exit.timestamp, kind).name).writeText(text)
        }
    }

    /** The ANR trace or the native crash's tombstone, if Android kept one, read only as far as is shown. */
    @RequiresApi(30)
    private fun trace(exit: ApplicationExitInfo): String? = try {
        exit.traceInputStream?.use { stream ->
            val bytes = stream.readNBytesCompat(MAX_TRACE_BYTES)
            Tombstone.toText(bytes)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the trace of an exit", e)
        null
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < max) {
            val read = read(buffer, 0, minOf(buffer.size, max - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun importance(importance: Int) = when {
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "on screen"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "running in the background"
        else -> "in the background, not doing anything"
    }

    /** [seen]: the newest report the user was told about. [checked]: when Android's records were last read. */
    private data class State(val seen: Long = 0, val checked: Long = 0, val version: String? = null)

    private fun readState(): State = try {
        val values = stateFile.takeIf { it.isFile }?.readLines().orEmpty()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        State(values["seen"]?.toLongOrNull() ?: 0, values["checked"]?.toLongOrNull() ?: 0, values["version"])
    } catch (e: Exception) {
        State()
    }

    private fun writeState(state: State) {
        folder.mkdirs()
        stateFile.writeText("seen=${state.seen}\nchecked=${state.checked}\n" + (state.version?.let { "version=$it\n" } ?: ""))
    }

    private companion object {
        const val TAG = "CrashStore"

        /** Tombstones can be megabytes, mostly memory maps; the part that's shown comes first. */
        const val MAX_TRACE_BYTES = 4 * 1024 * 1024
    }
}
