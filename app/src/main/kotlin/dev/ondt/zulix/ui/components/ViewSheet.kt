package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.WithWidth

// A list's View sheet: what the list shows and in which order, all in one place. Each choice counts at
// once, on the list behind it. It opens at half the screen, so what changes often comes first.

/** [onReset] puts everything the sheet sets back, and stays in its place while all of it [isDefault]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewSheet(
    onDismiss: () -> Unit,
    isDefault: Boolean,
    onReset: () -> Unit,
    sheet: SheetState = rememberHalfSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) = HalfOpenSheet(onDismiss, sheet) {
    SheetTitle(
        AnnotatedString(stringResource(R.string.recent_view)),
        end = { TextAction(stringResource(R.string.view_reset), onReset, enabled = !isDefault) },
    )
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 4.dp),
        content = content,
    )
}

/**
 * One of a few: Material's connected buttons, each as wide as its label needs. The chosen one has a
 * check, or each has the [icon] of its own. Where the labels don't fit beside each other, the icons
 * go first, and then, as with large text, it's a list of radio buttons, or [ifTooWide]. A group that [canBeIcons] has
 * only those instead. In a sheet, [sheetMargins] tell how much narrower it is than that, and it can be built in parts too.
 */
@Composable
fun <T> ChoiceGroup(
    choices: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ((T) -> Int)? = null,
    ifTooWide: (@Composable () -> Unit)? = null,
    canBeIcons: Boolean = false,
    sheetMargins: Dp? = null,
) {
    val place = modifier.fillMaxWidth()
    if (sheetMargins == null) {
        BoxWithConstraints(place) { ChoiceButtons(choices, chosen, onChoose, icon, ifTooWide, canBeIcons, maxWidth) }
    } else {
        WithWidth(place, sheetMargins) { ChoiceButtons(choices, chosen, onChoose, icon, ifTooWide, canBeIcons, it) }
    }
}

@Composable
private fun <T> ChoiceButtons(
    choices: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    icon: ((T) -> Int)?,
    ifTooWide: (@Composable () -> Unit)?,
    canBeIcons: Boolean,
    maxWidth: Dp,
) {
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
    val isOnlyIcons = !hasIcons && !fits(bare) && icon != null && canBeIcons
    if (!hasIcons && !isOnlyIcons && (icon == null || !fits(bare))) {
        if (ifTooWide != null) {
            ifTooWide()
        } else {
            if (LocalIsOnSheet.current) {
                // As much room below as the touch area of the buttons has.
                Group(Modifier.selectableGroup(), sideMargin = 0.dp, bottomMargin = 4.dp) {
                    for ((choice, label) in choices) {
                        GroupChoice(label, choice == chosen, { onChoose(choice) }, icon = icon?.invoke(choice))
                    }
                }
                return
            }
            Column(Modifier.selectableGroup()) {
                for ((choice, label) in choices) {
                    PlainChoice(
                        label,
                        choice == chosen,
                        { onChoose(choice) },
                        icon = icon?.invoke(choice),
                        contentPadding = NoSidePadding,
                    )
                }
            }
        }
        return
    }
    val widths = when {
        hasIcons -> withIcons
        isOnlyIcons -> choices.map { ToggleButtonDefaults.IconSize }
        else -> bare
    }
    Row(Modifier.toldToSheet().fillMaxWidth().selectableGroup(), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
        choices.forEachIndexed { index, (choice, label) ->
            val isChosen = choice == chosen
            ToggleButton(
                checked = isChosen,
                onCheckedChange = { if (!isChosen) onChoose(choice) },
                modifier = Modifier.weight(widths[index].value).semantics { role = Role.RadioButton },
                shapes = connectedShapes(index, choices.size),
                colors = connectedButtonColors(),
                // The width is worked out above, to the pixel or so.
                contentPadding = PaddingValues(horizontal = ButtonPadding - 1.dp),
            ) {
                val shown = icon?.invoke(choice) ?: R.drawable.ic_symbol_check.takeIf { isChosen }
                if ((hasIcons || isOnlyIcons) && shown != null) {
                    AppIcon(shown, contentDescription = label.takeIf { isOnlyIcons }, size = ToggleButtonDefaults.IconSize)
                }
                if (isOnlyIcons) return@ToggleButton
                if (hasIcons && shown != null) Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                Text(label, maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * Any of a few, each on or off by itself: the same buttons as a [ChoiceGroup], which TalkBack reads as checkboxes. They're
 * equally wide and stay so, with a check on those that are on.
 */
@Composable
fun CheckGroup(
    choices: List<Pair<String, Boolean>>,
    onChange: (index: Int, isOn: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
) = // As high as the highest, if a label needs two lines.
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        choices.forEachIndexed { index, (label, isOn) ->
            ToggleButton(
                isOn,
                { onChange(index, it) },
                Modifier.weight(1f).fillMaxHeight(),
                enabled = isEnabled,
                shapes = connectedShapes(index, choices.size),
                colors = connectedButtonColors(),
            ) {
                if (isOn) {
                    AppIcon(R.drawable.ic_symbol_check, size = ToggleButtonDefaults.IconSize)
                    Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                }
                Text(label, textAlign = TextAlign.Center)
            }
        }
    }

@Composable
private fun connectedShapes(index: Int, count: Int) = when (index) {
    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

/** Less than Material's 16, so that four labels fit beside each other on a phone. */
internal val ButtonPadding = 13.dp

@Composable
internal fun connectedButtonColors() = with(MaterialTheme.colorScheme) {
    ToggleButtonDefaults.colors(
        containerColor = surfaceContainerHighest,
        contentColor = onSurface,
        checkedContainerColor = primaryContainer,
        checkedContentColor = onPrimaryContainer,
    )
}
