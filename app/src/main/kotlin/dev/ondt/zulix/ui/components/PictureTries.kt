package dev.ondt.zulix.ui.components

import android.graphics.ImageDecoder
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.network.HttpException
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.data.NoFrameException
import dev.ondt.zulix.data.VideoRefusedException
import dev.ondt.zulix.ui.isAtRest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Follows the connection to the server, for the pictures that wait for it. */
@Stable
class Reconnects {
    /** How often it has come back. */
    var count by mutableIntStateOf(0)
        internal set
    var isLive by mutableStateOf(true)
        internal set

    /** A screen full of pictures that failed together loads again a few at a time. */
    internal val turns = Semaphore(4)
}

val LocalReconnects = staticCompositionLocalOf { Reconnects() }

@Composable
fun rememberReconnects(status: StateFlow<ConnectionStatus>): Reconnects {
    val reconnects = remember(status) { Reconnects().apply { isLive = status.value == ConnectionStatus.LIVE } }
    LaunchedEffect(status) {
        status.collect {
            val isLive = it == ConnectionStatus.LIVE
            if (isLive && !reconnects.isLive) reconnects.count++
            reconnects.isLive = isLive
        }
    }
    return reconnects
}

/**
 * The tries at loading a picture, which Coil gives up on after one. A picture that failed and is on screen is loaded again by
 * itself: after each of [WAITS] if the failure can pass, and when the connection to the server is back. These tries don't show
 * unless one works. [again] loads it at once.
 */
@Stable
class PictureTries internal constructor(private val reconnects: Reconnects) {
    /** Which try this is. Put it into a key around the picture, so that another one loads it anew. */
    var number by mutableIntStateOf(0)
        private set

    /** Whether to show that it failed, also while it's loaded again by itself. */
    var isFailed by mutableStateOf(false)
        private set

    /** Whether it failed before and is being loaded again on a tap. */
    var isAgain by mutableStateOf(false)
        private set

    /** Whether a try has failed, and none has worked since. */
    internal var needsMore by mutableStateOf(false)
        private set

    /** Whether the latest try is over and failed. */
    private var isOver by mutableStateOf(false)
    private var isOnScreen by mutableStateOf(false)
    private var hiddenSince: TimeMark? = null
    private var canPass = false
    private var waits = 0
    private var reconnectsBefore = reconnects.count
    private var since: TimeMark = TimeSource.Monotonic.markNow()

    fun again() {
        waits = 0
        isFailed = false
        isAgain = true
        next()
    }

    private fun next() {
        reconnectsBefore = reconnects.count
        since = TimeSource.Monotonic.markNow()
        isOver = false
        number++
    }

    fun onSuccess() {
        isAgain = false
        isFailed = false
        needsMore = false
        waits = 0
    }

    fun onError(error: Throwable) = onError(mayPass(error))

    /** [canPass] says whether the same address may work later. */
    fun onError(canPass: Boolean) {
        this.canPass = canPass
        isOver = true
        needsMore = true
        // One on a tap shows it a little later if it was over at once.
        if (!isAgain) isFailed = true
    }

    internal val onVisible: (Boolean) -> Unit = {
        // A new try takes the picture off the screen for a moment, too.
        if (it && hiddenSince?.let { mark -> mark.elapsedNow() > SHORTEST_AWAY } == true) waits = 0
        if (!it) hiddenSince = TimeSource.Monotonic.markNow()
        isOnScreen = it
    }

    internal suspend fun keepTrying() {
        while (true) {
            snapshotFlow { isOver }.first { it }
            if (isAgain) {
                delay((SHORTEST_TRY - since.elapsedNow()).coerceAtLeast(Duration.ZERO))
                isAgain = false
                isFailed = true
            }
            val last = number
            snapshotFlow { isOnScreen || number != last }.first { it }
            val wait = if (canPass) WAITS.getOrNull(waits) else null
            // Also if it came back during the try.
            val isInterrupted = withTimeoutOrNull(wait ?: Duration.INFINITE) {
                snapshotFlow { number != last || !isOnScreen || reconnects.count != reconnectsBefore }.first { it }
            } != null
            if (!isInterrupted && !reconnects.isLive) {
                snapshotFlow { number != last || !isOnScreen || reconnects.count != reconnectsBefore }.first { it }
            }
            if (number != last || !isOnScreen) continue
            val isBack = reconnects.count != reconnectsBefore
            reconnects.turns.withPermit {
                if (number != last || !isOnScreen) return@withPermit
                waits = if (isBack) 0 else waits + 1
                next()
                // One that hangs doesn't keep the others waiting.
                withTimeoutOrNull(LONGEST_TURN) { snapshotFlow { isOver || number != last + 1 }.first { it } }
            }
        }
    }
}

/** For the picture at [source], which also needs [triedAgain]. */
@Composable
fun rememberPictureTries(source: Any?): PictureTries {
    val reconnects = LocalReconnects.current
    val tries = remember(source, reconnects) { PictureTries(reconnects) }
    if (tries.needsMore && !isAtRest()) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(tries, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { tries.keepTrying() } }
    }
    return tries
}

/** Tells [tries] whether the picture is on screen, once that matters. */
fun Modifier.triedAgain(tries: PictureTries): Modifier =
    if (tries.needsMore) onVisibilityChanged(minFractionVisible = 0f, callback = tries.onVisible) else this

/** Whether what failed with [error] may load another time: not what's refused, gone, or no picture this phone can read. */
fun mayPass(error: Throwable): Boolean {
    val code = (error as? HttpException)?.response?.code ?: (error as? VideoRefusedException)?.code
    return when {
        code != null -> code >= 500 || code == 408 || code == 429
        error is NoFrameException -> false
        Build.VERSION.SDK_INT >= 28 && error is ImageDecoder.DecodeException -> false
        else -> error is IOException
    }
}

private val WAITS = listOf(2.seconds, 10.seconds, 30.seconds)

/** Without a network a try fails at once, and a spinner for a moment would look as if the tap did nothing. */
private val SHORTEST_TRY = 600.milliseconds
private val SHORTEST_AWAY = 1.seconds
private val LONGEST_TURN = 5.seconds
