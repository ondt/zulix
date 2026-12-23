package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

// The rows of Material's lists on whatever is behind them, for sheets and dialogs. On a page they're in groups: GroupRow.

/**
 * A row that does something, with an [icon] before its name, a line on what it is, and more at its [end].
 * [isDestructive]: it deletes something, so it's red.
 */
@Composable
fun PlainRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    summary: String? = null,
    isEnabled: Boolean = true,
    isDestructive: Boolean = false,
    end: (@Composable () -> Unit)? = null,
) = ListItem(
    onClick,
    modifier.semantics { role = Role.Button },
    isEnabled,
    leadingContent = icon?.let { { AppIcon(it) } },
    trailingContent = end,
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    colors = plainColors().let {
        val red = MaterialTheme.colorScheme.error
        if (isDestructive) it.copy(contentColor = red, leadingContentColor = red) else it
    },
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
) = ListItem(
    isOn,
    onChange,
    modifier.semantics { role = Role.Switch }, // Material's row says it's a checkbox
    isEnabled,
    trailingContent = { Switch(isOn, onCheckedChange = null, enabled = isEnabled) },
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    colors = plainColors(),
) { Text(title) }

/** One of several to choose from. What holds them needs [androidx.compose.foundation.selection.selectableGroup]. */
@Composable
fun PlainChoice(
    title: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    isEnabled: Boolean = true,
) = ListItem(
    isSelected,
    onSelect,
    modifier,
    isEnabled,
    leadingContent = { RadioButton(isSelected, onClick = null, enabled = isEnabled) },
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    // The radio button says what's chosen; the row stays as it is.
    shapes = ListItemDefaults.shapes().let { it.copy(selectedShape = it.shape) },
    colors = plainColors(),
) { Text(title) }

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
