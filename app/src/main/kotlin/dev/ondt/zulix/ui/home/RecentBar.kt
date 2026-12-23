package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.controlLabel
import dev.ondt.zulix.ui.theme.ZulixTheme

// What's above Recent's rows: the field that finds a conversation by its name, then the filters that are set.

/** Recent's top bar: "Find a conversation", and in it View, which opens [RecentViewSheet]. */
@Composable
fun RecentTopBar(onBack: (() -> Unit)?, viewModel: RecentViewModel = hiltViewModel()) =
    FindTopBar(viewModel.finding, stringResource(R.string.recent_find), onBack, onView = { viewModel.isViewOpen = true })

/** Under the top bar, scrolling with the list: a chip for everything that's set, which takes it back. */
@Composable
internal fun RecentChips(ui: RecentUiState, viewModel: RecentViewModel) {
    val chips = setFilters(ui, viewModel)
    // Never without a height: the list would take the first row for its top, and show these above it, out of view.
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 4.dp).padding(horizontal = GroupMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for (chip in chips) RemovableChip(chip)
        if (chips.size > 1) {
            TextButton(viewModel::resetView, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(stringResource(R.string.recent_reset), style = controlLabel)
            }
        }
    }
}

/** Something in the view that isn't at its default, and how to put it back. */
internal class SetFilter(@param:DrawableRes val icon: Int, val label: String, val remove: () -> Unit)

/** In the order of the sheet. */
@Composable
private fun setFilters(ui: RecentUiState, viewModel: RecentViewModel): List<SetFilter> {
    val filters = ui.filters
    return buildList {
        if (filters.unread) {
            add(SetFilter(R.drawable.ic_symbol_mark_chat_unread, stringResource(R.string.recent_unread)) { viewModel.setUnread(false) })
        }
        if (filters.view != RecentView.STANDARD) {
            val icon = if (filters.view == RecentView.FOLLOWED_TOPICS) R.drawable.ic_follow else R.drawable.ic_symbol_notifications_off
            add(SetFilter(icon, stringResource(filters.view.shortLabel)) { viewModel.setView(RecentView.STANDARD) })
        }
        if (filters.folder != FolderFilter.Any) {
            add(SetFilter(R.drawable.ic_symbol_folder, folderName(filters.folder, ui.realm)) { viewModel.setFolder(FolderFilter.Any) })
        } else if (filters.includeDms) {
            add(SetFilter(R.drawable.ic_symbol_chat, stringResource(R.string.recent_with_dms)) { viewModel.setIncludeDms(false) })
        }
        if (filters.participated) {
            add(SetFilter(R.drawable.ic_symbol_person, stringResource(R.string.recent_took_part)) { viewModel.setParticipated(false) })
        }
        if (!ui.sort.isDefault) add(SetFilter(R.drawable.ic_symbol_swap_vert, stringResource(ui.sort.label), viewModel::resetSort))
    }
}

@Composable
internal fun RemovableChip(chip: SetFilter) {
    val colors = ZulixTheme.colors
    val remove = stringResource(R.string.recent_remove)
    InputChip(
        selected = true,
        onClick = chip.remove,
        label = { Text(chip.label, style = controlLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        // Not "selected" by a tap, but gone.
        modifier = Modifier.semantics { onClick(remove, null) },
        leadingIcon = { AppIcon(chip.icon, size = 18.dp) },
        trailingIcon = { AppIcon(R.drawable.ic_symbol_close, size = 18.dp) },
        shape = CircleShape,
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = colors.selected,
            selectedLabelColor = colors.onSelected,
            selectedLeadingIconColor = colors.onSelected,
            selectedTrailingIconColor = colors.onSelected,
        ),
        border = null,
    )
}

internal val RecentView.shortLabel
    get() = when (this) {
        RecentView.FOLLOWED_TOPICS -> R.string.recent_followed
        RecentView.STANDARD -> R.string.recent_not_muted
        RecentView.ALL_TOPICS -> R.string.recent_with_muted
    }

@Composable
internal fun folderName(folder: FolderFilter, realm: RealmState) = when (folder) {
    FolderFilter.Any -> stringResource(R.string.recent_folder_any)
    FolderFilter.Uncategorized -> stringResource(R.string.recent_folder_uncategorized)
    is FolderFilter.Folder -> realm.folders[folder.id]?.name.orEmpty()
}

/** The sort in one short phrase. */
private val RecentSort.label
    get() = when (by) {
        RecentSortBy.TIME -> if (isReversed) R.string.recent_oldest_first else R.string.recent_newest_first
        RecentSortBy.CHANNEL -> if (isReversed) R.string.recent_channel_z_to_a else R.string.recent_channel_a_to_z
        RecentSortBy.CONVERSATION -> if (isReversed) R.string.recent_topic_z_to_a else R.string.recent_topic_a_to_z
        RecentSortBy.UNREAD -> if (isReversed) R.string.recent_fewest_unread else R.string.recent_most_unread
    }
