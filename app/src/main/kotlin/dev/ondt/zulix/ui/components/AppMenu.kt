package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

class MenuAction(
    val label: String,
    @param:DrawableRes val icon: Int,
    val isEnabled: Boolean = true,
    val end: (@Composable () -> Unit)? = null,
    val onClick: () -> Unit,
)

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
            trailingContent = action.end,
            enabled = action.isEnabled,
        )
    }
}

/** The same menu for choosing one of [options]. */
@Composable
fun <T> ChoiceMenu(isOpen: Boolean, onDismiss: () -> Unit, options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) =
    MenuGroup(isOpen, onDismiss) {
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
                colors = MenuDefaults.selectableItemColors(containerColor = menuColor),
            )
        }
    }

/** On dark, Material's is darker than the rows under the menu, which would look like a hole in the list. */
private val menuColor: Color
    @Composable get() =
        if (ZulixTheme.colors.isDark) MaterialTheme.colorScheme.surfaceBright else MenuDefaults.groupStandardContainerColor

@Composable
private fun MenuGroup(isOpen: Boolean, onDismiss: () -> Unit, items: @Composable () -> Unit) =
    DropdownMenuPopup(isOpen, onDismiss) { MenuGroup { items() } }

/** The menu itself, for one that is part of the screen instead of opening over it. */
@Composable
fun MenuGroup(modifier: Modifier = Modifier, items: @Composable ColumnScope.() -> Unit) =
    DropdownMenuGroup(MenuDefaults.groupShapes(), modifier, containerColor = menuColor, content = items)
