package dev.ondt.zulix.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R

// A list's View sheet: what the list shows and in which order, all in one place. Each choice counts at
// once, on the list behind it. It opens at half the screen, so what changes often comes first.

/** [onReset] puts everything back, or is null while nothing is changed. [summary]: beside the title, how much shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewSheet(
    onDismiss: () -> Unit,
    onReset: (() -> Unit)?,
    sheet: SheetState = rememberModalBottomSheetState(),
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppBottomSheet(onDismiss, sheet) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = SheetMargin).withoutSpaceAbove(MaterialTheme.typography.titleLarge.lineHeight).heightIn(
            min = 48.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.recent_view),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            summary.orEmpty(),
            Modifier.weight(1f).padding(start = 12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onReset != null) {
            TextButton(onReset) { Text(stringResource(R.string.recent_reset)) }
        }
    }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(
            start = SheetMargin,
            end = SheetMargin,
            bottom = 24.dp,
        ),
        content = content,
    )
}

/** Where a sheet's title and controls begin. */
val SheetMargin = 16.dp

/**
 * Lays out a row centered on one line of text, [line] high, as if it began at that line. The button beside
 * the title is taller than it, and the handle already has Material's space below it, as in the other sheets.
 */
private fun Modifier.withoutSpaceAbove(line: TextUnit) = layout { measurable, constraints ->
    val row = measurable.measure(constraints)
    val above = ((row.height - line.roundToPx()) / 2).coerceAtLeast(0)
    layout(row.width, row.height - above) { row.place(0, -above) }
}

@Composable
fun SheetHeading(text: Int) = Text(
    stringResource(text),
    Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.labelLarge,
)

/**
 * One of a few: Material's connected buttons, each as wide as its label needs. The chosen one has a
 * check, or each has the [icon] of its own. Where the labels don't fit beside each other, the icons
 * go first, and then, as with large text, it's a list of radio buttons, or [ifTooWide].
 */
@Composable
fun <T> ChoiceGroup(
    choices: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    icon: ((T) -> Int)? = null,
    ifTooWide: (@Composable () -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val gap = ButtonGroupDefaults.ConnectedSpaceBetween
    val bare = choices.map { (_, label) ->
        with(density) { measurer.measure(label, style, maxLines = 1).size.width.toDp() } + ButtonPadding * 2
    }
    val withIcons = choices.mapIndexed { index, (choice, _) ->
        bare[index] + if (icon != null || choice == chosen) ToggleButtonDefaults.IconSize + ToggleButtonDefaults.IconSpacing else 0.dp
    }
    fun fits(widths: List<Dp>) = widths.fold(gap * (choices.size - 1)) { sum, width -> sum + width } <= maxWidth

    val hasIcons = fits(withIcons)
    if (!hasIcons && (icon == null || !fits(bare))) {
        if (ifTooWide != null) {
            ifTooWide()
        } else {
            Column(Modifier.selectableGroup()) {
                for ((choice, label) in choices) RadioRow(label, choice == chosen, icon?.invoke(choice)) { onChoose(choice) }
            }
        }
        return@BoxWithConstraints
    }
    val widths = if (hasIcons) withIcons else bare
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
        choices.forEachIndexed { index, (choice, label) ->
            val isChosen = choice == chosen
            ToggleButton(
                checked = isChosen,
                onCheckedChange = { if (!isChosen) onChoose(choice) },
                modifier = Modifier.weight(widths[index].value).semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = colors.surfaceContainerHighest,
                    contentColor = colors.onSurface,
                    checkedContainerColor = colors.primaryContainer,
                    checkedContentColor = colors.onPrimaryContainer,
                ),
                // The width is worked out above, to the pixel or so.
                contentPadding = PaddingValues(horizontal = ButtonPadding - 1.dp),
            ) {
                val shown = icon?.invoke(choice) ?: R.drawable.ic_symbol_check.takeIf { isChosen }
                if (hasIcons && shown != null) {
                    AppIcon(shown, size = ToggleButtonDefaults.IconSize)
                    Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                }
                Text(label, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Less than Material's 16, so that four labels fit beside each other on a phone. */
private val ButtonPadding = 13.dp

@Composable
private fun RadioRow(label: String, isChosen: Boolean, @DrawableRes icon: Int?, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(isChosen, onClick = null)
    if (icon != null) AppIcon(icon, size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(label, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
}

/** [notNow]: why it can't be changed at the moment. */
@Composable
fun SwitchRow(title: Int, isOn: Boolean, onChange: (Boolean) -> Unit, isEnabled: Boolean = true, summary: String? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, isEnabled, Role.Switch, onValueChange = onChange).heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = ListItemDefaults.verticalAlignment(),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(title),
                color = if (isEnabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (summary != null) Text(summary, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Switch(isOn, onCheckedChange = null, enabled = isEnabled)
    }
}
