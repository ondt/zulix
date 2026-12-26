package dev.ondt.zulix.ui.theme

import android.content.res.Resources
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ColorScheme

/**
 * Gives the next start's splash screen the theme [scheme], null while it isn't known. Android draws that before the app
 * runs, and remembers this from Android 12 on. Before, it has the phone's theme.
 *
 * `UiModeManager.setApplicationNightMode` would do it too, but it changes the configuration of the whole app. Then nothing
 * in it could tell the phone's own theme any more, which the pictures in notifications have, and an account whose
 * theme is automatic, while another one's isn't.
 */
@Composable
fun SplashTheme(scheme: ColorScheme?) {
    if (Build.VERSION.SDK_INT < 31 || scheme == null) return
    val splash = LocalActivity.current?.splashScreen ?: return
    LaunchedEffect(splash, scheme) {
        splash.setSplashScreenTheme(
            when (scheme) {
                ColorScheme.AUTOMATIC -> Resources.ID_NULL
                ColorScheme.LIGHT -> R.style.Theme_App_Starting_Light
                ColorScheme.DARK -> R.style.Theme_App_Starting_Dark
            },
        )
    }
}
