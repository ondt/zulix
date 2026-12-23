package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RadioButton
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
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.SheetHeading
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ViewSheet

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
        PlainSwitch(
            stringResource(R.string.recent_only_unread),
            filters.unread,
            viewModel::setUnread,
            summary = if (filters.unread) null else pluralStringResource(R.plurals.recent_count, ui.unread, ui.unread),
        )
        SheetHeading(R.string.recent_topics)
        ChoiceGroup(
            RecentView.entries.map { it to stringResource(it.shortLabel) },
            filters.view,
            viewModel::setView,
            Modifier.padding(horizontal = SheetMargin),
        )

        Spacer(Modifier.heightIn(min = 12.dp))
        val hasFolder = filters.folder != FolderFilter.Any
        PlainSwitch(
            stringResource(R.string.section_direct),
            filters.includeDms && !hasFolder,
            viewModel::setIncludeDms,
            isEnabled = !hasFolder,
            summary = if (hasFolder) stringResource(R.string.recent_folders_hold_channels) else null,
        )
        PlainSwitch(stringResource(R.string.recent_only_took_part), filters.participated, viewModel::setParticipated)

        if (ui.realm.hasFolders) {
            SheetHeading(R.string.recent_folder)
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = SheetMargin).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (folder in ui.realm.folderChoices()) {
                    AppFilterChip(
                        folderName(folder, ui.realm),
                        folder == filters.folder,
                        { viewModel.setFolder(folder) },
                        Modifier.semantics { role = Role.RadioButton },
                    )
                }
            }
        }

        SheetHeading(R.string.recent_sort_by)
        ChoiceGroup(
            RecentSortBy.entries.map { it to stringResource(it.label) },
            ui.sort.by,
            viewModel::setSortBy,
            Modifier.padding(horizontal = SheetMargin),
        )
        Spacer(Modifier.heightIn(min = 4.dp))
        val (first, reversed) = ui.sort.by.directions
        ChoiceGroup(
            listOf(false to stringResource(first), true to stringResource(reversed)),
            ui.sort.isReversed,
            viewModel::setSortReversed,
            Modifier.padding(horizontal = SheetMargin),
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
