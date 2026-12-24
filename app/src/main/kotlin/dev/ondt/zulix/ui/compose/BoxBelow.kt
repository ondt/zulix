package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/**
 * A message [box] with [content] above it. While the box [isExpanded] over everything, the content keeps
 * the size it had, so that a feed is still where it was when the box is small again.
 */
@Composable
fun BoxBelow(isExpanded: Boolean, box: @Composable () -> Unit, content: @Composable () -> Unit) {
    val expansion by animateFloatAsState(if (isExpanded) 1f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "expansion")
    // Written while measuring, so it isn't state.
    val small = remember { SmallBox() }
    val page = @Composable { Box(Modifier.background(MaterialTheme.colorScheme.surface)) }
    val besideBars = @Composable {
        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), propagateMinConstraints = true) {
            box()
        }
    }
    val statusBar = WindowInsets.statusBars
    Layout(listOf(content, page, besideBars)) { (contents, pages, boxes), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val part = expansion.coerceIn(0f, 1f)
        val most = if (isExpanded) lerp(small.height.toFloat(), height.toFloat(), part).roundToInt() else height - statusBar.getTop(this)
        val boxNow = boxes.fastMap { it.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = most)) }
        val boxSize = boxNow.sumOf { it.height }
        if (!isExpanded) small.height = boxSize
        val pageHeight = maxOf(boxSize, lerp(small.height.toFloat(), height.toFloat(), part).roundToInt()).coerceAtMost(height)
        val pageNow = pages.fastMap { it.measure(Constraints.fixed(width, pageHeight)) }
        val contentNow = contents.fastMap { it.measure(Constraints.fixed(width, (height - small.height).coerceAtLeast(0))) }
        layout(width, height) {
            if (part < 1f) contentNow.fastForEach { it.place(0, 0) }
            pageNow.fastForEach { it.place(0, height - pageHeight) }
            boxNow.fastForEach { it.place(0, height - boxSize) }
        }
    }
}

/** The height of the box when it last wasn't expanded. */
private class SmallBox(var height: Int = 0)
