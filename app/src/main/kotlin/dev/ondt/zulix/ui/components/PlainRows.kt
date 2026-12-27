package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What a long press does, with what TalkBack calls it. */
class Hold(val label: String, val onHold: () -> Unit)

// The rows of Material's lists on whatever is behind them, for dialogs. On a page and in a sheet they're in groups: GroupRow.

/** A row that does something, with an [icon] before its name. */
@Composable
fun PlainRow(title: String, onClick: () -> Unit, @DrawableRes icon: Int, isEnabled: Boolean = true) = ListItem(
    onClick,
    Modifier.semantics { role = Role.Button },
    isEnabled,
    leadingContent = { AppIcon(icon) },
    verticalAlignment = RowAlignment,
    shapes = plainShapes(),
    colors = plainColors(),
) { Text(title) }

/** Turns something on and off. [summary] says what it does, or why it can't be changed at the moment. */
@Composable
fun PlainSwitch(
    title: String,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    isEnabled: Boolean = true,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
) = ListItem(
    isOn,
    onChange,
    modifier.semantics { role = Role.Switch }, // Material's row says it's a checkbox
    isEnabled,
    trailingContent = { Switch(isOn, onCheckedChange = null, enabled = isEnabled) },
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    shapes = plainShapes(),
    colors = plainColors(),
    contentPadding = contentPadding,
) { Text(title) }

/** One of several to choose from. What holds them needs [androidx.compose.foundation.selection.selectableGroup]. */
@Composable
fun PlainChoice(
    title: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
) = ListItem(
    isSelected,
    onSelect,
    modifier,
    leadingContent = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(isSelected, onClick = null)
            if (icon != null) AppIcon(icon)
        }
    },
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    shapes = plainShapes(),
    colors = plainColors(),
    contentPadding = contentPadding,
) { Text(title) }

/** For rows in what has margins of its own, such as a dialog. */
val NoSidePadding @Composable get() = PaddingValues(vertical = ListItemDefaults.ContentPadding.calculateTopPadding())

/**
 * Without Material's round corners, also while pressed, as the rows reach the edges of what they're in. The radio button or the
 * checkbox says what's chosen.
 */
@Composable
private fun plainShapes() = with(RectangleShape) { ListItemDefaults.shapes(this, this, this, this, this, this) }

@Composable
private fun plainColors() = ListItemDefaults.colors().let {
    it.copy(
        containerColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
        selectedContainerColor = Color.Transparent,
        selectedContentColor = it.contentColor,
        selectedLeadingContentColor = it.leadingContentColor,
        selectedTrailingContentColor = it.trailingContentColor,
        selectedSupportingContentColor = it.supportingContentColor,
    )
}
