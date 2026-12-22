package dev.ondt.zulix.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * Material's full-screen dialog, for a form that needs more room than a dialog has. [content]
 * fills the window, also behind the system bars.
 */
@Composable
fun FullScreenDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) = Dialog(
    onDismissRequest,
    DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
) {
    val view = LocalView.current
    val isDark = ZulixTheme.colors.isDark
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        with(WindowCompat.getInsetsController(window, view)) {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
    content()
}
