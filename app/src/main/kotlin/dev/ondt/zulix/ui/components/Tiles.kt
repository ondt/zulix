package dev.ondt.zulix.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.ui.feed.MessageAction
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Up to four [tiles] beside each other, all as wide and as tall. Where their words don't fit, as in large text, they take more
 * rows, but none is ever left over in the last one: four are two by two, and three go below each other.
 *
 * In a row, the icons are in line, and so are the first lines of the labels. [tile] gets how far down its content starts, in
 * pixels: where the content is centered, or if some labels take a line more than others, halfway between where the short and
 * the tall ones would be, so that neither look far off. If it [isEven], the tall ones have as much room below as above.
 */
@Composable
internal fun <T> Tiles(tiles: List<T>, modifier: Modifier, isEven: Boolean = false, tile: @Composable (T, shift: () -> Int) -> Unit) {
    val shifts = remember(tiles.size) { List(tiles.size) { mutableIntStateOf(0) } }
    Layout({ tiles.forEachIndexed { index, it -> tile(it) { shifts[index].intValue } } }, modifier.fillMaxWidth()) {
            measurables,
            constraints,
        ->
        if (measurables.isEmpty()) return@Layout layout(constraints.maxWidth, 0) {}
        val gap = TileGap.roundToPx()
        fun widthIn(columns: Int) = ((constraints.maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(0)
        // The longest word.
        val needed = measurables.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }
        val columns = (measurables.size downTo 1).first { it == 1 || (measurables.size % it == 0 && widthIn(it) >= needed) }
        val width = widthIn(columns)
        val rows = measurables.chunked(columns).mapIndexed { row, inRow ->
            val contents = inRow.map { it.minIntrinsicHeight(width) }
            val height = max(TileMinHeight.roundToPx(), contents.max() + 2 * TilePadding.roundToPx())
            val shift = (height - (if (isEven) contents.max() else (contents.min() + contents.max()) / 2)) / 2
            inRow.indices.forEach { shifts[row * columns + it].intValue = shift }
            inRow.map { it.measure(Constraints.fixed(width, height)) }
        }
        layout(constraints.maxWidth, rows.sumOf { it.first().height } + gap * (rows.size - 1)) {
            var top = 0
            rows.forEach { row ->
                row.forEachIndexed { index, placeable -> placeable.placeRelative(index * (width + gap), top) }
                top += row.first().height + gap
            }
        }
    }
}

internal val TileGap = 8.dp
private val TileMinHeight = 72.dp
private val TilePadding = 14.dp

/** The icons' own empty space above what they draw, which differs a little between them: 0.6 to 4 dp, mostly about this. */
private val IconInset = 1.5.dp

/**
 * A button with an icon and a name below it. The icon is gray, as violet is for what's on.
 * Its content is centered by what's seen, from the top of the icon to the label's baseline, and starts [shift] down.
 */
@Composable
internal fun Tile(look: MessageAction.Look, isDestructive: Boolean, shift: () -> Int, hold: Hold? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val container = when {
        look.isOn -> colors.primaryContainer
        LocalIsOnSheet.current -> colors.surfaceContainerHigh
        else -> colors.surfaceContainer
    }
    Box(
        Modifier.tileShape(look.isOn, interactions).background(container)
            .combinedClickable(
                interactions,
                ripple(),
                role = Role.Button,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.onHold,
                onClick = onClick,
            ),
    ) { TileContent(look, isDestructive, shift) }
}

/** As Material's buttons, which can't be held: round while it's on, with corners that tighten while it's pressed. Its size stays. */
@Composable
internal fun Modifier.tileShape(isOn: Boolean, interactions: InteractionSource): Modifier {
    val isPressed by interactions.collectIsPressedAsState()
    val pressed by animateFloatAsState(if (isPressed) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "pressed")
    val shape = if (isOn) CircleShape else MaterialTheme.shapes.large
    val pressedShape = MaterialTheme.shapes.small
    return graphicsLayer {
        val corner = lerp(shape.topStart.toPx(size, this), pressedShape.topStart.toPx(size, this), pressed)
        this.shape = RoundedCornerShape(corner.coerceAtLeast(0f))
        clip = true
    }
}

@Composable
private fun TileContent(look: MessageAction.Look, isDestructive: Boolean, shift: () -> Int) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).layout { measurable, constraints ->
            val content = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            val belowBaseline = content.height - content[LastBaseline]
            layout(content.width, content.height) {
                content.place(0, shift() + ((belowBaseline - IconInset.toPx()) / 2).roundToInt())
            }
        },
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
        AppIcon(
            look.icon,
            tint = when {
                isDestructive -> colors.error
                look.isOn -> colors.onPrimaryContainer
                else -> colors.onSurfaceVariant
            },
        )
        Text(
            stringResource(look.short),
            color = when {
                isDestructive -> colors.error
                look.isOn -> colors.onPrimaryContainer
                else -> colors.onSurface
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
