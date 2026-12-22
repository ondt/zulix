package dev.ondt.zulix.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Takes taps on a part of something bigger, and leaves everything else to that, such as the long
 * press that opens a message's menu. [target] says what a tap at a place does, or null to leave it alone.
 *
 * It adds nothing for TalkBack, to which the whole is one thing: that has to offer the same as an action.
 */
@Composable
fun Modifier.quietTap(target: (Offset) -> (() -> Unit)?): Modifier {
    val current by rememberUpdatedState(target)
    return pointerInput(Unit) {
        awaitEachGesture {
            // Not consumed, so what's around it sees the press too.
            val down = awaitFirstDown()
            val action = current(down.position) ?: return@awaitEachGesture
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } ?: return@awaitEachGesture
            up.consume()
            action()
        }
    }
}
