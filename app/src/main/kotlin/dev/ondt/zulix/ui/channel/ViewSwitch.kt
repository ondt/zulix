package dev.ondt.zulix.ui.channel

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.isLargeFont
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Switches between a channel's topics and its feed, in the channel's top bar and in one of two looks ([SwitchLook]).
 * A tap anywhere on it opens the other view. It follows a swipe, so that it always shows how far that is. To TalkBack
 * it's one button, the same in both views, with the open one as its state.
 */
@Composable
internal fun ViewSwitch(pager: PagerState, look: SwitchLook) {
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val names = listOf(stringResource(R.string.channel_topics), stringResource(R.string.channel_feed_short))
    val open = pager.targetPage
    val description = stringResource(R.string.recent_view)
    val action = stringResource(if (open == TOPICS) R.string.show_channel_feed else R.string.show_channel_topics)
    val semantics = Modifier.semantics {
        contentDescription = description
        stateDescription = names[open]
        onClick(action, action = null)
    }
    val onSwitch: () -> Unit = {
        scope.launch { pager.animateScrollToPage(if (pager.targetPage == TOPICS) FEED else TOPICS, animationSpec = motion) }
    }
    // The title ends where this begins.
    Box(Modifier.padding(start = 8.dp)) {
        when (look) {
            SwitchLook.NAME -> NameButton(pager, names, onSwitch, semantics)
            SwitchLook.ICONS -> IconPair(pager, names, onSwitch, semantics)
        }
    }
}

/** As wide as the open view's name needs. During a swipe one name rolls out as the other rolls in, so there's always one to read. */
@Composable
private fun NameButton(pager: PagerState, names: List<String>, onSwitch: () -> Unit, modifier: Modifier) {
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val widths = remember(names, style, density, measurer) {
        names.map { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
    }
    val height = ButtonDefaults.MinHeight
    Row {
        // Large text needs all the lines the bar has, and the bar would change its height if the title got the room.
        if (isLargeFont()) {
            Spacer(
                Modifier.layout { measurable, _ ->
                    val width = widths.max() - pager.widthOf(widths)
                    layout(width, 0) { measurable.measure(Constraints.fixed(width, 0)).place(0, 0) }
                },
            )
        }
        FilledTonalButton(
            onClick = onSwitch,
            shapes = ButtonDefaults.shapes(),
            modifier = modifier,
            contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
        ) {
            AppIcon(
                R.drawable.ic_symbol_sync_alt,
                // Half a turn makes the same picture again.
                Modifier.graphicsLayer { rotationZ = pager.position * 180f },
                size = ButtonDefaults.iconSizeFor(height),
            )
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            Box(
                Modifier.clearAndSetSemantics {}.layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints())
                    layout(pager.widthOf(widths), placeable.height) { placeable.placeRelative(0, 0) }
                },
            ) {
                Text(names[TOPICS], Modifier.rolled { pager.position }, softWrap = false, maxLines = 1)
                Text(names[FEED], Modifier.rolled { pager.position - 1f }, softWrap = false, maxLines = 1)
            }
        }
    }
}

/**
 * Material's two connected buttons, drawn here with the library's shapes and measures. Its own ToggleButton goes from
 * one state to the other by itself, so it can't stop halfway with a finger, and two of them this narrow would stand
 * apart, each with room for a touch around it.
 */
@Composable
private fun IconPair(pager: PagerState, names: List<String>, onSwitch: () -> Unit, modifier: Modifier) {
    Row(
        // Each icon takes the touches on it, to look pressed by itself. The rest, such as a key or TalkBack, comes here.
        modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onSwitch),
        Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        PairIcon(
            names[TOPICS],
            R.drawable.ic_symbol_topic,
            R.drawable.ic_symbol_topic_selected,
            ButtonGroupDefaults.connectedLeadingButtonShapes(),
            { 1f - pager.position },
            onSwitch,
        )
        PairIcon(
            names[FEED],
            R.drawable.ic_symbol_format_align_left,
            R.drawable.ic_symbol_format_align_left_selected,
            ButtonGroupDefaults.connectedTrailingButtonShapes(),
            { pager.position },
            onSwitch,
        )
    }
}

/** One view's icon, with its [name] in a tooltip. [openness] is 1 while its view is open, and read as it's drawn. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairIcon(
    name: String,
    @DrawableRes icon: Int,
    @DrawableRes openIcon: Int,
    shapes: ToggleButtonShapes,
    openness: () -> Float,
    onSwitch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    val isPressed by touches.collectIsPressedAsState()
    val size = IconButtonDefaults.smallContainerSize()
    val pressed = animateFloatAsState(if (isPressed) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "pressed")
    Box(Modifier.clearAndSetSemantics {}) {
        TooltipBox(
            TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(name) } },
            state = rememberTooltipState(),
        ) {
            Box(
                Modifier
                    // The pair is one stop for the keyboard.
                    .focusProperties { canFocus = false }
                    .clickable(touches, indication = null, onClick = onSwitch)
                    // Above and below it a touch counts too.
                    .padding(vertical = (LocalMinimumInteractiveComponentSize.current - size.height).coerceAtLeast(0.dp) / 2)
                    .size(size)
                    .graphicsLayer {
                        shape = shapes.shape.towards(shapes.checkedShape, openness()).towards(shapes.pressedShape, pressed.value)
                        clip = true
                    }
                    .drawBehind { drawRect(lerp(colors.surfaceContainerHighest, colors.primaryContainer, openness())) }
                    .indication(touches, ripple()),
                Alignment.Center,
            ) {
                AppIcon(
                    icon,
                    Modifier.graphicsLayer { alpha = 1f - openness() },
                    size = ToggleButtonDefaults.IconSize,
                    tint = colors.onSurfaceVariant,
                )
                AppIcon(
                    openIcon,
                    Modifier.graphicsLayer { alpha = openness() },
                    size = ToggleButtonDefaults.IconSize,
                    tint = colors.onPrimaryContainer,
                )
            }
        }
    }
}

/** The shape [amount] of the way to [other], between 0 and 1. All of the library's button shapes have corners to do that with. */
private fun Shape.towards(other: Shape, amount: Float) =
    (this as? CornerBasedShape)?.lerp(other, amount.coerceIn(0f, 1f)) as? Shape ?: other

/** A line up or down for each 1 of [by], and gone there. Halfway, one name is above the other and both can be read. */
private fun Modifier.rolled(by: () -> Float) = graphicsLayer {
    translationY = -by() * size.height
    alpha = 1f - by() * by()
}

private fun PagerState.widthOf(widths: List<Int>) = lerp(widths[TOPICS].toFloat(), widths[FEED].toFloat(), position).roundToInt()

/** The text in a channel's top bar is as large as the bar has room for. Material too lets a bar's text grow less than the rest. */
@Composable
internal fun ForBar(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_FONT)), content)
}

private const val LARGEST_FONT = 1.5f
