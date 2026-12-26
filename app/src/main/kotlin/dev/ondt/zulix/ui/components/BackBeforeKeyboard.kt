package dev.ondt.zulix.ui.components

import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import dev.ondt.zulix.ui.LocalPlace

/** Back does [onBack] also while the keyboard is open, which would otherwise close first. A field needs [backBeforeKeyboard] for it. */
@Composable
internal fun BackBeforeKeyboard(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    // The window knows nothing of screens: it would take back from the one that's over this.
    if (LocalPlace.current?.isShown == false) return
    val latest by rememberUpdatedState(onBack)
    val view = LocalView.current
    DisposableEffect(view) {
        val dispatcher = view.findOnBackInvokedDispatcher()
        val callback = OnBackInvokedCallback { latest() }
        // The keyboard's own has the default priority.
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
    }
}

/** For a field, before Android 13: there a back press is a key that goes to the keyboard first. */
internal fun Modifier.backBeforeKeyboard(onBack: () -> Unit, isOn: () -> Boolean = { true }) =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        this
    } else {
        onInterceptKeyBeforeSoftKeyboard { event ->
            if (event.key != Key.Back || !isOn()) return@onInterceptKeyBeforeSoftKeyboard false
            if (event.type == KeyEventType.KeyUp) onBack()
            true
        }
    }
