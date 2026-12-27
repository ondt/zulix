package dev.ondt.zulix.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * [onHold] with the vibration of a long press, for gestures of our own: [combinedClickable][androidx.compose.foundation.combinedClickable]
 * and Material's rows vibrate by themselves. It stays the same one while [onHold] changes.
 */
@Composable
internal fun rememberVibrating(onHold: () -> Unit): () -> Unit {
    val haptics = LocalHapticFeedback.current
    val hold by rememberUpdatedState(onHold)
    return remember(haptics) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            hold()
        }
    }
}

/**
 * Holding a button that only knows taps does [onHold] and doesn't press it, also while it's disabled. [onLetGo] comes once
 * the finger lifts after that. TalkBack isn't told, which takes an action of its own.
 */
@Composable
internal fun Modifier.onHold(onLetGo: () -> Unit = {}, onHold: () -> Unit): Modifier = onHoldAt(onLetGo) { onHold }

/** Holding does nothing: no vibration, and no press once the finger lifts. For what stands among others that can be held. */
@Composable
internal fun Modifier.ignoresHold(): Modifier = onHoldAt(vibrates = false) { {} }

/**
 * For what a menu belongs to: it stays marked for as long as that [isOpen], as Material has it. It counts as hovered, not
 * pressed, because the finger that opened the menu ends every press of a ripple once it lifts.
 */
@Composable
internal fun rememberMarkedWhile(isOpen: Boolean): MutableInteractionSource {
    val interactions = remember { MutableInteractionSource() }
    if (isOpen) {
        DisposableEffect(interactions) {
            val hover = HoverInteraction.Enter()
            interactions.tryEmit(hover)
            onDispose { interactions.tryEmit(HoverInteraction.Exit(hover)) }
        }
    }
    return interactions
}

/** The same where only some places do something: [holdAt] says what, or null for one that leaves the finger to what's around it. */
@Composable
internal fun Modifier.onHoldAt(onLetGo: () -> Unit = {}, vibrates: Boolean = true, holdAt: (Offset) -> (() -> Unit)?): Modifier {
    val haptics = LocalHapticFeedback.current
    val at by rememberUpdatedState(holdAt)
    val letGo by rememberUpdatedState(onLetGo)
    return pointerInput(haptics, vibrates) {
        awaitEachGesture {
            // In the pass before the button's own, so that its press can be ended.
            val pass = PointerEventPass.Initial
            val down = awaitFirstDown(requireUnconsumed = false, pass)
            try {
                withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(pass) }
            } catch (_: PointerEventTimeoutCancellationException) {
                val hold = at(down.position) ?: return@awaitEachGesture
                if (vibrates) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                hold()
                try {
                    do {
                        val event = awaitPointerEvent(pass)
                        event.changes.fastForEach { it.consume() }
                    } while (event.changes.fastAny { it.pressed })
                } finally {
                    letGo()
                }
            }
        }
    }
}

/**
 * Shows the name of a button that's only an icon while it's held, in Material's plain tooltip. Material's own box around
 * the button would build a tooltip's state and animation for every one in a list, so here all of it only comes with a hold.
 * It takes neither the focus nor the keyboard.
 */
@Stable
internal class HeldName {
    private var isHeld by mutableStateOf(false)

    /** Goes up with each hold. */
    private var holds by mutableIntStateOf(0)
    private var isShown by mutableStateOf(false)

    /** Shows it for a moment without a hold. */
    fun show() {
        holds++
        isShown = true
    }

    /** Goes on the button. */
    @Composable
    fun hold(): Modifier = Modifier.onHold(onLetGo = { isHeld = false }) {
        isHeld = true
        holds++
        isShown = true
    }

    /** Goes into the button beside its icon. [size] is the button's, which the name keeps clear of. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Tooltip(name: String, size: Dp = 48.dp) {
        if (!isShown) return
        val state = rememberTooltipState(isPersistent = true)
        TooltipBox(rememberBelowStatusBar(), { PlainTooltip { Text(name) } }, state, enableUserInput = false) {
            Spacer(Modifier.requiredSize(size))
        }
        LaunchedEffect(holds) {
            coroutineScope {
                launch { state.show() }
                delay(SHOWN_FOR)
                snapshotFlow { isHeld }.first { !it }
                state.dismiss()
            }
            snapshotFlow { state.isVisible }.first { !it }
            isShown = false
        }
    }
}

@Composable
internal fun rememberHeldName() = remember { HeldName() }

/** As long as Material's own shows at least. */
private val SHOWN_FOR = 1500.milliseconds

/** As in Material's tooltips for the web. Compose's let a long one next to the edge touch it. */
private val ToScreenEdge = 8.dp

/** Above the button, or below one in a top bar: Material's would be over the clock there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberBelowStatusBar(): PopupPositionProvider {
    val above = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above)
    val below = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below)
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current)
    val margin = with(LocalDensity.current) { ToScreenEdge.roundToPx() }
    return remember(above, below, statusBar, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ) = (
                above.calculatePosition(anchorBounds, windowSize, layoutDirection, popupContentSize).takeIf { it.y >= statusBar }
                    ?: below.calculatePosition(anchorBounds, windowSize, layoutDirection, popupContentSize)
                ).let { it.copy(x = it.x.coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin))) }
        }
    }
}
