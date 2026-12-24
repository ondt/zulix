package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What a long press does, with what TalkBack calls it. */
class Hold(val label: String, val onHold: () -> Unit)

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
    hold: Hold? = null,
    end: (@Composable () -> Unit)? = null,
) = ListItem(
    onClick,
    modifier.semantics { role = Role.Button },
    isEnabled,
    leadingContent = icon?.let { { AppIcon(it) } },
    trailingContent = end,
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    onLongClick = hold?.onHold,
    onLongClickLabel = hold?.label,
    colors = plainColors().let {
        val red = MaterialTheme.colorScheme.error
        if (isDestructive) it.copy(contentColor = red, leadingContentColor = red) else it
    },
) { Text(title) }

/** Any other row that opens or picks something: [content] with something before it, such as a picture, and [below] it. It's marked if it [takesEnter] from the field above. */
@Composable
fun PlainRow(
    onClick: () -> Unit,
    lead: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
    takesEnter: Boolean = false,
    content: @Composable () -> Unit,
) = ListItem(
    onClick,
    modifier.semantics { role = Role.Button },
    leadingContent = lead,
    trailingContent = if (takesEnter) endWithEnter(null) else null,
    supportingContent = below,
    colors = with(MaterialTheme.colorScheme) {
        plainColors().let { if (takesEnter) it.copy(containerColor = secondaryContainer, contentColor = onSecondaryContainer) else it }
    },
    content = content,
)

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
    colors = plainColors(),
    contentPadding = contentPadding,
) { Text(title) }

/** One of the things to choose in a form, which nothing happens with until it's sent. What takes effect at once is a [PlainSwitch]. */
@Composable
fun PlainCheck(title: String, isChecked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, isEnabled: Boolean = true) =
    ListItem(
        isChecked,
        onChange,
        modifier,
        isEnabled,
        // As wide as a radio button, so that titles below each other are in line.
        leadingContent = { Checkbox(isChecked, onCheckedChange = null, Modifier.size(24.dp).wrapContentSize(), isEnabled) },
        verticalAlignment = RowAlignment,
        shapes = plainShapes(),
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
    @DrawableRes icon: Int? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
) = ListItem(
    isSelected,
    onSelect,
    modifier,
    isEnabled,
    leadingContent = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(isSelected, onClick = null, enabled = isEnabled)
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

/** The radio button or the checkbox says what's chosen; the row stays as it is. */
@Composable
private fun plainShapes() = ListItemDefaults.shapes().let { it.copy(selectedShape = it.shape) }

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
