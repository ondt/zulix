package dev.ondt.zulix.ui.home

import android.view.View
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Android may say that the keyboard is gone shortly before it says that another window has the focus. */
private const val FOCUS_MILLIS = 100L

/**
 * Calls [onClosed] when the user closes the keyboard of a field that [isFocused]. Android doesn't say why a keyboard goes away.
 * It counts only if the window still has the focus: a menu, a sheet or another app takes that along with the keyboard, which
 * comes back after them. Without a keyboard on the screen, as with a hardware one, nothing is ever closed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnKeyboardClosed(isFocused: () -> Boolean, onClosed: () -> Unit) {
    val view = LocalView.current
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val target = WindowInsets.imeAnimationTarget
    val isVisible by rememberUpdatedState(WindowInsets.isImeVisible)
    val focused by rememberUpdatedState(isFocused)
    val closed by rememberUpdatedState(onClosed)
    LaunchedEffect(view, window, density, keyboard, lifecycle, target) {
        var wasOpen = false
        var wasAway = false
        snapshotFlow {
            // A floating keyboard has no height, and one that closes counts as visible until it's gone.
            val isOpen = target.getBottom(density) > 0 || (isVisible && view.showsKeyboard())
            Triple(focused(), window.isWindowFocused, isOpen)
        }.collectLatest { (isFocused, hasWindow, isOpen) ->
            when {
                !isFocused -> {
                    wasOpen = false
                    wasAway = false
                }

                !hasWindow -> wasAway = wasOpen

                isOpen -> {
                    wasOpen = true
                    wasAway = false
                }

                wasAway -> {
                    wasOpen = false
                    wasAway = false
                    keyboard?.show()
                }

                wasOpen -> {
                    delay(FOCUS_MILLIS)
                    if (lifecycle.currentState == Lifecycle.State.RESUMED) {
                        wasOpen = false
                        closed()
                    }
                }
            }
        }
    }
}

private fun View.showsKeyboard() = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true
