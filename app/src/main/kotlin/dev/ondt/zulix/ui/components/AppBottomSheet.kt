package dev.ondt.zulix.ui.components

import android.view.View
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.findViewTreeNavigationEventDispatcherOwner
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * Material's modal bottom sheet, which Android's back closes.
 *
 * A sheet is a window of its own, and while it's open, Android sends back to that window's own
 * back dispatcher. The sheet's back handler, though, stands on whatever the composition provides
 * as [LocalNavigationEventDispatcherOwner], and the screens provide [dev.ondt.zulix.ui.ScreenBack]
 * there, which back never reaches while the sheet is open: back did nothing. So each sheet gets a
 * [WindowBack], which its window's back reaches, and the sheet's handler, and any in its content,
 * stand on that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val back = remember { WindowBack() }
    // Before the sheet, so that it's disposed after the sheet's own handler has left it.
    DisposableEffect(back) { onDispose { back.dispose() } }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides back) {
        ModalBottomSheet(onDismissRequest, sheetState = sheetState, containerColor = ZulixTheme.colors.navigation) {
            // In the sheet's own window.
            val view = LocalView.current
            DisposableEffect(view, back) {
                back.attach(view)
                onDispose { back.detach() }
            }
            content()
        }
    }
}

/**
 * A window over the whole screen for a sheet that shows more than itself, which Material's modal
 * bottom sheet has no place for. It draws nothing of its own, no scrim either, and gives back to
 * its content, as [AppBottomSheet] does.
 */
@Composable
fun SheetWindow(onDismissRequest: () -> Unit, content: @Composable () -> Unit) = Dialog(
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
    val isDark = ZulixTheme.colors.isDark
    val back = remember { WindowBack() }
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        // The sheet has its own animation, and what's behind it must not move or fade with the window.
        window.setWindowAnimations(0)
        with(WindowCompat.getInsetsController(window, view)) {
            isAppearanceLightStatusBars = false // on a scrim
            isAppearanceLightNavigationBars = !isDark
        }
    }
    DisposableEffect(back) { onDispose { back.dispose() } }
    DisposableEffect(view, back) {
        back.attach(view)
        onDispose { back.detach() }
    }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides back, content = content)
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
 */
@Stable
internal class WindowBack : NavigationEventDispatcherOwner {
    override val navigationEventDispatcher = NavigationEventDispatcher()
    private var isButton = false

    private val windowBack = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false) {
        override fun onBackStarted(event: NavigationEvent) {
            isButton = event.swipeEdge == NavigationEvent.EDGE_NONE
            if (!isButton) relay.started(event)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (!isButton) relay.progressed(event)
        }

        override fun onBackCompleted() {
            isButton = false
            relay.completed()
        }

        override fun onBackCancelled() {
            if (!isButton) relay.cancelled()
            isButton = false
        }
    }

    private inner class Relay : NavigationEventInput() {
        override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
            windowBack.isBackEnabled = hasEnabledHandlers
        }
        fun started(event: NavigationEvent) = dispatchOnBackStarted(event)
        fun progressed(event: NavigationEvent) = dispatchOnBackProgressed(event)
        fun completed() = dispatchOnBackCompleted()
        fun cancelled() = dispatchOnBackCancelled()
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
    }

    fun dispose() {
        detach()
        navigationEventDispatcher.dispose()
    }
}
