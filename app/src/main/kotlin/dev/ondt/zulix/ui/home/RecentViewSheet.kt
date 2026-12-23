package dev.ondt.zulix.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.SheetHeading
import dev.ondt.zulix.ui.components.SwitchRow
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.theme.ZulixTheme

/**
 * What Recent shows and in which order, all in one place. It opens at half the screen, with what
 * changes often; dragged up it shows the rest. Each choice counts at once, on the list behind it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentViewSheet(ui: RecentUiState, viewModel: RecentViewModel, onDismiss: () -> Unit) {
    val filters = ui.filters
    val count = if (filters == filters.widest) {
        pluralStringResource(R.plurals.recent_count, ui.total, ui.total)
    } else {
        stringResource(R.string.recent_count_of, ui.rows.size, ui.total)
    }
    val isDefault = filters == RecentFilters() && ui.sort.isDefault
    ViewSheet(onDismiss, onReset = if (isDefault) null else viewModel::resetView, summary = count) {
        SwitchRow(
            R.string.recent_only_unread,
            filters.unread,
            viewModel::setUnread,
            summary = if (filters.unread) null else pluralStringResource(R.plurals.recent_count, ui.unread, ui.unread),
        )
        SheetHeading(R.string.recent_topics)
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
            SheetHeading(R.string.recent_folder)
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (folder in ui.realm.folderChoices()) {
                    FolderChip(folderName(folder, ui.realm), folder == filters.folder) { viewModel.setFolder(folder) }
                }
            }
        }

        SheetHeading(R.string.recent_sort_by)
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
