package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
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

/** Any other row that opens or picks something: [content] with something before it, such as a picture, [below] it and at its [end]. It's marked if it [takesEnter] from the field above. */
@Composable
fun PlainRow(
    onClick: () -> Unit,
    lead: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
    takesEnter: Boolean = false,
    hold: Hold? = null,
    onClickLabel: String? = null,
    isEnabled: Boolean = true,
    end: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = ListItemDefaults.ContentPadding,
    content: @Composable () -> Unit,
) = ListItem(
    onClick,
    modifier.semantics {
        role = Role.Button
        // Material's row has no parameter for it.
        if (onClickLabel != null) onClick(onClickLabel, null)
    },
    isEnabled,
    onLongClick = hold?.onHold,
    onLongClickLabel = hold?.label,
    leadingContent = lead,
    trailingContent = if (takesEnter) endWithEnter(end) else end,
    supportingContent = below,
    colors = if (takesEnter) markedColors() else plainColors(),
    contentPadding = contentPadding,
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

/**
 * One of a filtered list that's [isChosen] or not, with a radio button, or with a checkbox if [isOneOfMany] can be. It's marked if it
 * [takesEnter] from the field above.
 */
@Composable
fun PlainPick(
    title: String,
    isChosen: Boolean,
    onClick: () -> Unit,
    isOneOfMany: Boolean,
    takesEnter: Boolean,
    summary: String? = null,
    hold: Hold? = null,
    picture: (@Composable () -> Unit)? = null,
) = ListItem(
    onClick,
    Modifier.semantics {
        role = if (isOneOfMany) Role.Checkbox else Role.RadioButton
        if (isOneOfMany) toggleableState = ToggleableState(isChosen) else selected = isChosen
    },
    onLongClick = hold?.onHold,
    onLongClickLabel = hold?.label,
    leadingContent = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isOneOfMany) Checkbox(isChosen, onCheckedChange = null) else RadioButton(isChosen, onClick = null)
            picture?.invoke()
        }
    },
    trailingContent = if (takesEnter) endWithEnter(null) else null,
    supportingContent = summary?.let { { Text(it) } },
    verticalAlignment = RowAlignment,
    colors = if (takesEnter) markedColors() else plainColors(),
) { Text(title) }

/** For rows in what has margins of its own, such as a dialog. */
val NoSidePadding @Composable get() = PaddingValues(vertical = ListItemDefaults.ContentPadding.calculateTopPadding())

/** The radio button or the checkbox says what's chosen; the row stays as it is. */
@Composable
private fun plainShapes() = ListItemDefaults.shapes().let { it.copy(selectedShape = it.shape) }

@Composable
private fun markedColors() = plainColors().copy(
    containerColor = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    leadingContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    supportingContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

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
