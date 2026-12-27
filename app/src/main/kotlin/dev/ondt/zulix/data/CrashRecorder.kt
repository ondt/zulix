package dev.ondt.zulix.data

import android.content.Context
import android.os.Build
import android.os.Process
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.core.crash.CrashFile
import dev.ondt.zulix.core.crash.CrashKind
import dev.ondt.zulix.core.crash.CrashReports
import dev.ondt.zulix.core.crash.DeviceInfo
import dev.ondt.zulix.core.crash.RecentLog
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneId
import kotlin.system.exitProcess

/**
 * Writes down Java crashes as they happen, for the user to copy at the next start (see
 * [CrashStore]); nothing is ever sent anywhere. Static, so that it works from the very start of
 * the app and from anywhere, with no injection.
 */
object CrashRecorder {
    /** The screens open when it crashed, by name only, as "Home > Feed". */
    @Volatile var screens: String? = null

    /** The last lines of Zulix's own debug log, scrubbed as they come in. */
    val log = RecentLog(capacity = 50)

    /** Exact strings no report may hold, such as the account's API key and email. */
    @Volatile var secrets: List<String> = emptyList()
        private set(value) {
            field = value
            log.secrets = value
        }

    /** Keeps what tells of these [accounts] and their logins out of reports, also once they're logged out, as the log may still have it. */
    @Synchronized
    fun keepOut(accounts: List<Account>) {
        secrets =
            (secrets + accounts.flatMap { listOfNotNull(it.apiKey, it.email, it.push?.key) + it.requestedEmails }).filter {
                it.isNotEmpty()
            }.distinct()
    }

    fun folder(context: Context) = File(context.noBackupFilesDir, "crashes")

    fun device(context: Context) = DeviceInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE.toLong(),
        androidRelease = Build.VERSION.RELEASE,
        apiLevel = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        commit = BuildCommit.of(context),
    )

    /** Call first thing in the Application, so even a crash while starting is written down. */
    fun install(context: Context) {
        val folder = folder(context)
        val device = device(context)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write(folder, device, thread, error)
            } catch (_: Throwable) {
                // Out of memory or space: Android's own crash handling still comes next.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    private fun write(folder: File, device: DeviceInfo, thread: Thread, error: Throwable) {
        val now = System.currentTimeMillis()
        val text = CrashReports.uncaught(
            now,
            ZoneId.systemDefault(),
            device,
            thread.name,
            error,
            screens,
            log.snapshot(),
            secrets,
        )
        folder.mkdirs()
        val file = File(folder, CrashFile(now, CrashKind.JAVA).name)
        FileOutputStream(file).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        prune(folder)
    }

    /** Keeps the newest [CrashReports.KEEP] reports. */
    fun prune(folder: File) {
        val names = folder.list()?.toList() ?: return
        CrashFile.beyond(names, CrashReports.KEEP).forEach { File(folder, it).delete() }
    }
}
