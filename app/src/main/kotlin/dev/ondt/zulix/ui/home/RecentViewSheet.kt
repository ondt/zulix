package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ViewSheet

/** What Recent's list is and in which order. Each choice counts at once, on the list behind it. What only narrows it down is a filter. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentViewSheet(ui: RecentUiState, viewModel: RecentViewModel, onDismiss: () -> Unit) {
    val filters = ui.filters
    ViewSheet(
        onDismiss,
        isDefault = !filters.includeDms && !filters.showsMuted && ui.sort == RecentSort(),
        onReset = viewModel::resetView,
    ) {
        Group {
            GroupSwitch(
                stringResource(R.string.section_direct),
                filters.includeDms,
                viewModel::setIncludeDms,
                summary = if (filters.folder != FolderFilter.Any) stringResource(R.string.recent_folders_hold_channels) else null,
            )
            GroupSwitch(stringResource(R.string.muted_topics), filters.showsMuted, viewModel::setShowsMuted)
        }
        GroupHeading(stringResource(R.string.recent_sort_by))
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
            // The buttons' touch area adds the 4 dp that are missing here.
            Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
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
