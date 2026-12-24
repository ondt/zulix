package dev.ondt.zulix.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/**
 * The bars a screen has around a feed: a channel's top bar, the tabs or the field of a search. A message box that takes
 * the whole screen goes over them too, although the feed is only between them.
 */
@Stable
class BarsAround {
    private var screen: LayoutCoordinates? = null

    /** Whether the box is over the bars, or on its way there or back. */
    var isCovered by mutableStateOf(false)
        internal set

    /** Whether nothing of the bars shows anymore. */
    internal var isHidden by mutableStateOf(false)

    /** How far below the top of the screen [feed] starts, in pixels. */
    internal fun heightAbove(feed: LayoutCoordinates): Int =
        screen?.takeIf { it.isAttached }?.localPositionOf(feed, Offset.Zero)?.y?.roundToInt() ?: 0

    internal fun onScreenPlaced(screen: LayoutCoordinates) {
        this.screen = screen
    }
}

/** To provide where the feed is. Null where a feed has the screen for itself. */
val LocalBarsAround = staticCompositionLocalOf<BarsAround?> { null }

/** Those of the screen this is in too, as a search may be a tab. */
@Composable
fun rememberBarsAround(): BarsAround = LocalBarsAround.current ?: remember { BarsAround() }

/** For the whole screen, with the [bars] and what's between them. */
fun Modifier.screenAround(bars: BarsAround) = onPlaced(bars::onScreenPlaced)

/** For what holds the feed, beside the bars: above them only while the box is, or they couldn't be pressed. */
fun Modifier.overBars(bars: BarsAround) = zIndex(if (bars.isCovered) 1f else 0f)

/** For the bars. Behind the box they can't be pressed, nor found by TalkBack. */
fun Modifier.goneBehindBox(bars: BarsAround) = layout { measurable, constraints ->
    val bar = measurable.measure(constraints)
    layout(bar.width, bar.height) { if (!bars.isHidden) bar.place(0, 0) }
}
