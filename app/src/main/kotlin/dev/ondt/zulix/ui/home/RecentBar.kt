package dev.ondt.zulix.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedToggleButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.widest
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.ZulixTheme

// What's above Recent's rows: the field that finds a conversation by its name, then what the list
// shows and how many that is.

/**
 * Recent's top bar: "Find a conversation" and, beside it, the magnifier that searches messages, as
 * on every other tab. The field filters the list under it as you type. A tap into it makes room for
 * finding: its arrow, or back, leaves that and clears the text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentTopBar(onBack: (() -> Unit)?, onSearch: () -> Unit, viewModel: RecentViewModel = hiltViewModel()) {
    val colors = ZulixTheme.colors
    val focusManager = LocalFocusManager.current
    val isFinding = viewModel.isFinding
    val leave = {
        viewModel.field.clearText()
        focusManager.clearFocus()
    }
    BackHandler(isFinding, leave)
    DisposableEffect(viewModel) { onDispose { viewModel.isFieldFocused = false } }
    Row(
        Modifier.fillMaxWidth().background(colors.background).windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .heightIn(min = TopAppBarDefaults.TopAppBarExpandedHeight)
            .padding(
                start = if (onBack == null || isFinding) 12.dp else 4.dp,
                end = if (isFinding) 12.dp else 4.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null && !isFinding) AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack)
        TextField(
            viewModel.field,
            Modifier.weight(1f).onFocusChanged { viewModel.isFieldFocused = it.isFocused },
            placeholder = {
                Text(
                    stringResource(R.string.recent_find),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingIcon = {
                if (isFinding) {
                    AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.recent_stop_finding), leave, iconSize = 24.dp)
                } else {
                    AppIcon(R.drawable.ic_filter_alt, size = 24.dp)
                }
            },
            trailingIcon = if (viewModel.field.text.isEmpty()) {
                null
            } else {
                {
                    AppIconButton(
                        R.drawable.ic_symbol_close,
                        stringResource(R.string.recent_clear_filter),
                        { viewModel.field.clearText() },
                        iconSize = 24.dp,
                    )
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            shape = CircleShape,
            // With large text the field grows, and keeps the text off its edges.
            contentPadding = PaddingValues(vertical = 8.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = colors.searchFieldActive,
                unfocusedContainerColor = if (isFinding) colors.searchFieldActive else colors.searchField,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedPlaceholderColor = colors.text.copy(alpha = 0.7f),
                unfocusedPlaceholderColor = colors.text.copy(alpha = 0.7f),
                focusedLeadingIconColor = colors.text,
                unfocusedLeadingIconColor = colors.text.copy(alpha = 0.7f),
                focusedTrailingIconColor = colors.text,
                unfocusedTrailingIconColor = colors.text,
            ),
        )
        if (!isFinding) AppIconButton(R.drawable.ic_symbol_search, stringResource(R.string.search_messages), onSearch, iconSize = 24.dp)
    }
}

/** Material's 14sp button and chip label, in the SemiBold of Zulix's Source Sans or Roboto's Medium. */
internal val controlLabel @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp)

/**
 * Under the top bar, scrolling with the list: the Unread toggle, how many conversations show, and
 * View, which opens [RecentViewSheet]. Then a chip for everything else that's set. While you're
 * finding by name, only the chips.
 */
@Composable
internal fun RecentControls(ui: RecentUiState, isFinding: Boolean, viewModel: RecentViewModel, onView: () -> Unit) {
    val colors = ZulixTheme.colors
    val chips = setFilters(ui, viewModel, withUnread = isFinding)
    // Never without a height: the list would take the first row for its top, and show these above it, out of view.
    Column(Modifier.fillMaxWidth().heightIn(min = 1.dp).padding(start = 12.dp, end = 4.dp)) {
        if (!isFinding) {
            val count = @Composable { modifier: Modifier, align: TextAlign ->
                Text(
                    if (ui.filters == ui.filters.widest) {
                        pluralStringResource(R.plurals.recent_count, ui.total, ui.total)
                    } else {
                        stringResource(R.string.recent_count_of, ui.rows.size, ui.total)
                    },
                    modifier,
                    color = colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = align,
                )
            }
            val hasOwnLine = LocalDensity.current.fontScale > 1.15f
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                UnreadToggle(ui.filters.unread, ui.unread, viewModel::setUnread)
                if (hasOwnLine) Spacer(Modifier.weight(1f)) else count(Modifier.weight(1f).padding(horizontal = 8.dp), TextAlign.Center)
                TextButton(onView, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    AppIcon(R.drawable.ic_symbol_tune, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.recent_view), style = controlLabel, maxLines = 1)
                }
            }
            if (hasOwnLine) count(Modifier.padding(start = 4.dp, bottom = 8.dp), TextAlign.Start)
        }
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                for (chip in chips) RemovableChip(chip)
                if (chips.size > 1) {
                    TextButton(viewModel::resetView, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Text(stringResource(R.string.recent_reset), style = controlLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun UnreadToggle(isOn: Boolean, count: Int, onChange: (Boolean) -> Unit) {
    val colors = ZulixTheme.colors
    OutlinedToggleButton(
        isOn,
        onChange,
        shapes = ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight),
        colors = ToggleButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = colors.text,
            checkedContainerColor = colors.selected,
            checkedContentColor = colors.onSelected,
        ),
        border = if (isOn) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        AppIcon(if (isOn) R.drawable.ic_symbol_check else R.drawable.ic_symbol_mark_chat_unread, size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            // With it on, the count beside it says the same.
            if (isOn || count == 0) stringResource(R.string.recent_unread) else stringResource(R.string.recent_unread_count, count),
            style = controlLabel,
            maxLines = 1,
        )
    }
}

/** Something in the view that isn't at its default, and how to put it back. */
private class SetFilter(@param:DrawableRes val icon: Int, val label: String, val remove: () -> Unit)

/** In the order of the sheet. [withUnread]: also the toggle, while it doesn't show itself. */
@Composable
private fun setFilters(ui: RecentUiState, viewModel: RecentViewModel, withUnread: Boolean): List<SetFilter> {
    val filters = ui.filters
    return buildList {
        if (withUnread && filters.unread) {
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
