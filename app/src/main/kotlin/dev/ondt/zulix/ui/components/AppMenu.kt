package dev.ondt.zulix.ui.components

import android.graphics.Rect
import android.view.WindowManager.LayoutParams
import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuGroupShapes
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.ui.WhileShown
import dev.ondt.zulix.ui.compose.isShortWindow
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.theme.ZulixTheme

class MenuAction(
    val label: String,
    @param:DrawableRes val icon: Int,
    val isEnabled: Boolean = true,
    /** For one that turns something on or off: whether that's on. */
    val isChecked: Boolean? = null,
    val end: (@Composable () -> Unit)? = null,
    /** Which of the menu's groups it's in, for a menu that has several. */
    val group: Int = 0,
    /** It deletes something or logs you out, so it's red. */
    val isDestructive: Boolean = false,
    /** The one that it opens. It looks as in a list of channels, and holding it opens its sheet. */
    val channel: Channel? = null,
    val onClick: () -> Unit,
) {
    constructor(channel: Channel, group: Int = 0, onClick: () -> Unit) : this(
        channel.name,
        channelSymbol(channel.isPrivate, channel.isWebPublic, channel.isArchived),
        group = group,
        channel = channel,
        onClick = onClick,
    )

    /** The same one in another group. */
    fun inGroup(group: Int) = MenuAction(label, icon, isEnabled, isChecked, end, group, isDestructive, channel, onClick)
}

/**
 * What a button on a screen offers: Material's vertical menu. It closes when an action is chosen. What turns something on or
 * off has a switch and leaves the menu open, to show the change. A menu that doesn't fit on the screen scrolls, and has no gaps
 * between its groups then, as Material says. An open keyboard stays open. With [isAbove], it's over the button if there's room.
 * One that [staysClear] never covers what it's for: where it would, it's lower and scrolls.
 * Otherwise a key of the keyboard only closes it. One that [allowsTyping] stays open, and the key is for the field behind it.
 */
@Composable
fun AppMenu(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    actions: List<MenuAction>,
    isAbove: Boolean = false,
    staysClear: Boolean = isAbove,
    allowsTyping: Boolean = false,
) = MenuPopup(isOpen, onDismiss, if (isAbove) MenuAnchorPosition.Above else MenuAnchorPosition.Below, staysClear, allowsTyping) { scrolls ->
    val groups = if (scrolls) listOf(actions) else menuGroups(actions)
    groups.forEachIndexed { place, group ->
        if (place > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
        MenuGroup(shapes = MenuDefaults.groupShape(place, groups.size)) {
            group.forEachIndexed { index, action -> ActionItem(action, MenuDefaults.itemShape(index, group.size).shape, onDismiss) }
        }
    }
}

/** Two groups of a single action each are one, as a gap would only part what stands alone anyway. */
private fun menuGroups(actions: List<MenuAction>): List<List<MenuAction>> {
    val groups = actions.groupBy { it.group }.values.toList()
    return buildList {
        groups.forEachIndexed { place, group ->
            val joins = place > 0 && group.size == 1 && groups[place - 1].size == 1
            add(if (joins) removeAt(lastIndex) + group else group)
        }
    }
}

@Composable
private fun ActionItem(action: MenuAction, shape: Shape, onDismiss: () -> Unit) = DropdownMenuItem(
    onClick = {
        if (action.isChecked == null) onDismiss()
        action.onClick()
    },
    text = { if (action.channel == null) LabelAndEnd(action) else ChannelName(action.channel) },
    shape = shape,
    modifier = if (action.channel != null) {
        Modifier.opensHeld(HasSheet.InChannel(action.channel.id), onDismiss)
    } else if (action.isChecked == null) {
        Modifier
    } else {
        Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(action.isChecked)
        }
    },
    leadingIcon = {
        if (action.channel == null) {
            AppIcon(action.icon, size = MenuDefaults.LeadingIconSize)
        } else {
            ChannelIcon(action.channel, size = MenuDefaults.LeadingIconSize)
        }
    },
    enabled = action.isEnabled,
    colors = if (action.isDestructive) {
        with(MaterialTheme.colorScheme) { MenuDefaults.itemColors(textColor = error, leadingIconColor = error) }
    } else {
        MenuDefaults.itemColors()
    },
)

/** Material's own place for what's at the end gets only the room a long label leaves. Here the label wraps instead. */
@Composable
private fun LabelAndEnd(action: MenuAction) = Row(
    horizontalArrangement = Arrangement.spacedBy(MenuDefaults.DropdownMenuItemHorizontalArrangement.spacing),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(action.label, Modifier.weight(1f))
    if (action.isChecked == null) {
        action.end?.invoke()
    } else {
        Switch(action.isChecked, onCheckedChange = null, Modifier.withoutHeight(), enabled = action.isEnabled)
    }
}

/** Is drawn in the middle of its place without making that higher: with the item's padding, a switch is higher than text. */
private fun Modifier.withoutHeight() = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(content.width, 0) { content.place(0, -content.height / 2) }
}

/** The same menu for choosing one of [options]. */
@Composable
fun <T> ChoiceMenu(isOpen: Boolean, onDismiss: () -> Unit, options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) =
    GroupedChoiceMenu(isOpen, onDismiss, listOf(options), chosen, onChoose)

/** The same with gaps between the groups of [options]. */
@Composable
fun <T> GroupedChoiceMenu(isOpen: Boolean, onDismiss: () -> Unit, options: List<List<Pair<T, String>>>, chosen: T, onChoose: (T) -> Unit) =
    MenuPopup(isOpen, onDismiss) { scrolls ->
        val groups = if (scrolls) listOf(options.flatten()) else options
        groups.forEachIndexed { place, group ->
            if (place > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            MenuGroup(shapes = MenuDefaults.groupShape(place, groups.size)) {
                group.forEachIndexed { index, (option, label) ->
                    SelectableDropdownMenuItem(
                        selected = option == chosen,
                        onClick = {
                            onDismiss()
                            onChoose(option)
                        },
                        text = { Text(label) },
                        shapes = MenuDefaults.itemShape(index, group.size),
                        selectedLeadingIcon = { AppIcon(R.drawable.ic_symbol_check, size = MenuDefaults.LeadingIconSize) },
                        colors = MenuDefaults.selectableItemColors(
                            containerColor = menuColor,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        }
    }

/** On dark, Material's is darker than the rows under the menu, which would look like a hole in the list. */
val menuColor: Color
    @Composable get() =
        if (ZulixTheme.colors.isDark) MaterialTheme.colorScheme.surfaceBright else MenuDefaults.groupStandardContainerColor

/** What Material's menu keeps free above and below. Without that much, it covers what it's for. */
private val ToWindowEdge = 48.dp

@Composable
private fun MenuPopup(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    position: MenuAnchorPosition = MenuAnchorPosition.Below,
    staysClear: Boolean = false,
    allowsTyping: Boolean = false,
    /** Gets whether it scrolls. */
    groups: @Composable ColumnScope.(scrolls: Boolean) -> Unit,
) {
    // On the higher side of what it's for, by the window's height as popups have it: without the system bars. It opens once that's
    // known.
    var room by remember { mutableStateOf<Dp?>(null) }
    if (staysClear) {
        val density = LocalDensity.current
        val view = LocalView.current
        Spacer(
            Modifier.onGloballyPositioned { here ->
                val anchor = here.parentLayoutCoordinates ?: return@onGloballyPositioned
                val top = anchor.positionInRoot().y
                val edge = with(density) { ToWindowEdge.toPx() }
                val bottom = Rect().also(view::getWindowVisibleDisplayFrame).height() - edge
                room = with(density) { maxOf(minOf(top, bottom) - edge, bottom - top - anchor.size.height).toDp() }
            },
        )
    }
    if (allowsTyping && isOpen && !isShortWindow()) TapsAboveKeyboard(onDismiss)
    WhileShown {
        DropdownMenuPopup(
            isOpen && (!staysClear || room != null),
            onDismiss,
            popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(position),
            // Beside a keyboard on a phone on its side there's no room for a menu.
            properties = when {
                isShortWindow() -> MenuDefaults.DefaultMenuProperties
                allowsTyping -> WhileTyping
                else -> BesideKeyboard
            },
        ) {
            // Opens at the end that's at the button.
            val scroll = rememberScrollState(if (position == MenuAnchorPosition.Above) Int.MAX_VALUE else 0)
            val height = room?.let { Modifier.heightIn(max = it) } ?: Modifier
            // Known once it's laid out, in the first frame, before any of it can be seen. It stays so, as without the gaps it may
            // just fit.
            var scrolls by remember(LocalWindowInfo.current.containerSize) { mutableStateOf(false) }
            LaunchedEffect(scroll) { snapshotFlow { scroll.maxValue }.collect { if (it in 1..<Int.MAX_VALUE) scrolls = true } }
            Column(height.verticalScroll(scroll)) { groups(scrolls) }
        }
    }
}

/**
 * As Material's own, but it leaves the keyboard to the screen behind it. Material's closes it in a single frame, and
 * everything above it jumps down, and up again after the menu.
 */
private val BesideKeyboard = PopupProperties(LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or LayoutParams.FLAG_ALT_FOCUSABLE_IM)

/**
 * Material's window takes every touch, also those on the keyboard, whose keys would only close it. This one leaves them to what's
 * there, and [TapsAboveKeyboard] closes the menu.
 */
private val WhileTyping = PopupProperties(LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_ALT_FOCUSABLE_IM)

/** Takes the touches on the app, down to the keyboard, so that they do nothing but close the menu. */
@Composable
private fun TapsAboveKeyboard(onDismiss: () -> Unit) {
    val dismiss by rememberUpdatedState(onDismiss)
    val view = LocalView.current
    val seen = remember(view) { Rect().also(view::getWindowVisibleDisplayFrame) }
    Popup(WindowCorner, properties = PopupProperties(focusable = false)) {
        val size = with(LocalDensity.current) { DpSize(seen.width().toDp(), seen.height().toDp()) }
        Box(
            Modifier.size(size).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    dismiss()
                }
            },
        )
    }
}

private object WindowCorner : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset.Zero
}

/** The menu itself, for one that is part of the screen instead of opening over it. */
@Composable
fun MenuGroup(
    modifier: Modifier = Modifier,
    shapes: MenuGroupShapes = MenuDefaults.groupShapes(),
    items: @Composable ColumnScope.() -> Unit,
) = DropdownMenuGroup(shapes, modifier, containerColor = menuColor, content = items)
