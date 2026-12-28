package dev.ondt.zulix.ui.components

import android.view.View
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.WindowCompat
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.findViewTreeNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.WhileShown
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Material's modal bottom sheet, which Android's back closes.
 *
 * A sheet is a window of its own, and while it's open, Android sends back to that window's own
 * back dispatcher. The sheet's back handler, though, stands on whatever the composition provides
 * as [LocalNavigationEventDispatcherOwner], and the screens provide [dev.ondt.zulix.ui.ScreenBack]
 * there, which back never reaches while the sheet is open: back did nothing. So each sheet gets a
 * [WindowBack], which its window's back reaches, and the sheet's handler, and any in its content,
 * stand on that.
 *
 * In the content of another sheet, it's no window of its own but a step of that sheet: see [SheetSteps]. Both need their
 * state from [rememberFullSheetState] for that. One that opens half way is a [HalfOpenSheet]. TalkBack then says [title] for it, and while it [isReady] not, the sheet
 * waits a moment, so that it goes to the right height at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState,
    title: String? = null,
    isReady: Boolean = true,
    /** A field in it has the focus at once, so a keyboard that's open stays. */
    keepsKeyboard: Boolean = false,
    /** The same if there's no keyboard yet: it opens, and the sheet waits a moment for it, so that both come up together. */
    opensKeyboard: Boolean = false,
    /** Keeps it out of screenshots and the list of recent apps. */
    isSecret: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    LocalSheetSteps.current?.let { return SheetStep(it, onDismissRequest, title, isReady, opensKeyboard, content) }
    val steps = rememberSheetSteps(sheetState)
    if (steps.hasLeft) return SideEffect(onDismissRequest)
    steps.keyboard.isKept = keepsKeyboard || opensKeyboard
    steps.keyboard.opens = opensKeyboard
    val back = rememberWindowBack()
    // Before the sheet, so that it's disposed after the sheet's own handler has left it.
    DisposableEffect(back) { onDispose { back.dispose() } }
    val motion = MaterialTheme.motionScheme
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides back) {
        MotionTheme(SteadyMotion) {
            WhileShown {
                ModalBottomSheet(
                    steps::dismiss,
                    sheetState = sheetState,
                    sheetGesturesEnabled = !steps.isLeaving,
                    // Going to a lower step, the spot of a double tap is outside by the second one.
                    properties = ModalBottomSheetProperties(
                        securePolicy = if (isSecret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
                        shouldDismissOnClickOutside = !steps.isMoving,
                    ),
                    // The sheet opens as soon as it has any height, so it has none before all of it is built.
                    dragHandle = { Box(Modifier.goneUnless { steps.first.built.isShown }) { BottomSheetDefaults.DragHandle() } },
                    contentWindowInsets = { sheetInsets(steps, all = true) },
                ) {
                    // In the sheet's own window.
                    val view = LocalView.current
                    SideEffect { (view.parent as? DialogWindowProvider)?.window?.showNavigationButtonsPlainly() }
                    DisposableEffect(view, back) {
                        back.attach(view)
                        onDispose { back.detach() }
                    }
                    GivesWay(steps)
                    if (keepsKeyboard || opensKeyboard) KeepKeyboard(steps.keyboard.takeIf { opensKeyboard })
                    MotionTheme(motion) { SheetContent(steps, onDismissRequest, below = sheetInsets(steps), first = content) }
                }
            }
        }
    }
}

/**
 * Shows [sheet] for what's [open], and gives it what closes it. Only this composes as that changes. Read by the list around it,
 * it would compose all of the list's rows in the same frames in which the sheet comes and goes.
 */
@Composable
fun <T : Any> SheetFor(open: MutableState<T?>, sheet: @Composable (open: T, onDismiss: () -> Unit) -> Unit) {
    open.value?.let { sheet(it) { open.value = null } }
}

private fun Modifier.goneUnless(isThere: () -> Boolean) = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    if (isThere()) layout(content.width, content.height) { content.place(0, 0) } else layout(0, 0) {}
}

/**
 * A window over the whole screen for a sheet that shows more than itself, which Material's modal
 * bottom sheet has no place for. It draws nothing of its own, no scrim either, and gives back to
 * its content, as [AppBottomSheet] does.
 *
 * [content] gets how much of its shrinking for a back gesture Material's sheet has done, from 0 to
 * 1, for what moves along with it: the sheet keeps that to itself. [shrinksOnBack] is asked as a
 * gesture starts, and is false while something in the sheet takes back instead. While [isOnBlack], the navigation bar is
 * light whatever the theme.
 */
@Composable
fun SheetWindow(
    onDismissRequest: () -> Unit,
    shrinksOnBack: () -> Boolean = { true },
    isOnBlack: () -> Boolean = { false },
    content: @Composable (backShrinking: () -> Float) -> Unit,
) = WhileShown {
    val isKeyboardBelow = hasKeyboard()
    Dialog(
        onDismissRequest,
        // Back goes to the sheet's own handler.
        DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            scrimAlpha = 0f,
        ),
    ) {
        val view = LocalView.current
        val isDark = ZulixTheme.colors.isDark || isOnBlack()
        val back = rememberWindowBack(shrinksOnBack)
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            // The sheet has its own animation, and what's behind it must not move or fade with the window.
            window.setWindowAnimations(0)
            window.showNavigationButtonsPlainly()
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !isDark
        }
        DisposableEffect(view) {
            // On a scrim. Only once, as [StatusBarIcons] changes it from then on.
            (view.parent as? DialogWindowProvider)?.window?.let {
                WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = false
            }
            onDispose {}
        }
        DisposableEffect(back) { onDispose { back.dispose() } }
        DisposableEffect(view, back) {
            back.attach(view)
            onDispose { back.detach() }
        }
        CompositionLocalProvider(
            LocalNavigationEventDispatcherOwner provides back,
            LocalKeyboardBelow provides isKeyboardBelow,
        ) { content { back.shrinking } }
    }
}

@Composable
private fun rememberWindowBack(shrinksSheet: () -> Boolean = { true }): WindowBack {
    val scope = rememberCoroutineScope()
    return remember { WindowBack(scope, shrinksSheet) }
}

/**
 * Android's back for what's in a window of its own, from that window's back dispatcher to one of
 * this, as [dev.ondt.zulix.ui.ScreenBack] does for the screens.
 *
 * The back button of 3-button navigation, or a back key, arrives as a back from no edge
 * ([NavigationEvent.EDGE_NONE]). Android 16 starts it on the press and may send progress for it,
 * but there's no finger to follow, so only its end is passed on: a sheet closes as it does on a
 * tap outside it, not with its predictive back, and a long press let go without going back leaves
 * it as it was. A back gesture is passed on as it comes, so the sheet follows the finger.
 *
 * Material's sheet takes back to its half-open stop when it's higher than that, and closes only with the next one. A sheet that's
 * hardly taller than half the screen then seems not to react. Here back closes it from anywhere, as a tap outside does in
 * Material too: see [closesInstead].
 *
 * TODO: Pass a cancelled gesture on at once, without [settle], when a stable Material 3 grows the
 *  sheet back itself. Its BottomSheet means to (the catch of CancellationException around its
 *  PredictiveBackHandler's progress), but starts that animation in the coroutine the cancel has
 *  just cancelled, so the sheet stayed shrunk. It still does in 1.5.0 and 1.6.0-alpha03.
 */
@Stable
internal class WindowBack(private val scope: CoroutineScope, private val shrinksSheet: () -> Boolean) : NavigationEventDispatcherOwner {
    override val navigationEventDispatcher = NavigationEventDispatcher()
    private var isButton = false

    /** Where the gesture is, as last passed on. */
    private var gesture: NavigationEvent? = null

    /** How much the gesture has shrunk the sheet, from 0 to 1. After it went through, it goes back to 0 as the sheet moves on. */
    var shrinking by mutableFloatStateOf(0f)
        private set
    private var isShrinking = false

    /** Runs after a gesture is let go, until its cancel is passed on. */
    private var settling: Job? = null

    /** Runs after a gesture went through, until [shrinking] is back at 0. */
    private var returning: Job? = null

    /** Asked when a back goes through: closes the sheet itself and is true, where Material's would not. */
    var closesInstead: () -> Boolean = { false }

    private val windowBack = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            isButton = event.swipeEdge == NavigationEvent.EDGE_NONE
            if (isButton) return
            endSettling()
            returning?.cancel()
            gesture = event
            relay.started(event)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (isButton) return
            gesture = event
            relay.progressed(event)
        }

        override fun onBackCompleted() {
            isButton = false
            endSettling()
            val isGesture = gesture != null
            gesture = null
            if (closesInstead()) {
                // The sheet stays shrunk on its way down, as when Material closes it.
                if (isGesture) relay.givenUp()
            } else {
                relay.completed()
            }
            returning = scope.launch { animate(shrinking, 0f, animationSpec = spring()) { value, _ -> shrinking = value.coerceIn(0f, 1f) } }
        }

        override fun onBackCancelled() {
            if (!isButton) settle()
            isButton = false
        }
    }

    /** Takes the gesture back to its start, so that the sheet grows back, and only then cancels it. */
    private fun settle() {
        val from = gesture ?: return relay.cancelled()
        settling = scope.launch {
            animate(from.progress, 0f, animationSpec = spring(visibilityThreshold = SETTLED)) { progress, _ ->
                relay.progressed(NavigationEvent(from.swipeEdge, progress.coerceIn(0f, 1f), from.touchX, from.touchY))
            }
            // The sheet takes progress in a coroutine of its own, which the cancel ends.
            repeat(2) { withFrameNanos {} }
            endSettling()
        }
    }

    /** Passes on the cancel [settle] still holds back, if any: another back is coming, or it's done. */
    private fun endSettling() {
        val job = settling ?: return
        settling = null
        gesture = null
        relay.cancelled()
        job.cancel()
    }

    private inner class Relay : NavigationEventInput() {
        override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
            windowBack.isBackEnabled = hasEnabledHandlers
        }
        fun started(event: NavigationEvent) {
            isShrinking = shrinksSheet()
            shrink(event)
            dispatchOnBackStarted(event)
        }

        fun progressed(event: NavigationEvent) {
            shrink(event)
            dispatchOnBackProgressed(event)
        }

        private fun shrink(event: NavigationEvent) {
            if (isShrinking) shrinking = ScreenMotion.GestureEasing.transform(event.progress)
        }

        fun completed() = dispatchOnBackCompleted()

        /** Only for the sheet's own handler: [shrinking] goes on. */
        fun givenUp() = dispatchOnBackCancelled()

        fun cancelled() {
            shrinking = 0f
            dispatchOnBackCancelled()
        }
    }

    private val relay = Relay()

    init {
        navigationEventDispatcher.addInput(relay)
    }

    /** Takes back from the window [view] is in (a dialog's, which is a back dispatcher's owner). */
    fun attach(view: View) {
        val window = view.findViewTreeNavigationEventDispatcherOwner() ?: return
        window.navigationEventDispatcher.addHandler(windowBack)
    }

    fun detach() {
        windowBack.remove()
        isButton = false
        endSettling()
    }

    fun dispose() {
        detach()
        navigationEventDispatcher.dispose()
    }

    private companion object {
        /** Material's curve is steep at the start of a gesture, so the last bit of progress still shows. */
        const val SETTLED = 0.0005f
    }
}
