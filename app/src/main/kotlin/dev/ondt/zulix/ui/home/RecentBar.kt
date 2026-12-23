package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.theme.ZulixTheme

// What's above Recent's rows: the field that finds a conversation by its name, then the filters that are set.

/**
 * Recent's top bar: "Find a conversation", which filters the list under it as you type, and in it
 * View, which opens [RecentViewSheet]. A tap into it makes room for finding: its arrow, or back,
 * leaves that and clears the text.
 */
@Composable
fun RecentTopBar(onBack: (() -> Unit)?, viewModel: RecentViewModel = hiltViewModel()) {
    val focusManager = LocalFocusManager.current
    val isFinding = viewModel.isFinding
    val leave = {
        viewModel.field.clearText()
        focusManager.clearFocus()
    }
    BackHandler(isFinding, leave)
    DisposableEffect(viewModel) { onDispose { viewModel.isFieldFocused = false } }
    val hasBack = onBack != null && !isFinding
    FieldTopBar(
        start = { if (hasBack) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp) },
        hasStart = hasBack,
    ) {
        PillField(
            viewModel.field,
            stringResource(R.string.recent_find),
            stringResource(R.string.recent_clear_filter),
            isFinding,
            Modifier.weight(1f).onFocusChanged { viewModel.isFieldFocused = it.isFocused },
            end = {
                AppIconButton(
                    R.drawable.ic_symbol_tune,
                    stringResource(R.string.recent_view),
                    {
                        focusManager.clearFocus()
                        viewModel.isViewOpen = true
                    },
                    iconSize = 24.dp,
                )
            },
        ) {
            if (isFinding) {
                AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.recent_stop_finding), leave, iconSize = 24.dp)
            } else {
                AppIcon(R.drawable.ic_filter_alt, size = 24.dp)
            }
        }
    }
}

/** Material's 14sp button and chip label, on Material's 20sp line. */
internal val controlLabel @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp)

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
private class SetFilter(@param:DrawableRes val icon: Int, val label: String, val remove: () -> Unit)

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
private fun RemovableChip(chip: SetFilter) {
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
