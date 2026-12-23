package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

class MenuAction(val label: String, @param:DrawableRes val icon: Int, val isEnabled: Boolean = true, val onClick: () -> Unit)

/** What a button on a screen offers: Material's vertical menu, in one group. It closes when an action is chosen. */
@Composable
fun AppMenu(isOpen: Boolean, onDismiss: () -> Unit, actions: List<MenuAction>) = MenuGroup(isOpen, onDismiss) {
    actions.forEachIndexed { index, action ->
        DropdownMenuItem(
            onClick = {
                onDismiss()
                action.onClick()
            },
            text = { Text(action.label) },
            shape = MenuDefaults.itemShape(index, actions.size).shape,
            leadingIcon = { AppIcon(action.icon, size = MenuDefaults.LeadingIconSize) },
            enabled = action.isEnabled,
        )
    }
}

/** The same menu for choosing one of [options]. */
@Composable
fun <T> ChoiceMenu(isOpen: Boolean, onDismiss: () -> Unit, options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) =
    MenuGroup(isOpen, onDismiss) {
        val colors = ZulixTheme.colors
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
                // Material's are the tertiary container's, which the theme doesn't have.
                colors = MenuDefaults.selectableItemColors(
                    containerColor = menuColor,
                    selectedContainerColor = colors.selected,
                    selectedTextColor = colors.onSelected,
                    selectedLeadingIconColor = colors.onSelected,
                ),
            )
        }
    }

/** On dark, Material's is darker than the rows under the menu, which would look like a hole in the list. */
private val menuColor: Color
    @Composable get() = with(ZulixTheme.colors) { if (isDark) sheetButton else MenuDefaults.groupStandardContainerColor }

@Composable
private fun MenuGroup(isOpen: Boolean, onDismiss: () -> Unit, items: @Composable () -> Unit) = DropdownMenuPopup(isOpen, onDismiss) {
    DropdownMenuGroup(MenuDefaults.groupShapes(), containerColor = menuColor) { items() }
}
