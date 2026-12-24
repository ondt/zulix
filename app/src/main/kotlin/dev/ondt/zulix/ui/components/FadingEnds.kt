package dev.ondt.zulix.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How wide the fade at a cut-off end is at most. */
internal val FadeWidth = 28.dp

/** Lower, as only part of a row is under it. */
private val FadeHeight = 16.dp

/** Fades out what [state] can scroll to, less so where only a little of it is cut off. */
internal fun Modifier.fadingEnds(state: ScrollState) =
    fadingEnds(Orientation.Horizontal, FadeWidth, { state.value }, { state.maxValue - state.value })

internal fun Modifier.fadingEnds(state: LazyListState) = fadingEnds(
    Orientation.Horizontal,
    FadeWidth,
    { if (state.canScrollBackward) Int.MAX_VALUE else 0 },
    { if (state.canScrollForward) Int.MAX_VALUE else 0 },
)

/** The same at the top of a grid that scrolls down, and at its bottom if that [fadesBelow]. */
internal fun Modifier.fadingTop(state: LazyGridState, fadesBelow: () -> Boolean) = fadingEnds(
    Orientation.Vertical,
    FadeHeight,
    { if (state.firstVisibleItemIndex > 0) Int.MAX_VALUE else state.firstVisibleItemScrollOffset },
    { if (fadesBelow() && state.canScrollForward) Int.MAX_VALUE else 0 },
)

private fun Modifier.fadingEnds(orientation: Orientation, most: Dp, before: () -> Int, after: () -> Int) =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val isVertical = orientation == Orientation.Vertical
        val length = if (isVertical) size.height else size.width

        fun fade(from: Float, to: Float, colors: List<Color>) {
            if (to <= from) return
            val brush = if (isVertical) Brush.verticalGradient(colors, from, to) else Brush.horizontalGradient(colors, from, to)
            drawRect(
                brush,
                if (isVertical) Offset(0f, from) else Offset(from, 0f),
                if (isVertical) Size(size.width, to - from) else Size(to - from, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        fade(0f, minOf(most.toPx(), before().toFloat()), listOf(Color.Transparent, Color.Black))
        fade(length - minOf(most.toPx(), after().toFloat()), length, listOf(Color.Black, Color.Transparent))
    }
