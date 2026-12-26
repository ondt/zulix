package dev.ondt.zulix.ui.components

import android.view.WindowManager.LayoutParams
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.window.PopupProperties
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.WhileShown
import dev.ondt.zulix.ui.compose.isShortWindow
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
    val onClick: () -> Unit,
)

/**
 * What a button on a screen offers: Material's vertical menu. It closes when an action is chosen. What turns something on or
 * off has a switch and leaves the menu open, to show the change. A menu that doesn't fit on the screen scrolls. An
 * open keyboard stays open. With [isAbove], it's over the button if there's room.
 */
@Composable
fun AppMenu(isOpen: Boolean, onDismiss: () -> Unit, actions: List<MenuAction>, isAbove: Boolean = false) =
    MenuPopup(isOpen, onDismiss, if (isAbove) MenuAnchorPosition.Above else MenuAnchorPosition.Below) {
        val groups = actions.groupBy { it.group }.values
        groups.forEachIndexed { place, group ->
            if (place > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            MenuGroup(shapes = MenuDefaults.groupShape(place, groups.size)) {
                group.forEachIndexed { index, action -> ActionItem(action, MenuDefaults.itemShape(index, group.size).shape, onDismiss) }
            }
        }
    }

@Composable
private fun ActionItem(action: MenuAction, shape: Shape, onDismiss: () -> Unit) = DropdownMenuItem(
    onClick = {
        if (action.isChecked == null) onDismiss()
        action.onClick()
    },
    text = { LabelAndEnd(action) },
    shape = shape,
    modifier = if (action.isChecked == null) {
        Modifier
    } else {
        Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(action.isChecked)
        }
    },
    leadingIcon = { AppIcon(action.icon, size = MenuDefaults.LeadingIconSize) },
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
    MenuPopup(isOpen, onDismiss) {
        MenuGroup {
            options.forEachIndexed { index, (option, label) ->
                SelectableDropdownMenuItem(
                    selected = option == chosen,
                    onClick = {
                        onDismiss()
                        onChoose(option)
                    },
                    text = { Text(label) },
                    shapes = MenuDefaults.itemShape(index, options.size),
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

/** On dark, Material's is darker than the rows under the menu, which would look like a hole in the list. */
val menuColor: Color
    @Composable get() =
        if (ZulixTheme.colors.isDark) MaterialTheme.colorScheme.surfaceBright else MenuDefaults.groupStandardContainerColor

@Composable
private fun MenuPopup(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    position: MenuAnchorPosition = MenuAnchorPosition.Below,
    groups: @Composable ColumnScope.() -> Unit,
) {
    WhileShown {
        DropdownMenuPopup(
            isOpen,
            onDismiss,
            popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(position),
            // Beside a keyboard on a phone on its side there's no room for a menu.
            properties = if (isShortWindow()) MenuDefaults.DefaultMenuProperties else BesideKeyboard,
        ) {
            // Opens at the end that's at the button.
            val scroll = rememberScrollState(if (position == MenuAnchorPosition.Above) Int.MAX_VALUE else 0)
            Column(Modifier.verticalScroll(scroll), content = groups)
        }
    }
}

/**
 * As Material's own, but it leaves the keyboard to the screen behind it. Material's closes it in a single frame, and
 * everything above it jumps down, and up again after the menu.
 */
private val BesideKeyboard = PopupProperties(LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or LayoutParams.FLAG_ALT_FOCUSABLE_IM)

/** The menu itself, for one that is part of the screen instead of opening over it. */
@Composable
fun MenuGroup(
    modifier: Modifier = Modifier,
    shapes: MenuGroupShapes = MenuDefaults.groupShapes(),
    items: @Composable ColumnScope.() -> Unit,
) = DropdownMenuGroup(shapes, modifier, containerColor = menuColor, content = items)
