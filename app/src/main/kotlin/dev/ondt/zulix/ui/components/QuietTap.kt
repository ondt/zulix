package dev.ondt.zulix.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A long press on something in here that takes presses but only knows taps, such as a link in a text, does [action],
 * and isn't a tap once the finger lifts. What doesn't take the press is left to what's around it.
 */
@Composable
fun Modifier.longPressOver(action: () -> Unit): Modifier {
    val hold = rememberVibrating(action)
    return pointerInput(Unit) {
        awaitEachGesture {
            if (!awaitFirstDown(requireUnconsumed = false).isConsumed) return@awaitEachGesture
            val isOver = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation()
                true
            }
            if (isOver != null) return@awaitEachGesture
            hold()
            // Before the pressed one sees them, which then gives up its tap.
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * Takes taps on a part of something bigger, and leaves everything else to that, such as the long
 * press that opens a message's menu. [target] says what a tap at a place does, or null to leave it alone.
 *
 * It adds nothing for TalkBack, to which the whole is one thing: that has to offer the same as an action.
 */
@Composable
fun Modifier.quietTap(press: TapPress? = null, target: (Offset) -> (() -> Unit)?): Modifier {
    val current by rememberUpdatedState(target)
    return pointerInput(press) { quietTaps { at -> current(at)?.let { TapTarget({ press?.show(at) }, action = it) } } }
}

/** What a tap does, and how it shows that it's pressed. */
internal class TapTarget(val press: () -> (() -> Unit)?, val onHold: (() -> Unit)? = null, val action: () -> Unit)

/**
 * [quietTap]'s gesture. With [onLongPress], or the target's own [TapTarget.onHold], it takes the whole press of what it has a
 * target for, so what's around it doesn't look pressed too.
 */
internal suspend fun PointerInputScope.quietTaps(onLongPress: (() -> Unit)? = null, target: (Offset) -> TapTarget?) = awaitEachGesture {
    val down = awaitFirstDown()
    val tap = target(down.position) ?: return@awaitEachGesture
    val onHold = tap.onHold ?: onLongPress
    if (onHold != null) down.consume()
    var endPress: (() -> Unit)? = null
    try {
        var up: PointerInputChange? = null
        var isOver = withTimeoutOrNull(PRESS_DELAY) { up = waitForUpOrCancellation() } != null
        if (!isOver) {
            endPress = tap.press()
            isOver = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis - PRESS_DELAY) { up = waitForUpOrCancellation() } != null
        }
        if (!isOver) onHold?.invoke()
        val end = up ?: return@awaitEachGesture
        // A flick across something large, such as a whole message.
        if ((end.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
        end.consume()
        if (endPress == null) endPress = tap.press()
        tap.action()
    } finally {
        endPress?.invoke()
    }
}

/** Scrolling that starts on something shouldn't make it look pressed. Compose's clickable waits as long (TapIndicationDelay). */
private const val PRESS_DELAY = 40L
