package dev.ondt.zulix.ui.channel

import android.view.accessibility.AccessibilityManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlin.math.roundToInt

/**
 * The switch between a channel's topics and its feed, floating over the bottom of both, in one of two looks
 * ([SwitchLook]). It has the measures of Material's floating toolbar and reacts to scrolling with its modifier, but
 * isn't a HorizontalFloatingToolbar itself. That one's row can't have a fill that moves between its items, and
 * it offers TalkBack to collapse it, which would do nothing here. While TalkBack is on, the switch stays whole.
 */
@Composable
internal fun BoxScope.ViewSwitch(
    look: SwitchLook,
    /** 0 at the topics, 1 at the feed. Read as it's drawn. */
    position: () -> Float,
    /** The view that's open, or on its way: 0 or 1. */
    selected: Int,
    isWhole: Boolean,
    onSelect: (Int) -> Unit,
) {
    val colors = ZulixTheme.colors
    val isExplored by rememberTouchExploration()
    val whole by animateFloatAsState(
        if (isWhole || isExplored) 1f else 0f,
        MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "view switch",
    )
    val density = LocalDensity.current
    // Navigation buttons have nothing behind them, so it slides out above them.
    val hasButtons = WindowInsets.tappableElement.getBottom(density) > 0
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(ScaffoldDefaults.contentWindowInsets)
            .then(if (hasButtons) Modifier.clipToBounds() else Modifier),
    ) {
        Surface(
            Modifier
                .align(remember(look, density) { place(look, density) })
                .padding(vertical = FloatingToolbarDefaults.ScreenOffset)
                .graphicsLayer {
                    // Past the gesture bar too, and its shadow with it.
                    if (look == SwitchLook.NAMES) translationY = (1f - whole) * (size.height + SlideRoom.toPx())
                }
                // Before the rows, which it's drawn over: TalkBack would only come to it after all of them.
                .semantics {
                    isTraversalGroup = true
                    traversalIndex = -1f
                },
            shape = FloatingToolbarDefaults.ContainerShape,
            color = colors.floating,
            contentColor = colors.text,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, if (colors.isDark) colors.floatingBorder else colors.divider),
        ) {
            // As large as the bar has room for. Material lets a bar's text grow less than the rest.
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_FONT)),
            ) {
                SwitchParts(look, position, { if (look == SwitchLook.ICONS) whole.coerceIn(0f, 1f) else 1f }) {
                    SwitchPart(
                        look,
                        stringResource(R.string.channel_topics),
                        R.drawable.ic_symbol_topic,
                        R.drawable.ic_symbol_topic_selected,
                        selected == 0,
                        { 1f - position() },
                        { whole },
                    ) { onSelect(0) }
                    SwitchPart(
                        look,
                        stringResource(R.string.channel_feed_short),
                        R.drawable.ic_all_messages,
                        R.drawable.ic_all_messages_selected,
                        selected == 1,
                        position,
                        { whole },
                    ) { onSelect(1) }
                }
            }
        }
    }
}

/** Full at the left edge, icons in the middle or as far to the right as the button beside it lets it. */
private fun place(look: SwitchLook, density: Density) = Alignment { size, space, direction ->
    val edge = with(density) { FloatingToolbarDefaults.ScreenOffset.roundToPx() }
    val beside = with(density) { BesideButton.roundToPx() }
    val start = when (look) {
        SwitchLook.NAMES -> edge
        SwitchLook.ICONS -> minOf((space.width - size.width) / 2, space.width - beside - size.width).coerceAtLeast(edge)
    }
    IntOffset(if (direction == LayoutDirection.Ltr) start else space.width - size.width - start, space.height - size.height)
}

/**
 * Lays out the two parts and draws the fill behind the open one, which moves with [position]. With names, each part
 * is as wide as it needs. With icons, the open one is wide enough for either name, so the switch is as wide in both
 * views, and both are narrow at a [whole] of 0.
 */
@Composable
private fun SwitchParts(look: SwitchLook, position: () -> Float, whole: () -> Float, parts: @Composable () -> Unit) {
    val fill = ZulixTheme.colors.fab
    // Where the fill starts and how wide it is, from the last layout.
    val bounds = remember { FloatArray(4) }
    Layout(
        parts,
        Modifier.selectableGroup().drawBehind {
            val at = position()
            val inset = (if (look == SwitchLook.NAMES) NamesPadding else IconsPadding).toPx()
            val height = size.height - inset * 2
            val width = lerp(bounds[1], bounds[3], at)
            val start = lerp(bounds[0], bounds[2], at)
            val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - width
            drawRoundRect(fill, Offset(left, inset), Size(width, height), CornerRadius(height / 2))
        },
    ) { (topics, feed), _ ->
        val at = position()
        val amount = whole()
        val padding = (if (look == SwitchLook.NAMES) NamesPadding else IconsPadding).roundToPx()
        val gap = if (look == SwitchLook.NAMES) NamesGap.roundToPx() else 0
        val height = lerp(ShrunkHeight.toPx(), look.height.toPx(), if (look == SwitchLook.NAMES) 1f else amount).roundToInt()
        val natural = listOf(topics, feed).map { it.maxIntrinsicWidth(height) }
        val (first, second) = if (look == SwitchLook.NAMES) {
            natural
        } else {
            val narrow = IconWidth.roundToPx()
            val open = lerp(narrow, natural.max(), amount)
            // Together always as wide.
            val second = lerp(narrow, open, at)
            listOf(narrow + open - second, second)
        }
        // All of the height reacts to a tap, also above and below the fill.
        val placed = listOf(topics.measure(Constraints.fixed(first, height)), feed.measure(Constraints.fixed(second, height)))
        val feedAt = padding + first + gap
        bounds[0] = padding.toFloat()
        bounds[1] = if (look == SwitchLook.NAMES) first.toFloat() else (first + second - IconWidth.roundToPx()).toFloat()
        bounds[2] = if (look == SwitchLook.NAMES) feedAt.toFloat() else (padding + IconWidth.roundToPx()).toFloat()
        bounds[3] = if (look == SwitchLook.NAMES) second.toFloat() else bounds[1]
        layout(padding * 2 + first + gap + second, height) {
            placed[0].placeRelative(padding, 0)
            placed[1].placeRelative(feedAt, 0)
        }
    }
}

/** One view's icon and name. [openness] is 1 while its view is open. */
@Composable
private fun SwitchPart(
    look: SwitchLook,
    name: String,
    @DrawableRes icon: Int,
    @DrawableRes openIcon: Int,
    isSelected: Boolean,
    openness: () -> Float,
    whole: () -> Float,
    onSelect: () -> Unit,
) {
    val colors = ZulixTheme.colors
    val closed = lerp(colors.floating, colors.text, CLOSED_TEXT)
    val open = colors.onFab

    /** How much of the name shows. */
    fun named() = if (look == SwitchLook.NAMES) 1f else openness() * whole().coerceIn(0f, 1f)
    val style = MaterialTheme.typography.labelLarge
    Layout(
        {
            Box {
                AppIcon(icon, Modifier.graphicsLayer { alpha = 1f - openness() }, tint = closed)
                AppIcon(openIcon, Modifier.graphicsLayer { alpha = openness() }, tint = open)
            }
            BasicText(
                name,
                // Gone by halfway, when the other one's name begins to show.
                Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = (named() * 2 - 1).coerceIn(0f, 1f) },
                style = style,
                softWrap = false,
                maxLines = 1,
                color = ColorProducer { lerp(closed, open, openness()) },
            )
        },
        Modifier
            .clip(FloatingToolbarDefaults.ContainerShape)
            .selectable(isSelected, role = Role.Tab, onClick = onSelect)
            // Also while only the icon shows.
            .semantics { contentDescription = name },
    ) { (iconPart, textPart), constraints ->
        val image = iconPart.measure(Constraints())
        val text = textPart.measure(Constraints())
        val gap = PartGap.roundToPx()
        val full = image.width + gap + text.width
        val width = if (constraints.hasFixedWidth) constraints.maxWidth else full + PartPadding.roundToPx() * 2
        val height = if (constraints.hasFixedHeight) constraints.maxHeight else maxOf(image.height, text.height)
        layout(width, height) {
            val start = (width - lerp(image.width.toFloat(), full.toFloat(), named()).roundToInt()) / 2
            image.placeRelative(start, (height - image.height) / 2)
            text.placeRelative(start + image.width + gap, (height - text.height) / 2)
        }
    }
}

/** Whether a screen reader reads what's touched. */
@Composable
private fun rememberTouchExploration(): State<Boolean> {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    val isOn = remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isOn.value = it }
        manager.addTouchExplorationStateChangeListener(listener)
        isOn.value = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return isOn
}

/** Around the parts, and between them. With names it's Material's padding of a toolbar. */
private val NamesPadding = 8.dp
private val NamesGap = 4.dp
private val IconsPadding = 4.dp

/** A part with only its icon. */
private val IconWidth: Dp = 48.dp
private val ShrunkHeight = 48.dp

/** In a part: at its ends, and between the icon and the name. */
private val PartPadding = 16.dp
private val PartGap = 8.dp

/** The floating button in the right corner, with its margin and the least room beside it. */
private val BesideButton = 80.dp

/** Below the switch: its margin, a gesture bar and its shadow. */
private val SlideRoom = 72.dp

/** How much the closed view's name is of the text's color. */
private const val CLOSED_TEXT = 0.82f
private const val LARGEST_FONT = 1.6f
