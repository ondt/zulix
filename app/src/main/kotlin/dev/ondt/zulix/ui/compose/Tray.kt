package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.LocalBuiltInParts
import dev.ondt.zulix.ui.WithWidth
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.FloatingElevation
import dev.ondt.zulix.ui.components.animatedTile
import dev.ondt.zulix.ui.components.holdScroll
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.tileShape
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

/** What the message box can do besides taking text, in the keyboard's place. A tile that's held can be dragged to another place. */
@Composable
internal fun Tray(
    tools: Map<ToolTab, List<Tool>>,
    tab: ToolTab,
    onTab: (ToolTab) -> Unit,
    onOrder: (ToolTab, List<Tool>) -> Unit,
    onUse: (Tool) -> Unit,
    toolState: @Composable (Tool) -> ToolState,
    modifier: Modifier = Modifier,
    /** At the end of the tabs' row. */
    backspace: @Composable () -> Unit,
) = Column(modifier.fillMaxSize()) {
    Row(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        ChoiceGroup(
            ToolTab.entries.map { it to stringResource(it.title) },
            tab,
            onTab,
            Modifier.weight(1f),
            icon = { it.icon },
            canBeIcons = true,
        )
        backspace()
    }
    key(tab) { Tiles(tools.getValue(tab), { onOrder(tab, it) }, onReset = { onOrder(tab, Tool.ordered(tab, null)) }, onUse, toolState) }
}

@Composable
private fun Tiles(
    saved: List<Tool>,
    onOrder: (List<Tool>) -> Unit,
    onReset: () -> Unit,
    onUse: (Tool) -> Unit,
    toolState: @Composable (Tool) -> ToolState,
) = WithWidth(Modifier.fillMaxSize().padding(top = 4.dp)) { width ->
    var tools by remember(saved) { mutableStateOf(saved) }
    val grid = rememberLazyGridState()
    val haptics = LocalHapticFeedback.current
    val order = rememberReorderableLazyGridState(grid) { from, to ->
        tools = tools.moved(from.index, to.index)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    // Moved with TalkBack, which says where it is now.
    var moved by remember { mutableStateOf<Tool?>(null) }
    val isLarge = isLargeFont()
    LazyVerticalGrid(
        GridCells.Fixed((width / if (isLarge) LargeTileWidth else TileWidth).toInt().coerceAtLeast(1)),
        Modifier.fillMaxSize().scrollBar(grid.scrollIndicatorState, MaterialTheme.colorScheme.outline)
            .sliced(rememberSlices(grid, LocalBuiltInParts.current)),
        grid,
        PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(TileGap),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        items(tools, key = { it }) { tool ->
            ReorderableItem(order, tool, animateItemModifier = animatedTile()) { isDragging ->
                val interactions = remember { MutableInteractionSource() }
                val index = tools.indexOf(tool)
                fun move(to: Int): Boolean {
                    moved = tool
                    onOrder(tools.moved(index, to))
                    return true
                }
                val moves = listOfNotNull(
                    CustomAccessibilityAction(stringResource(R.string.tool_move_back)) { move(index - 1) }.takeIf { index > 0 },
                    CustomAccessibilityAction(stringResource(R.string.tool_move_forward)) { move(index + 1) }.takeIf {
                        index < tools.lastIndex
                    },
                    CustomAccessibilityAction(stringResource(R.string.tool_reset_order)) {
                        onReset()
                        true
                    },
                )
                val place = stringResource(R.string.tool_place, index + 1, tools.size)
                Tile(
                    tool,
                    toolState(tool),
                    isDragging,
                    interactions,
                    { onUse(tool) },
                    Modifier.holdScroll().longPressDraggableHandle(
                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragStopped = { onOrder(tools) },
                        interactionSource = interactions,
                    ).semantics {
                        customActions = moves
                        if (moved == tool) {
                            stateDescription = place
                            liveRegion = LiveRegionMode.Polite
                        }
                    }.heightIn(min = if (isLarge) LargeTileHeight else TileHeight),
                )
            }
        }
    }
}

@Composable
private fun Tile(
    tool: Tool,
    state: ToolState,
    isDragging: Boolean,
    interactions: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val scale by animateFloatAsState(if (isDragging) 1.08f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "lift")
    val shape = MaterialTheme.shapes.large
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.scale(scale).shadow(if (isDragging) FloatingElevation else 0.dp, shape).tileShape(isOn = false, interactions)
            .background(if (isDragging) colors.surfaceContainerHighest else colors.surfaceContainer)
            .clickable(interactions, ripple(), state.isEnabled, role = Role.Button, onClick = onClick)
            .then(modifier).fillMaxWidth().padding(horizontal = 2.dp, vertical = 3.dp)
            // Material's, for what can't be used now.
            .alpha(if (state.isEnabled) 1f else 0.38f),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        AppIcon(tool.icon, tint = colors.onSurfaceVariant)
        val label = state.label ?: stringResource(tool.label)
        val spoken = state.label ?: stringResource(tool.fullLabel)
        val style = MaterialTheme.typography.labelMedium
        Text(
            label,
            Modifier.semantics { contentDescription = spoken },
            // A long word gets smaller rather than being broken.
            autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.75f, maxFontSize = style.fontSize),
            textAlign = TextAlign.Center,
            style = style,
            maxLines = if (' ' in label) 3 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

private val TileGap = 4.dp

/** At least: four beside each other on a phone, and three with large text. */
private val TileWidth = 84.dp
private val LargeTileWidth = 112.dp

/** At least, with room for a second line. */
private val TileHeight = 66.dp
private val LargeTileHeight = 84.dp
