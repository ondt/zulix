package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/**
 * Lays out the list of a view that doesn't show yet a slice at a time, one in a frame. All its rows at once take several
 * frames' time, which the slide to the view would stand still for. If the view shows before it's done, the rest comes at once.
 */
@Stable
internal class Slices(isWhole: Boolean) {
    private var laidOut by mutableIntStateOf(if (isWhole) COUNT else 1)

    val isWhole: Boolean get() = laidOut == COUNT

    /** How much of the list's height is laid out, from above 0 to 1. */
    val part: Float get() = laidOut / COUNT.toFloat()

    fun next() {
        if (laidOut < COUNT) laidOut++
    }

    fun finish() {
        laidOut = COUNT
    }

    private companion object {
        /** So that each has about one message, or two rows of topics. */
        const val COUNT = 14
    }
}

/**
 * The [Slices] of a list in [page], all of them right away unless it's built ahead. [onSlice] is called before each new
 * one is laid out.
 */
@Composable
internal fun rememberSlices(key: Any, page: ChannelPage?, onSlice: (Slices) -> Unit = {}): Slices {
    val slices = remember(key) { Slices(isWhole = page?.isShown != false) }
    if (page == null) return slices
    val current by rememberUpdatedState(onSlice)
    if (!slices.isWhole) {
        if (page.isShown) {
            SideEffect {
                slices.finish()
                current(slices)
            }
        }
        LaunchedEffect(slices) {
            while (!slices.isWhole) {
                page.untilStill()
                withFrameNanos {
                    slices.next()
                    current(slices)
                }
            }
        }
    } else {
        SideEffect { page.onBuilt() }
    }
    return slices
}

/** For a list that fills its place, at the bottom of it with [fromBottom]. */
internal fun Modifier.sliced(slices: Slices, fromBottom: Boolean = false) = layout { measurable, constraints ->
    val height = (constraints.maxHeight * slices.part).toInt()
    val list = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(list.width, constraints.maxHeight) { list.place(0, if (fromBottom) constraints.maxHeight - height else 0) }
}
