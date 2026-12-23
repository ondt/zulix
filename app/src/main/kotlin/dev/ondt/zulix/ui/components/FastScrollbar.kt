package dev.ondt.zulix.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private val THUMB_HEIGHT = 48.dp
private val THUMB_WIDTH = 6.dp
private val TOUCH_WIDTH = 24.dp

/**
 * A handle on the right edge of a grid, to drag through all of it at once. It shows
 * only while the grid scrolls, so it never sits over the last column for long, and
 * its bar fits in the grid's right padding. While dragged, [label] says where you are.
 */
@Composable
fun FastScrollbar(state: LazyGridState, label: (firstVisibleIndex: Int) -> String, modifier: Modifier = Modifier) =
    BoxWithConstraints(modifier.fillMaxSize()) {
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        val track = with(LocalDensity.current) { (maxHeight - THUMB_HEIGHT).toPx() }.coerceAtLeast(1f)
        val scrollable by remember { derivedStateOf { state.canScrollForward || state.canScrollBackward } }
        val progress by remember {
            derivedStateOf {
                val info = state.layoutInfo
                val last = info.totalItemsCount - info.visibleItemsInfo.size
                if (last <= 0) 0f else (state.firstVisibleItemIndex.toFloat() / last).coerceIn(0f, 1f)
            }
        }
        var dragging by remember { mutableStateOf(false) }
        var dragY by remember { mutableFloatStateOf(0f) }
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(state.isScrollInProgress, dragging) {
            if (state.isScrollInProgress || dragging) {
                shown = true
            } else {
                delay(1500.milliseconds)
                shown = false
            }
        }
        val y = if (dragging) dragY else progress * track

        AnimatedVisibility(
            shown && scrollable,
            Modifier.offset { IntOffset(0, y.roundToInt()) }.align(Alignment.TopEnd),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                if (dragging) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shadowElevation = 4.dp,
                    ) {
                        Text(
                            label(state.firstVisibleItemIndex),
                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    Modifier.size(TOUCH_WIDTH, THUMB_HEIGHT).pointerInput(track) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragY = progress * track
                                dragging = true
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, dy ->
                            change.consume()
                            dragY = (dragY + dy).coerceIn(0f, track)
                            val info = state.layoutInfo
                            val last = (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(0)
                            val index = (dragY / track * last).roundToInt()
                            scope.launch { state.scrollToItem(index) }
                        }
                    },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier.padding(end = 3.dp).size(THUMB_WIDTH, THUMB_HEIGHT).clip(CircleShape)
                            .background(
                                if (dragging) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                    )
                }
            }
        }
    }
