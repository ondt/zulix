package dev.ondt.zulix.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.tappableElementIgnoringVisibility
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat

/** Leaves the bottom to the caller, who has to fill it or the navigation buttons will cover something. */
@Composable
fun PaddingValues.withoutBottom(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(calculateStartPadding(direction), calculateTopPadding(), calculateEndPadding(direction))
}

/**
 * For lists that scroll behind the thin gesture bar. They stop above navigation
 * buttons, where text showing through would be a mess. Whatever is at the bottom
 * has to add [bottomBehind], or the bar will cover it.
 */
@Composable
fun PaddingValues.behindGestureBar(): PaddingValues {
    val hasButtons = WindowInsets.tappableElement.getBottom(LocalDensity.current) > 0
    return if (hasButtons) this else withoutBottom()
}

/** The same for a page that's a column: it scrolls behind the gesture bar and stops above navigation buttons. */
@Composable
fun Modifier.verticalScrollBehindGestureBar(state: ScrollState): Modifier {
    val hasButtons = WindowInsets.tappableElement.getBottom(LocalDensity.current) > 0
    return if (hasButtons) navigationBarsPadding().verticalScroll(state) else verticalScroll(state).navigationBarsPadding()
}

/**
 * How a full screen has its hidden system bars. With navigation buttons, a swipe from the edge shows them for a moment. With
 * gestures, that would make the first swipe back only show the bars, and just the second one go back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun hiddenBarsBehavior(): Int {
    val hasButtons = WindowInsets.tappableElementIgnoringVisibility.getBottom(LocalDensity.current) > 0
    return if (hasButtons) {
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    } else {
        WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
    }
}

/**
 * Tells whether a touch on a full screen is where one of the system's bars is. While they're hidden, a swipe from there is
 * Android's and shows them, so it shouldn't do anything else.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberBarEdges(): (at: Offset, screen: IntSize) -> Boolean {
    val bars = WindowInsets.systemBarsIgnoringVisibility
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(bars, density, direction) {
        { at, screen ->
            at.y < bars.getTop(density) || at.y >= screen.height - bars.getBottom(density) ||
                at.x < bars.getLeft(density, direction) || at.x >= screen.width - bars.getRight(density, direction)
        }
    }
}

/** The part of the bottom padding that [used] leaves out. */
fun PaddingValues.bottomBehind(used: PaddingValues) = calculateBottomPadding() - used.calculateBottomPadding()

/** Around a list whose bottom moves, without composing it again each time. */
internal class MovingPadding(private val top: Dp, private val bottom: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateTopPadding() = top
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateBottomPadding() = bottom()
}
