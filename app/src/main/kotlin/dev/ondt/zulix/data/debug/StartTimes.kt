package dev.ondt.zulix.data.debug

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationStartInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.ConnectionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes

/** How long a start took to each of its points, in milliseconds. Those it didn't reach are null. */
@Serializable
data class StartEntry(
    /** When it began, in milliseconds since 1970. */
    val at: Long,
    val kind: Kind,
    /** Whether an earlier run left something to show, or null if this one still had it in memory. */
    val hadSaved: Boolean? = null,
    /** The app's code was loaded, and its screen being made. */
    val created: Long? = null,
    /** What an earlier run saved was read. */
    val opened: Long? = null,
    val firstFrame: Long? = null,
    /** The first list or messages were on screen. */
    val content: Long? = null,
    /** What the server answered was in what's shown. */
    val server: Long? = null,
    /** Whether the network was simulated to be worse than it is. */
    val isSimulated: Boolean = false,
) {
    enum class Kind {
        /** Android had to start the app. */
        COLD,

        /** It was running in the background, without a screen. */
        WARM,

        /** Not a start: nothing was recorded for a while until now. */
        NOT_RECORDED,
    }
}

/**
 * Times a start of the app's screen as it goes, in memory only: [StartLog] writes it down once
 * it's over. Static, as it begins before anything is injected. A process that Android starts for
 * a push or background work has no start until a screen opens.
 */
object StartTimes {
    /** Times by [SystemClock.uptimeMillis], which stands still while the phone sleeps. */
    data class Marks(
        val at: Long,
        val base: Long,
        val created: Long,
        val isCold: Boolean,
        val hadSaved: Boolean? = null,
        val opened: Long? = null,
        val firstFrame: Long? = null,
        val content: Long? = null,
        val server: Long? = null,
        /** The app left the screen, so whatever comes later says nothing about this start. */
        val hasLeft: Boolean = false,
    ) {
        val isOver get() = hasLeft || (content != null && server != null)
    }

    /** The latest start. */
    val current = MutableStateFlow<Marks?>(null)

    /** Set while nothing should be recorded. */
    @Volatile var isOff = false
        set(value) {
            field = value
            if (value) current.value = null
        }

    /** Whether the process had something else to do before it got a screen, or had one already. */
    @Volatile private var isRunning = false

    /** Call when Android starts part of the app without its main screen. */
    fun runsWithoutScreen() {
        isRunning = true
    }

    /** Call first thing when [activity] is made. */
    fun begin(activity: Activity) {
        val isCold = !isRunning
        isRunning = true
        // A rotation makes the screen anew, which is no start.
        if (isOff || activity.lastNonConfigurationInstance != null) return
        val now = SystemClock.uptimeMillis()
        val base = if (isCold) Process.getStartUptimeMillis() else now
        current.value = Marks(System.currentTimeMillis() - (now - base), base, now, isCold)
    }

    /** Call once [activity] has its content. Earlier, asking for its view would make it with the splash screen's theme. */
    fun watchFirstFrame(activity: Activity) {
        if (current.value == null) return
        val view = activity.window.decorView
        view.viewTreeObserver.addOnDrawListener(
            object : ViewTreeObserver.OnDrawListener {
                private var isDone = false

                override fun onDraw() {
                    if (isDone) return
                    isDone = true
                    val main = Handler(Looper.getMainLooper())
                    // Right after this frame is drawn.
                    main.postAtFrontOfQueue { mark { copy(firstFrame = firstFrame ?: it) } }
                    main.post { view.viewTreeObserver.removeOnDrawListener(this) } // not allowed while drawing
                }
            },
        )
    }

    fun on(event: ConnectionEvent) = when (event) {
        is ConnectionEvent.Opened -> mark { copy(opened = opened ?: it, hadSaved = hadSaved ?: event.isFromSaved) }
        is ConnectionEvent.Registered, is ConnectionEvent.Connected -> mark { copy(server = server ?: it) }
        else -> Unit
    }

    fun contentShown() = mark { copy(content = content ?: it) }

    fun left() = mark { copy(hasLeft = true) }

    private inline fun mark(change: Marks.(Long) -> Marks) {
        if (current.value?.isOver != false) return
        val now = SystemClock.uptimeMillis()
        current.update { if (it == null || it.isOver) it else it.change(now) }
    }
}

/** Put this next to the first thing worth looking at: it notes when that's on screen, if a start waits for it. */
@Composable
fun StartContentShown() = LaunchedEffect(Unit) {
    val start = StartTimes.current.value
    if (start == null || start.isOver || start.content != null) return@LaunchedEffect
    withFrameNanos {} // the frame after the one it's first in
    StartTimes.contentShown()
}

/** Writes each start down once it's over. */
@Singleton
class StartLog @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val logs: DebugLogs,
    private val simulation: NetworkSimulation,
) {
    /** Runs until cancelled. */
    suspend fun keep() = logs.whileOn {
        StartTimes.current.filterNotNull().distinctUntilChangedBy { it.at }.collectLatest { start ->
            withTimeoutOrNull(PATIENCE) { StartTimes.current.first { it == null || it.at != start.at || it.isOver } }
            val marks = StartTimes.current.value?.takeIf { it.at == start.at } ?: return@collectLatest
            StartTimes.current.value = null
            logs.starts.add(entry(marks))
        }
    }

    private fun entry(marks: StartTimes.Marks): StartEntry {
        var base = marks.base
        var isCold = marks.isCold
        if (isCold && Build.VERSION.SDK_INT >= 35) {
            val info = processStart()
            if (info != null && info.reason !in SCREEN_REASONS) {
                // Something else started the process, so the start began with the screen.
                isCold = false
                base = marks.created
            } else {
                // When you tapped, a moment before the process began.
                val launched = info?.startupTimestamps?.get(ApplicationStartInfo.START_TIMESTAMP_LAUNCH)?.div(1_000_000)
                if (launched != null && launched in base - LONGEST_LAUNCH..base) base = launched
            }
        }
        return StartEntry(
            at = marks.at + (base - marks.base),
            kind = if (isCold) StartEntry.Kind.COLD else StartEntry.Kind.WARM,
            hadSaved = marks.hadSaved,
            created = marks.created - base,
            opened = marks.opened?.minus(base),
            firstFrame = marks.firstFrame?.minus(base),
            content = marks.content?.minus(base),
            server = marks.server?.minus(base),
            isSimulated = simulation.mode != Simulation.NORMAL,
        )
    }

    /** What Android noted about this process's start. */
    @RequiresApi(35)
    private fun processStart(): ApplicationStartInfo? = runCatching {
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessStartReasons(1)
            .firstOrNull { it.pid == Process.myPid() }
    }.getOrNull()

    private companion object {
        /** A start that takes longer is written down as far as it got. */
        val PATIENCE = 1.minutes

        /** Android's own time before a process begins is well under this, in milliseconds. */
        const val LONGEST_LAUNCH = 5_000L

        @get:RequiresApi(35)
        val SCREEN_REASONS
            get() = setOf(
                ApplicationStartInfo.START_REASON_LAUNCHER,
                ApplicationStartInfo.START_REASON_LAUNCHER_RECENTS,
                ApplicationStartInfo.START_REASON_START_ACTIVITY,
            )
    }
}
