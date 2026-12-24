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
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A long press on something in here that takes presses but only knows taps, such as a link in a text, does [action],
 * and isn't a tap once the finger lifts. What doesn't take the press is left to what's around it.
 */
@Composable
fun Modifier.longPressOver(action: () -> Unit): Modifier {
    val current by rememberUpdatedState(action)
    return pointerInput(Unit) {
        awaitEachGesture {
            if (!awaitFirstDown(requireUnconsumed = false).isConsumed) return@awaitEachGesture
            val isOver = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation()
                true
            }
            if (isOver != null) return@awaitEachGesture
            current()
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
fun Modifier.quietTap(target: (Offset) -> (() -> Unit)?): Modifier {
    val current by rememberUpdatedState(target)
    return pointerInput(Unit) { quietTaps { current(it) } }
}

/** [quietTap]'s gesture. */
internal suspend fun PointerInputScope.quietTaps(target: (Offset) -> (() -> Unit)?) = awaitEachGesture {
    // Not consumed, so what's around it sees the press too.
    val down = awaitFirstDown()
    val action = target(down.position) ?: return@awaitEachGesture
    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } ?: return@awaitEachGesture
    // A flick across something large, such as a whole message.
    if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
    up.consume()
    action()
}
