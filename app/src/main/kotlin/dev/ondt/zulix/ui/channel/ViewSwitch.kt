package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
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
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.isLargeFont
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The button in a channel's top bar that switches between its topics and its feed, with the open view's name and as wide
 * as that needs. It follows a swipe: one name rolls out as the other rolls in, so there's always one to read. To TalkBack
 * it's the same button in both views, with the open one as its state.
 */
@Composable
internal fun ViewSwitch(switching: ViewSwitching) {
    val scope = rememberCoroutineScope()
    val by = LocalDebugOptions.current.switchMotion
    val motion = SteadyMotion.defaultSpatialSpec<Float>()
    val names = listOf(stringResource(R.string.channel_topics), stringResource(R.string.channel_feed_short))
    val open = switching.pager.targetPage
    val description = stringResource(R.string.recent_view)
    val action = stringResource(if (open == TOPICS) R.string.show_channel_feed else R.string.show_channel_topics)
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val widths = remember(names, style, density, measurer) {
        names.map { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
    }
    val height = ButtonDefaults.MinHeight
    // The title ends where this begins.
    Row(Modifier.padding(start = 8.dp)) {
        // Large text needs all the lines the bar has, and the bar would change its height if the title got the room.
        if (isLargeFont()) {
            Spacer(
                Modifier.layout { measurable, _ ->
                    val width = widths.max() - switching.widthOf(widths)
                    layout(width, 0) { measurable.measure(Constraints.fixed(width, 0)).place(0, 0) }
                },
            )
        }
        FilledTonalButton(
            onClick = {
                scope.launch { switching.toggle(by, motion) }
            },
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.semantics {
                contentDescription = description
                stateDescription = names[open]
                onClick(action, action = null)
            },
            contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
        ) {
            AppIcon(
                R.drawable.ic_symbol_sync_alt,
                // Half a turn makes the same picture again.
                Modifier.graphicsLayer { rotationZ = switching.position * 180f },
                size = ButtonDefaults.iconSizeFor(height),
            )
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            Box(
                Modifier.clearAndSetSemantics {}.layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints())
                    layout(switching.widthOf(widths), placeable.height) { placeable.placeRelative(0, 0) }
                },
            ) {
                Text(names[TOPICS], Modifier.rolled { switching.position }, softWrap = false, maxLines = 1)
                Text(names[FEED], Modifier.rolled { switching.position - 1f }, softWrap = false, maxLines = 1)
            }
        }
    }
}

/** A line up or down for each 1 of [by], and gone there. Halfway, one name is above the other and both can be read. */
private fun Modifier.rolled(by: () -> Float) = graphicsLayer {
    translationY = -by() * size.height
    alpha = 1f - by() * by()
}

private fun ViewSwitching.widthOf(widths: List<Int>) = lerp(widths[TOPICS].toFloat(), widths[FEED].toFloat(), position).roundToInt()

/** The text in a channel's top bar is as large as the bar has room for. Material too lets a bar's text grow less than the rest. */
@Composable
internal fun ForBar(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_FONT)), content)
}

private const val LARGEST_FONT = 1.5f
