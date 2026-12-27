package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.FilterField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import kotlinx.coroutines.launch

/** Which of a channel's topics show, and in which order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicViewSheet(view: TopicView, viewModel: ChannelTopicsViewModel, onDismiss: () -> Unit) {
    val isDefault = view == TopicView() && viewModel.field.text.isEmpty()
    val sheet = rememberHalfSheetState()
    val scope = rememberCoroutineScope()
    ViewSheet(onDismiss, isDefault, viewModel::resetView, sheet) {
        FilterField(
            viewModel.field,
            stringResource(R.string.topics_filter),
            // Half open, the keyboard would cover the field.
            Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp).onFocusChanged {
                if (it.isFocused) scope.launch { sheet.expand() }
            },
            // To what it found, which the sheet covers.
            onKeyboardAction = {
                scope.launch {
                    sheet.hide()
                    onDismiss()
                }
            },
        )
        GroupHeading(stringResource(R.string.topics_state))
        ChoiceGroup(ResolvedFilter.entries.map { it to stringResource(it.label) }, view.resolved, { chosen ->
            viewModel.changeView { it.copy(resolved = chosen) }
        }, ButtonsPlace)
        GroupHeading(stringResource(R.string.recent_followed))
        ChoiceGroup(FollowedFilter.entries.map { it to stringResource(it.label) }, view.followed, { chosen ->
            viewModel.changeView { it.copy(followed = chosen) }
        }, ButtonsPlace)
        Group {
            GroupSwitch(
                stringResource(R.string.topics_only_unread),
                view.onlyUnread,
                { on -> viewModel.changeView { it.copy(onlyUnread = on) } },
            )
            GroupSwitch(
                stringResource(R.string.topics_hide_muted),
                view.hideMuted,
                { on -> viewModel.changeView { it.copy(hideMuted = on) } },
            )
        }
        GroupHeading(stringResource(R.string.recent_sort_by))
        ChoiceGroup(TopicSort.entries.map { it to stringResource(it.label) }, view.sort, { chosen ->
            viewModel.changeView { it.copy(sort = chosen) }
        }, ButtonsPlace)
    }
}

/** 12 dp below the buttons, of which their touch area has 4. */
private val ButtonsPlace = Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp)

private val ResolvedFilter.label
    get() = when (this) {
        ResolvedFilter.ALL -> R.string.topics_all
        ResolvedFilter.UNRESOLVED -> R.string.topics_unresolved
        ResolvedFilter.RESOLVED -> R.string.topics_resolved
    }

private val FollowedFilter.label
    get() = when (this) {
        FollowedFilter.ALL -> R.string.topics_all
        FollowedFilter.FOLLOWED -> R.string.recent_followed
        FollowedFilter.NOT_FOLLOWED -> R.string.recent_not_followed
    }

private val TopicSort.label
    get() = when (this) {
        TopicSort.LAST_MESSAGE -> R.string.topics_sort_last_message
        TopicSort.NAME -> R.string.topics_sort_name
        TopicSort.UNREAD -> R.string.recent_unread
    }

/** Everything that isn't as it starts, in a word or two each, for the top bar. */
@Composable
internal fun viewChanges(view: TopicView, query: String): List<String> = buildList {
    if (query.isNotBlank()) add(stringResource(R.string.topics_found, query.trim()))
    if (view.resolved != ResolvedFilter.ALL) add(stringResource(view.resolved.label))
    if (view.followed != FollowedFilter.ALL) add(stringResource(view.followed.label))
    if (view.onlyUnread) add(stringResource(R.string.recent_unread))
    if (view.hideMuted) add(stringResource(R.string.recent_not_muted))
    when (view.sort) {
        TopicSort.LAST_MESSAGE -> {}
        TopicSort.NAME -> add(stringResource(R.string.topics_by_name))
        TopicSort.UNREAD -> add(stringResource(R.string.recent_most_unread))
    }
}
