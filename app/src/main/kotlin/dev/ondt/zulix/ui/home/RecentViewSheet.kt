package dev.ondt.zulix.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.folderChoices
import dev.ondt.zulix.core.recent.hasFolders
import dev.ondt.zulix.core.recent.widest
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * What Recent shows and in which order, all in one place. It opens at half the screen, with what
 * changes often; dragged up it shows the rest. Each choice counts at once, on the list behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentViewSheet(ui: RecentUiState, viewModel: RecentViewModel, onDismiss: () -> Unit) {
    val filters = ui.filters
    AppBottomSheet(onDismiss, containerColor = ZulixTheme.colors.sheet) {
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
                if (filters == filters.widest) {
                    pluralStringResource(R.plurals.recent_count, ui.total, ui.total)
                } else {
                    stringResource(R.string.recent_count_of, ui.rows.size, ui.total)
                },
                Modifier.weight(1f).padding(start = 12.dp),
                color = ZulixTheme.colors.textMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (filters != RecentFilters() || !ui.sort.isDefault) {
                TextButton(viewModel::resetView, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(stringResource(R.string.recent_reset), style = controlLabel)
                }
            }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            SwitchRow(
                R.string.recent_only_unread,
                filters.unread,
                viewModel::setUnread,
                summary = if (filters.unread) null else pluralStringResource(R.plurals.recent_count, ui.unread, ui.unread),
            )
            Heading(R.string.recent_topics)
            ChoiceGroup(RecentView.entries.map { it to stringResource(it.shortLabel) }, filters.view, viewModel::setView)

            Spacer(Modifier.heightIn(min = 12.dp))
            val hasFolder = filters.folder != FolderFilter.Any
            SwitchRow(
                R.string.section_direct,
                filters.includeDms && !hasFolder,
                viewModel::setIncludeDms,
                isEnabled = !hasFolder,
                summary = if (hasFolder) stringResource(R.string.recent_folders_hold_channels) else null,
            )
            SwitchRow(R.string.recent_only_took_part, filters.participated, viewModel::setParticipated)

            if (ui.realm.hasFolders) {
                Heading(R.string.recent_folder)
                FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (folder in ui.realm.folderChoices()) {
                        FolderChip(folderName(folder, ui.realm), folder == filters.folder) { viewModel.setFolder(folder) }
                    }
                }
            }

            Heading(R.string.recent_sort_by)
            ChoiceGroup(RecentSortBy.entries.map { it to stringResource(it.label) }, ui.sort.by, viewModel::setSortBy)
            Spacer(Modifier.heightIn(min = 4.dp))
            val (first, reversed) = ui.sort.by.directions
            ChoiceGroup(
                listOf(false to stringResource(first), true to stringResource(reversed)),
                ui.sort.isReversed,
                viewModel::setSortReversed,
            )
        }
    }
}

private val TitleLine = 28.sp

/**
 * Lays out a row centered on one line of text, [line] high, as if it began at that line. The button beside
 * the title is taller than it, and the handle already has Material's space below it, as in the other sheets.
 */
private fun Modifier.withoutSpaceAbove(line: TextUnit) = layout { measurable, constraints ->
    val row = measurable.measure(constraints)
    val above = ((row.height - line.roundToPx()) / 2).coerceAtLeast(0)
    layout(row.width, row.height - above) { row.place(0, -above) }
}

private val RecentSortBy.label
    get() = when (this) {
        RecentSortBy.TIME -> R.string.recent_sort_time
        RecentSortBy.CHANNEL -> R.string.recent_sort_channel
        RecentSortBy.CONVERSATION -> R.string.recent_sort_topic
        RecentSortBy.UNREAD -> R.string.recent_unread
    }

/** The direction each starts with, then the other. */
private val RecentSortBy.directions
    get() = when (this) {
        RecentSortBy.TIME -> R.string.recent_newest_first to R.string.recent_oldest_first
        RecentSortBy.CHANNEL, RecentSortBy.CONVERSATION -> R.string.recent_a_to_z to R.string.recent_z_to_a
        RecentSortBy.UNREAD -> R.string.recent_most_first to R.string.recent_fewest_first
    }

@Composable
private fun Heading(text: Int) = Text(
    stringResource(text),
    Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    color = ZulixTheme.colors.sectionHeading,
    style = controlLabel,
)

/**
 * One of a few: Material's connected buttons, each as wide as its label needs. Where the labels
 * don't fit beside each other, as with large text, a list of radio buttons.
 */
@Composable
private fun <T> ChoiceGroup(choices: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = controlLabel
        val density = LocalDensity.current
        val widths = choices.map { (choice, label) ->
            with(density) { measurer.measure(label, style, maxLines = 1).size.width.toDp() } + ButtonPadding * 2 +
                if (choice == chosen) CheckSize + CheckGap else 0.dp
        }
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        val needed = widths.fold(gap * (choices.size - 1)) { sum, width -> sum + width }
        if (needed > maxWidth) {
            Column(Modifier.selectableGroup()) {
                for ((choice, label) in choices) RadioRow(label, choice == chosen) { onChoose(choice) }
            }
            return@BoxWithConstraints
        }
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
                    if (isChosen) {
                        AppIcon(R.drawable.ic_symbol_check, size = CheckSize)
                        Spacer(Modifier.width(CheckGap))
                    }
                    Text(label, style = style, maxLines = 1, softWrap = false)
                }
            }
        }
    }

private val ButtonPadding = 13.dp
private val CheckSize = 18.dp
private val CheckGap = 6.dp

@Composable
private fun RadioRow(label: String, isChosen: Boolean, onChoose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(isChosen, onClick = null)
    Text(label, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun SwitchRow(title: Int, isOn: Boolean, onChange: (Boolean) -> Unit, isEnabled: Boolean = true, summary: String? = null) {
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

@Composable
private fun FolderChip(name: String, isChosen: Boolean, onChoose: () -> Unit) {
    val colors = ZulixTheme.colors
    FilterChip(
        isChosen,
        onChoose,
        label = { Text(name, style = controlLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.semantics { role = Role.RadioButton },
        leadingIcon = if (isChosen) {
            { AppIcon(R.drawable.ic_symbol_check, size = 18.dp) }
        } else {
            null
        },
        shape = if (isChosen) CircleShape else RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            labelColor = colors.text,
            selectedContainerColor = colors.selected,
            selectedLabelColor = colors.onSelected,
            selectedLeadingIconColor = colors.onSelected,
        ),
        border = if (isChosen) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    )
}
