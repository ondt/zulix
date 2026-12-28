package dev.ondt.zulix.ui.settings

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import dev.ondt.zulix.ui.LocalEntryTransition
import dev.ondt.zulix.ui.components.Pulse
import dev.ondt.zulix.ui.components.PulseTint
import kotlinx.coroutines.flow.first

/** A setting in This app that another page leads to. Its row there is in an [AskedSettingRow], and [dev.ondt.zulix.ui.Screen.AppSettings] opens at it. */
enum class AppSetting {
    CHANNEL_TAP,
}

/** The [setting] a page opened at, an [AppSetting] or a field of the profile. The page scrolls to its row once, which pulses then. */
@Stable
internal class AskedSetting(val setting: Any, private val scroll: ScrollState, isNew: Boolean) {
    /** The part of the screen that the page scrolls in. */
    var page: LayoutCoordinates? = null

    val pulse = Pulse()
    private var isAhead by mutableStateOf(isNew)

    fun onPlaced(row: LayoutCoordinates) {
        val page = page?.takeIf { isAhead && it.isAttached } ?: return
        isAhead = false
        // With room above, which shows what it belongs to.
        scroll.dispatchRawDelta(page.localPositionOf(row, Offset.Zero).y - page.size.height / 3)
    }

    suspend fun awaitInPlace() = snapshotFlow { isAhead }.first { !it }
}

internal val LocalAskedSetting = compositionLocalOf<AskedSetting?> { null }

/** Null if the page just opens at its top. */
@Composable
internal fun rememberAskedSetting(setting: Any?, scroll: ScrollState): AskedSetting? {
    if (setting == null) return null
    // Not again when the page comes back, which is where it was left.
    var wasShown by rememberSaveable { mutableStateOf(false) }
    val asked = remember(setting, scroll) { AskedSetting(setting, scroll, isNew = !wasShown) }
    val screen = LocalEntryTransition.current
    LaunchedEffect(asked) {
        if (wasShown) return@LaunchedEffect
        asked.awaitInPlace()
        // One wouldn't see it while the screen comes in.
        snapshotFlow { screen == null || (screen.currentState == EnterExitState.Visible && screen.targetState == EnterExitState.Visible) }
            .first { it }
        wasShown = true
        asked.pulse.run()
    }
    return asked
}

/** Around the [row] of [setting], which has this [shape]. */
@Composable
internal fun AskedSettingRow(setting: Any?, shape: Shape, row: @Composable () -> Unit) {
    val asked = LocalAskedSetting.current?.takeIf { it.setting == setting } ?: return row()
    Box(Modifier.onPlaced(asked::onPlaced)) {
        row()
        PulseTint(asked.pulse.strength, shape)
    }
}
