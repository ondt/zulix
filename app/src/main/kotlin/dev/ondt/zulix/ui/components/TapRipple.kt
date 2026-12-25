package dev.ondt.zulix.ui.components

import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/** Shows that something is pressed. */
fun interface TapPress {
    /** Shows it from [at], in what's pressed, until the returned function is called. */
    fun show(at: Offset): () -> Unit
}

/** For what shows presses as Material's own buttons do, such as with [tapRipple]. */
fun MutableInteractionSource.asPress() = TapPress { at ->
    val press = PressInteraction.Press(at)
    tryEmit(press)
    val end = { tryEmit(PressInteraction.Release(press)) }
    { end() }
}

/** Around a word, a little less than what's usually free around it. */
private val WordRoom = PaddingValues(horizontal = 6.dp, vertical = 3.dp)

/**
 * The ripple of something small, such as a word or an icon, whose touch area is larger: a pill with a little [room] around it,
 * drawn over what's beside it. It changes neither the size nor the place of what it's on. It goes after a clickable with the same
 * [interactions] and no indication of its own.
 */
@Composable
fun Modifier.tapRipple(
    interactions: InteractionSource,
    room: PaddingValues = WordRoom,
    // Rounder than half a line, so a pill, while text of several lines keeps its corners.
    shape: Shape = MaterialTheme.shapes.large,
): Modifier = layout { measurable, constraints ->
    val start = room.calculateStartPadding(layoutDirection).roundToPx()
    val top = room.calculateTopPadding().roundToPx()
    val width = start + room.calculateEndPadding(layoutDirection).roundToPx()
    val height = top + room.calculateBottomPadding().roundToPx()
    val content = measurable.measure(constraints.offset(width, height))
    layout(content.width - width, content.height - height) { content.placeRelative(-start, -top) }
}
    .clip(shape)
    .indication(interactions, ripple())
    .padding(room)
