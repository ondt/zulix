package dev.ondt.zulix.ui

import android.app.Activity
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.delay
import java.time.Instant

/** Your Zulip setting, or the phone's when that's left automatic. */
@Composable
fun use24HourTime(settings: UserSettings?): Boolean = settings?.use24HourTime ?: DateFormat.is24HourFormat(LocalContext.current)

@Composable
fun absoluteUrl(url: String): String = LocalContentEnvironment.current.absolute(url)

/**
 * Keeps the clock and battery readable when your Zulip theme differs from the phone's, or while a
 * screen on black is open ([DarkSystemBars]).
 */
@Composable
fun SystemBarIcons(isDarkTheme: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    val dark = isDarkTheme || darkScreens > 0
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

/** How many screens on black are open, which want light icons on the system bars. */
private var darkScreens by mutableIntStateOf(0)

/** Light icons on the system bars, on a screen that's black whatever the theme. */
@Composable
fun DarkSystemBars() {
    DisposableEffect(Unit) {
        darkScreens++
        onDispose { darkScreens-- }
    }
}

/** The time for what's written as "2 min", which moves on every half a minute while it shows. */
@Composable
fun rememberNow(): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(Instant.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (value.plusSeconds(1) < Instant.now()) value = Instant.now()
            while (true) {
                delay(30_000)
                value = Instant.now()
            }
        }
    }
}
