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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.ZulixTheme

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
) = AppBottomSheet(onDismiss, sheet, ZulixTheme.colors.sheet) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).withoutSpaceAbove(TitleLine).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.recent_view),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = TitleLine, fontWeight = FontWeight.Normal),
        )
        Text(
            summary.orEmpty(),
            Modifier.weight(1f).padding(start = 12.dp),
            color = ZulixTheme.colors.textMuted,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onReset != null) {
            TextButton(onReset, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(stringResource(R.string.recent_reset), style = controlLabel)
            }
        }
    }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        content = content,
    )
}

private val TitleLine = 28.sp

/** Material's 14sp button and chip label, on Material's 20sp line. */
val controlLabel @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp)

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
    color = ZulixTheme.colors.sectionHeading,
    style = controlLabel,
)

/**
 * One of a few: Material's connected buttons, each as wide as its label needs. The chosen one has a
 * check, or each has the [icon] of its own. Where the labels don't fit beside each other, the icons
 * go first, and then, as with large text, it's a list of radio buttons.
 */
@Composable
fun <T> ChoiceGroup(choices: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit, icon: ((T) -> Int)? = null) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = controlLabel
        val density = LocalDensity.current
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        val bare = choices.map { (_, label) ->
            with(density) { measurer.measure(label, style, maxLines = 1).size.width.toDp() } + ButtonPadding * 2
        }
        val withIcons = choices.mapIndexed { index, (choice, _) ->
            bare[index] + if (icon != null || choice == chosen) IconSize + IconGap else 0.dp
        }
        fun fits(widths: List<Dp>) = widths.fold(gap * (choices.size - 1)) { sum, width -> sum + width } <= maxWidth

        val hasIcons = fits(withIcons)
        if (!hasIcons && (icon == null || !fits(bare))) {
            Column(Modifier.selectableGroup()) {
                for ((choice, label) in choices) RadioRow(label, choice == chosen, icon?.invoke(choice)) { onChoose(choice) }
            }
            return@BoxWithConstraints
        }
        val widths = if (hasIcons) withIcons else bare
        val colors = ZulixTheme.colors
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
                        containerColor = colors.sheetButton,
                        contentColor = colors.text,
                        checkedContainerColor = colors.fab,
                        checkedContentColor = colors.onFab,
                    ),
                    // The width is worked out above, to the pixel or so.
                    contentPadding = PaddingValues(horizontal = ButtonPadding - 1.dp),
                ) {
                    val shown = icon?.invoke(choice) ?: R.drawable.ic_symbol_check.takeIf { isChosen }
                    if (hasIcons && shown != null) {
                        AppIcon(shown, size = IconSize)
                        Spacer(Modifier.width(IconGap))
                    }
                    Text(label, style = style, maxLines = 1, softWrap = false)
                }
            }
        }
    }

private val ButtonPadding = 13.dp
private val IconSize = 18.dp
private val IconGap = 6.dp

@Composable
private fun RadioRow(label: String, isChosen: Boolean, @DrawableRes icon: Int?, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(isChosen, onClick = null)
    if (icon != null) AppIcon(icon, size = 24.dp, tint = ZulixTheme.colors.textMuted)
    Text(label, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
}

/** [notNow]: why it can't be changed at the moment. */
@Composable
fun SwitchRow(title: Int, isOn: Boolean, onChange: (Boolean) -> Unit, isEnabled: Boolean = true, summary: String? = null) {
    val colors = ZulixTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(isOn, isEnabled, Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                stringResource(title),
                color = if (isEnabled) colors.text else colors.text.copy(alpha = 0.38f),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (summary != null) Text(summary, color = colors.textMuted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            isOn,
            onCheckedChange = null,
            enabled = isEnabled,
            colors = SwitchDefaults.colors(uncheckedTrackColor = Color.Transparent, disabledUncheckedTrackColor = Color.Transparent),
        )
    }
}
