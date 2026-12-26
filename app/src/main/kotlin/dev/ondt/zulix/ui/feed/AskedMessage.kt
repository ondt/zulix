package dev.ondt.zulix.ui.feed

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.ondt.zulix.ui.BuiltAhead
import dev.ondt.zulix.ui.LocalEntryTransition
import dev.ondt.zulix.ui.components.Pulse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/** The message with this [id] that a feed was opened for, such as by a link to it. */
@Stable
internal class AskedMessage(val id: Long, private val list: LazyListState) {
    val pulse = Pulse()

    private var isPending = true

    /**
     * After the first layout and before it's drawn. The feed opens with the message's top at [opensAt], as its height isn't
     * known yet. If its end is out of view there, it goes up until that shows too, but not under what covers the feed down to
     * [covered]. All are in pixels from the feed's top.
     */
    fun onLaidOut(scope: CoroutineScope, opensAt: Int, covered: Int) {
        if (!isPending) return
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.find { it.key == id } ?: return
        isPending = false
        val top = info.viewportEndOffset - row.offset - row.size
        // The feed may have come back to where it was left.
        if (abs(top - opensAt) > 1) return
        val up = minOf(-row.offset, top - covered)
        // Laid out there when this returns, so nothing shows anywhere else first.
        if (up > 0) scope.launch(start = CoroutineStart.UNDISPATCHED) { list.scrollToItem(row.index, -(row.offset + up)) }
    }

    suspend fun awaitThere(): Boolean = withTimeoutOrNull(1.seconds) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == id } }.first { it }
    } ?: false
}

/**
 * The message with the [id] that the feed opens at. If it [pulses], that's once the feed's screen has come in and the message
 * is there, and not again when one comes back. [isInPlace] is false until the feed shows as it is, and [ahead] is what it
 * waits for before that.
 */
@Composable
internal fun rememberAskedMessage(
    id: Long?,
    pulses: Boolean,
    list: LazyListState,
    /** What the heights of the rows depend on. With another one the feed opens again. */
    width: String,
    isInPlace: Boolean,
    ahead: BuiltAhead?,
): AskedMessage? {
    var hasPulsed by rememberSaveable(id) { mutableStateOf(false) }
    if (id == null) return null
    val asked = remember(id, list, width) { AskedMessage(id, list) }
    val screen = LocalEntryTransition.current
    val isReady by rememberUpdatedState(isInPlace)
    if (pulses) {
        LaunchedEffect(asked) {
            if (hasPulsed) return@LaunchedEffect
            snapshotFlow {
                isReady && ahead?.isShown != false &&
                    (screen == null || (screen.currentState == EnterExitState.Visible && screen.targetState == EnterExitState.Visible))
            }.first { it }
            val isThere = asked.awaitThere()
            hasPulsed = true
            if (isThere) asked.pulse.run()
        }
    }
    return asked
}
