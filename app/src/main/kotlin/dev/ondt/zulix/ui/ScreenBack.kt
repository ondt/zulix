// TODO: When a Navigation 3 release adds predictivePopTransformSpec, draw the back gesture with it
// instead of GestureLook's own drawing here. Waiting on that release; see also ScreenMotion.kt.
package dev.ondt.zulix.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.theme.Veil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * How far a back gesture has shrunk what it's leaving, and how it settles when let go. Material's
 * predictive back for a shared axis: the screen shrinks toward the side the
 * finger comes from and follows it a little up or down. Going through, it grows back as it leaves,
 * with the spring the slides use; let go early, it swiftly returns (the motion scheme's fast
 * spatial spec).
 */
@Stable
internal open class GestureLook(private val scope: CoroutineScope) {
    /** The gesture's progress, eased: 0 at rest, 1 across the whole screen. */
    var amount by mutableFloatStateOf(0f)
        private set

    /** How far the finger moved up or down, in pixels. */
    var rawY by mutableFloatStateOf(0f)
        private set

    /** The veil over the screen below: 1 during a gesture, fading out as it goes through. */
    var veil by mutableFloatStateOf(0f)
        private set
    var pivot by mutableFloatStateOf(ScreenMotion.PIVOT_LEFT_EDGE)
        private set

    var cancelSpec: AnimationSpec<Float> = spring()
    private var startY = 0f
    private var settling: Job? = null
    private var afterSettling: (() -> Unit)? = null

    protected fun begin(event: NavigationEvent) {
        finishSettling()
        startY = event.touchY
        pivot = if (event.swipeEdge == NavigationEvent.EDGE_RIGHT) ScreenMotion.PIVOT_RIGHT_EDGE else ScreenMotion.PIVOT_LEFT_EDGE
        veil = 1f
        follow(event)
    }

    protected fun follow(event: NavigationEvent) {
        amount = ScreenMotion.GestureEasing.transform(event.progress.coerceIn(0f, 1f))
        rawY = event.touchY - startY
    }

    /** Grows back while the transition that takes over runs, as Material's catch-up does. */
    protected fun settleThrough(then: () -> Unit) = settle(CommitSpec, through = true, then)

    /** Returns to full size, then [then]. */
    protected fun settleBack(then: () -> Unit) = settle(cancelSpec, through = false, then)

    private fun settle(spec: AnimationSpec<Float>, through: Boolean, then: () -> Unit) {
        afterSettling = then
        settling = scope.launch {
            coroutineScope {
                launch { animate(amount, 0f, animationSpec = spec) { value, _ -> amount = value } }
                launch { animate(rawY, 0f, animationSpec = spec) { value, _ -> rawY = value } }
                if (through) launch { animate(veil, 0f, animationSpec = spec) { value, _ -> veil = value } }
            }
            settling = null
            finishSettling()
        }
    }

    /** Ends a gesture's settling at once, as another one starts. */
    protected fun finishSettling() {
        settling?.cancel()
        settling = null
        val then = afterSettling
        afterSettling = null
        amount = 0f
        rawY = 0f
        veil = 0f
        then?.invoke()
    }

    private companion object {
        /** slideInHorizontally's own spring, which the screens' slides use. */
        val CommitSpec = spring<Float>(stiffness = Spring.StiffnessMediumLow)
    }
}

/**
 * Android's back for the screens of [ScreenStack], which stand on a
 * dispatcher of their own: this passes each back on to it.
 *
 * - The back button of 3-button navigation, or a back key, arrives as a back from no edge
 *   ([NavigationEvent.EDGE_NONE]). Android 16 starts it on the press and may send progress for
 *   it, while the button is held (its long press preview) and as it's let go, but there's no
 *   finger to follow, so that's all left out: only its end is passed on, so the screen pops
 *   exactly as with the app's back arrow ([ScreenMotion.Backward]), and a long press let go
 *   without going back leaves everything as it was. Older versions only send the end.
 * - A back gesture is drawn here, frame by frame: the screen being left shrinks with the finger
 *   and the one below shows behind it, veiled, a fifth of the width to the left. ScreenStack is
 *   only told that it started, once [beforeBack] has brought the screen below up to date (a few
 *   frames at most), so it shows the screen below where
 *   [ScreenMotion.BackwardAfterGesture] begins. When the gesture goes through, ScreenStack plays
 *   that while the screens grow back to full size; when it's let go early, the screen returns to
 *   full size first and only then is ScreenStack told, so the screen below doesn't vanish from
 *   around it.
 * - Anything else, such as going back to the start tab, is passed on as it comes.
 *
 * While no screen wants back, this doesn't either, so Android can show its own back to the home
 * screen.
 *
 * Everything composed on the screens gets this as [LocalNavigationEventDispatcherOwner], also what
 * opens in a window of its own, but back goes to the window that has the focus: a sheet uses
 * [dev.ondt.zulix.ui.components.AppBottomSheet], which takes back from its own window, never
 * ModalBottomSheet directly.
 */
@Stable
internal class ScreenBack(private val backScope: CoroutineScope) :
    GestureLook(backScope),
    NavigationEventDispatcherOwner {
    override val navigationEventDispatcher = NavigationEventDispatcher()
    var backStack: List<Any> = emptyList()

    /**
     * Runs as going back starts, before a gesture reveals the screen below: it brings what that
     * screen shows up to date, so it shows it current from the gesture's first frame.
     */
    var beforeBack: suspend () -> Unit = {}

    /**
     * What the screen on top still has to tell the one below before [beforeBack], such as the media viewer which item to show.
     * Going back then waits for both, but not for long: [TELL_LIMIT] and [PREPARE_LIMIT].
     */
    var beforeLeaving: (suspend () -> Unit)? = null

    /** Has the screen below brought up to date again, as something changed for it since it last was ([Places.outdateBelow]). */
    var outdateBelow: (hasTime: Boolean) -> Unit = {}

    /** A gesture's start, until ScreenStack has been told after [beforeBack]. */
    private var unrelayed: NavigationEvent? = null
    private var preparing: Job? = null

    private enum class Mode { NONE, BUTTON, SCREENS, PASS_ON, DRAG }
    private var mode = Mode.NONE

    val systemBack: NavigationEventHandler<NavigationEventInfo> = SystemBack()
    private val relay = Relay()

    private inner class SystemBack : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            // A screen's own drag back goes on; a back that ends meanwhile ends it ([endDrag]).
            if (mode == Mode.DRAG) return
            finishSettling()
            if (event.swipeEdge == NavigationEvent.EDGE_NONE) {
                mode = Mode.BUTTON
                // The pop waits for the button to be let go; the screen below starts getting ready now.
                preparing = backScope.launch(start = CoroutineStart.UNDISPATCHED) { if (beforeLeaving != null) prepare() else beforeBack() }
            } else {
                start(event)
            }
        }

        override fun onBackProgressed(event: NavigationEvent) = when (mode) {
            Mode.SCREENS -> follow(event)

            Mode.PASS_ON -> relay.progressed(event)

            // A button's progress has no finger behind it: the button goes back as the arrow does.
            Mode.BUTTON, Mode.NONE, Mode.DRAG -> Unit
        }

        override fun onBackCompleted() {
            if (mode == Mode.DRAG) return endDrag(goesBack = true)
            val was = mode
            mode = Mode.NONE
            // Before Android 16, only the end of a back comes from the button.
            if (was == Mode.NONE && beforeLeaving != null) {
                preparing = backScope.launch(start = CoroutineStart.UNDISPATCHED) { prepare() }
            }
            onceReady {
                relayStart()
                relay.completed()
                if (was == Mode.SCREENS) settleThrough {}
            }
        }

        override fun onBackCancelled() {
            val was = mode
            mode = Mode.NONE
            when (was) {
                Mode.SCREENS -> if (unrelayed != null) {
                    // ScreenStack never heard of it.
                    preparing?.cancel()
                    unrelayed = null
                    settleBack {}
                } else {
                    settleBack { relay.cancelled() }
                }

                Mode.PASS_ON -> relay.cancelled()

                Mode.BUTTON, Mode.NONE, Mode.DRAG -> Unit
            }
        }
    }

    private inner class Relay : NavigationEventInput() {
        override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
            systemBack.isBackEnabled = hasEnabledHandlers
        }
        fun started(event: NavigationEvent) = dispatchOnBackStarted(event)
        fun progressed(event: NavigationEvent) = dispatchOnBackProgressed(event)
        fun completed() = dispatchOnBackCompleted()
        fun cancelled() = dispatchOnBackCancelled()
    }

    init {
        navigationEventDispatcher.addInput(relay)
    }

    /**
     * Before going back: what the screen on top has to tell, and then the screen below. That one is brought up to date even if
     * the first took too long, so that it never shows what it had before.
     */
    suspend fun prepare() {
        beforeLeaving?.let { withTimeoutOrNull(TELL_LIMIT) { it() } }
        withTimeoutOrNull(PREPARE_LIMIT) { beforeBack() }
    }

    /** Runs [goBack] at once, or for a screen with [beforeLeaving] once the screen below is ready. */
    private fun onceReady(goBack: () -> Unit) {
        val job = preparing?.takeIf { beforeLeaving != null && it.isActive } ?: return goBack()
        backScope.launch(start = CoroutineStart.UNDISPATCHED) {
            job.join()
            goBack()
        }
    }

    private fun start(event: NavigationEvent) {
        val stack = backStack
        if (stack.size < 2) {
            mode = Mode.PASS_ON
            relay.started(event)
            return
        }
        mode = Mode.SCREENS
        begin(event)
        preparing?.cancel()
        unrelayed = NavigationEvent(
            swipeEdge = event.swipeEdge,
            progress = 0f,
            touchX = event.touchX,
            touchY = event.touchY,
            frameTimeMillis = event.frameTimeMillis,
        )
        // ScreenStack shows the screen below once told, so that waits for it to be ready, a few
        // frames at most.
        preparing = backScope.launch {
            prepare()
            relayStart()
        }
    }

    /**
     * A drag on the screen on top that may take it back, such as the media viewer's swipe to
     * close. ScreenStack shows the screen below as for a back gesture, once [beforeBack] has
     * brought it up to date, but nothing here shrinks or veils anything: the screen draws the drag
     * itself. Returns false while going back can't start, and then [endDrag] does nothing.
     */
    fun startDrag(): Boolean {
        if (mode != Mode.NONE || backStack.size < 2) return false
        finishSettling()
        mode = Mode.DRAG
        preparing?.cancel()
        unrelayed = NavigationEvent(touchX = 0f, touchY = 0f, progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT, frameTimeMillis = 0L)
        preparing = backScope.launch(start = CoroutineStart.UNDISPATCHED) {
            prepare()
            relayStart()
        }
        return true
    }

    /** The drag let go: back to the screen below if [goesBack], else the screen below goes away again. */
    fun endDrag(goesBack: Boolean) {
        if (mode != Mode.DRAG) return
        mode = Mode.NONE
        when {
            goesBack -> onceReady {
                relayStart()
                relay.completed()
            }

            unrelayed != null -> {
                // ScreenStack never heard of it.
                preparing?.cancel()
                unrelayed = null
            }

            else -> relay.cancelled()
        }
    }

    /** Tells ScreenStack that a gesture started, unless it was told already. */
    private fun relayStart() {
        val event = unrelayed ?: return
        unrelayed = null
        preparing?.cancel()
        relay.started(event)
    }

    /**
     * Draws each screen as the gesture has it. Which one is being left and which one is below
     * comes from ScreenStack's transition: the one leaving is on its way out, the one below on
     * its way in. Outside a gesture this draws them as they are.
     */
    fun <T : Any> decorator(): NavEntryDecorator<T> = NavEntryDecorator { entry ->
        val margin = with(LocalDensity.current) { ScreenMotion.DisplayMargin.toPx() }
        val transition = checkNotNull(LocalEntryTransition.current) { "Not on a screen" }
        Box(entryLayer({ transition.currentState }, { transition.targetState }, margin), propagateMinConstraints = true) {
            entry.Content()
        }
    }

    private fun entryLayer(current: () -> EnterExitState, target: () -> EnterExitState, margin: Float): Modifier = Modifier
        .graphicsLayer {
            val scale = ScreenMotion.gestureScale(amount)
            if (target() == EnterExitState.PostExit) {
                scaleX = scale
                scaleY = scale
                translationX = ScreenMotion.gestureShiftX(size.width, scale, pivot)
                translationY = ScreenMotion.gestureShiftY(rawY, size.height, scale, margin)
            } else if (current() == EnterExitState.PreEnter && veil > 0f) {
                scaleX = scale - ScreenMotion.BELOW_SHRINK * veil
                scaleY = scaleX
                translationY = ScreenMotion.gestureShiftY(rawY, size.height, scale, margin)
            }
        }
        .drawWithContent {
            drawContent()
            if (veil > 0f && current() == EnterExitState.PreEnter) drawRect(Veil, alpha = veil)
        }

    fun dispose() {
        systemBack.remove()
        navigationEventDispatcher.dispose()
    }

    private companion object {
        /** How long going back waits at most for the screen below to be up to date before it shows. */
        val PREPARE_LIMIT = 150.milliseconds

        /** The same for [beforeLeaving]: enough for messages from the store, not for those from the server. */
        val TELL_LIMIT = 150.milliseconds
    }
}

/** The back of the screens themselves. Each of them has a dispatcher of its own as [LocalNavigationEventDispatcherOwner]. */
internal val LocalScreenBack = staticCompositionLocalOf<ScreenBack?> { null }

/** Android's back for the screens, from the activity's back to [ScreenBack]'s own dispatcher. */
@Composable
internal fun rememberScreenBack(
    backStack: List<Any>,
    outdateBelow: (hasTime: Boolean) -> Unit = {},
    beforeBack: suspend () -> Unit,
): ScreenBack {
    val scope = rememberCoroutineScope()
    val system = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "No back dispatcher" }
    val back = remember(scope) { ScreenBack(scope) }
    val cancelSpec = SteadyMotion.fastSpatialSpec<Float>()
    SideEffect {
        back.backStack = backStack
        back.cancelSpec = cancelSpec
        back.beforeBack = beforeBack
        back.outdateBelow = outdateBelow
    }
    DisposableEffect(system, back) {
        system.navigationEventDispatcher.addHandler(back.systemBack)
        onDispose { back.dispose() }
    }
    return back
}
