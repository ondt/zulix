package dev.ondt.zulix.ui.components

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * A finger that scrolls what a field finds ends the typing: the field loses the focus, and the keyboard closes.
 *
 * What scrolls gets taller by the keyboard's height then, under the finger. Near its end, or if all of it fits now, it couldn't stay
 * where it is, so it has as much [room] below its last row, until that's scrolled out of view.
 */
@Stable
internal class TypingEnd(
    private val scope: CoroutineScope,
    private val density: Density,
    private val focus: FocusManager,
    private val controller: SoftwareKeyboardController?,
    /** How much of the window the keyboard takes, above the navigation bar. */
    private val keyboard: () -> Int,
    /** The height that it's going to have. */
    private val goal: () -> Int,
    /** The field has lost the focus. */
    private val onEnd: () -> Unit,
) : NestedScrollConnection {
    var room by mutableStateOf(0.dp)
        private set
    val hasRoom: Boolean get() = room > 0.dp

    /** What scrolls now, and how much of it is free below its last row, in pixels. */
    private var list: ScrollableState? = null
    private var free: () -> Int = { 0 }
    private var shrinking: Job? = null
    private var closing: Job? = null

    fun attach(list: ScrollableState, free: () -> Int) {
        this.list = list
        this.free = free
    }

    fun detach(list: ScrollableState) {
        if (this.list !== list) return
        this.list = null
        shrinking?.cancel()
        room = 0.dp
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) end()
        return Offset.Zero
    }

    fun end() {
        if (closing?.isActive == true) return
        val height = keyboard()
        if (height == 0) return leave()
        controller?.hide()
        val holds = list?.let { it.canScrollForward || it.canScrollBackward } == true
        if (holds) room = with(density) { height.toDp() }
        shrinking?.cancel()
        closing = scope.launch {
            withTimeoutOrNull(HIDES_WITHIN) { snapshotFlow { goal() }.first { it == 0 } }
            snapshotFlow { keyboard() == 0 || goal() > 0 }.first { it }
            // Not before it's gone: without a field, it would change its keys on its way. A tap in the field may have brought it back.
            if (goal() == 0) leave()
            if (holds) shrinking = scope.launch { shrink() }
        }
    }

    private fun leave() {
        focus.clearFocus()
        onEnd()
    }

    private suspend fun shrink() = snapshotFlow { free() }.takeWhile { hasRoom }.collect {
        room = minOf(room, with(density) { it.coerceAtLeast(0).toDp() })
    }

    private companion object {
        val HIDES_WITHIN = 1.seconds
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberTypingEnd(onEnd: () -> Unit): TypingEnd {
    val latestOnEnd by rememberUpdatedState(onEnd)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val controller = LocalSoftwareKeyboardController.current
    val ime = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return remember(scope, density, focus, controller, ime, target, bars) {
        TypingEnd(
            scope,
            density,
            focus,
            controller,
            keyboard = { (ime.getBottom(density) - bars.getBottom(density)).coerceAtLeast(0) },
            goal = { target.getBottom(density) },
            onEnd = { latestOnEnd() },
        )
    }
}

@Composable
internal fun EndsTyping(end: TypingEnd, list: LazyListState) = EndsTyping(end, list) {
    val info = list.layoutInfo
    val last = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 }
    if (last == null) 0 else info.viewportEndOffset - last.offset - last.size
}

/** For the picker's grid, which has [below] under its last row anyway. */
@Composable
internal fun EndsTyping(end: TypingEnd, grid: LazyGridState, below: Dp = 8.dp) {
    val density = LocalDensity.current
    EndsTyping(end, grid) {
        val info = grid.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 }
        if (last == null) 0 else info.viewportEndOffset - last.offset.y - last.size.height - with(density) { below.roundToPx() }
    }
}

@Composable
private fun EndsTyping(end: TypingEnd, list: ScrollableState, free: () -> Int) = DisposableEffect(end, list) {
    end.attach(list, free)
    onDispose { end.detach(list) }
}
