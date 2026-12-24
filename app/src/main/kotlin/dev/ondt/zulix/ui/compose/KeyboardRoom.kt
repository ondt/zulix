package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** What shows in the keyboard's place. */
enum class Panel { TOOLS, EMOJI }

/**
 * The room under the message box, for the keyboard or a [Panel] of the same height, so that the box stays
 * where it is as one takes the other's place.
 */
@Stable
class KeyboardRoom(
    private val density: Density,
    private val ime: WindowInsets,
    private val imeTarget: WindowInsets,
    private val navigationBars: WindowInsets,
    /** What of the bottom of the screen the box is above already: the tabs of the home screen, or the keyboard in a search. */
    private val above: WindowInsets,
    private val height: () -> Int?,
    private val onHeight: (Int) -> Unit,
) {
    /** How much the panel holds open by itself, in pixels. */
    private val held = Animatable(0f)

    /** The panel in the room, also while it's still going away. */
    var shown by mutableStateOf<Panel?>(null)
        private set

    private val below get() = above.getBottom(density)

    val hasKeyboard by derivedStateOf { imeTarget.getBottom(density) > 0 }

    /** The panel's height, with the navigation bar under it. */
    private val panelHeight get() = imeTarget.getBottom(density).takeIf { it > navigationBars.getBottom(density) + SMALLEST_KEYBOARD }
        ?: with(density) { (height()?.dp ?: FirstHeight).roundToPx() }

    /** The room's height now. With [extra], the panel has that much above the keyboard. */
    fun height(extra: Int): Int {
        val keyboard = ime.getBottom(density)
        val fromBottom = maxOf(
            navigationBars.getBottom(density),
            held.value.roundToInt(),
            if (extra > 0 && keyboard > 0) keyboard + extra else keyboard,
        )
        return (fromBottom - below).coerceAtLeast(0)
    }

    /** How much of [height] is above the keyboard, for the panel to show in. */
    fun aboveKeyboard(height: Int, isFinding: Boolean) =
        if (isFinding) height - (ime.getBottom(density) - below).coerceAtLeast(0) else height

    fun navigationBar() = (navigationBars.getBottom(density) - below).coerceAtLeast(0)

    /** Makes room for [panel], or takes it away. Then the keyboard is opening in its place if [toKeyboard]. */
    suspend fun show(panel: Panel?, toKeyboard: Boolean) {
        if (panel != null) {
            shown = panel
            val height = panelHeight.toFloat()
            if (ime.getBottom(density) > navigationBars.getBottom(density)) held.snapTo(height) else held.animateTo(height)
            return
        }
        if (toKeyboard) {
            withTimeoutOrNull(KEYBOARD_COMES_WITHIN) {
                snapshotFlow { imeTarget.getBottom(density).let { it > 0 && ime.getBottom(density) >= it } }.first { it }
            }
        }
        // To the keyboard's own height, or the bottom without one.
        val keyboard = ime.getBottom(density).toFloat()
        if (held.value > keyboard) held.animateTo(maxOf(keyboard, navigationBars.getBottom(density).toFloat()))
        held.snapTo(0f)
        shown = null
    }

    /** Remembers the keyboard's height, and calls [onOpened] when it opens. */
    suspend fun follow(onOpened: () -> Unit) {
        var last = imeTarget.getBottom(density)
        snapshotFlow { imeTarget.getBottom(density) }.collectLatest { now ->
            val opened = last == 0 && now > 0
            last = now
            if (opened) onOpened()
            if (now <= navigationBars.getBottom(density) + SMALLEST_KEYBOARD) return@collectLatest
            // It has settled.
            delay(SETTLES_WITHIN)
            onHeight(with(density) { now.toDp().value.roundToInt() })
        }
    }

    private val SMALLEST_KEYBOARD get() = with(density) { 100.dp.roundToPx() }

    private companion object {
        /** Until a keyboard has been seen. */
        val FirstHeight = 264.dp
        val KEYBOARD_COMES_WITHIN = 700.milliseconds
        val SETTLES_WITHIN = 500.milliseconds
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberKeyboardRoom(state: MessageBoxState, settings: ComposeSettings): KeyboardRoom {
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    val ime = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val bars = WindowInsets.navigationBars
    val above = LocalAboveBox.current
    val room = remember(density, orientation, ime, target, bars, above) {
        KeyboardRoom(
            density,
            ime,
            target,
            bars,
            above,
            { settings.keyboardHeight(orientation) },
            { settings.setKeyboardHeight(orientation, it) },
        )
    }
    LaunchedEffect(room, state.panel) { room.show(state.panel, state.isOpeningKeyboard) }
    LaunchedEffect(room, state) {
        // A tap in the text opens it over the panel.
        room.follow { if (!state.isFindingEmoji) state.close(toKeyboard = true) }
    }
    return room
}
