package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.SheetHeading
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ViewSheet
import kotlinx.coroutines.launch

/** Which of a channel's topics show, and in which order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicViewSheet(view: TopicView, viewModel: ChannelTopicsViewModel, onDismiss: () -> Unit) {
    val isDefault = view == TopicView() && viewModel.field.text.isEmpty()
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    ViewSheet(onDismiss, onReset = if (isDefault) null else viewModel::resetView, sheet) {
        FindField(
            viewModel.field,
            // Half open, the keyboard would cover the field.
            onFocus = { scope.launch { sheet.expand() } },
            // To what it found, which the sheet covers.
            onDone = {
                scope.launch {
                    sheet.hide()
                    onDismiss()
                }
            },
        )
        SheetHeading(R.string.topics_state)
        ChoiceGroup(ResolvedFilter.entries.map { it to stringResource(it.label) }, view.resolved, { chosen ->
            viewModel.changeView { it.copy(resolved = chosen) }
        }, Modifier.padding(horizontal = SheetMargin))
        SheetHeading(R.string.recent_followed)
        ChoiceGroup(FollowedFilter.entries.map { it to stringResource(it.label) }, view.followed, { chosen ->
            viewModel.changeView { it.copy(followed = chosen) }
        }, Modifier.padding(horizontal = SheetMargin))
        Spacer(Modifier.heightIn(min = 12.dp))
        PlainSwitch(
            stringResource(R.string.topics_only_unread),
            view.onlyUnread,
            { on -> viewModel.changeView { it.copy(onlyUnread = on) } },
        )
        PlainSwitch(stringResource(R.string.topics_hide_muted), view.hideMuted, { on -> viewModel.changeView { it.copy(hideMuted = on) } })
        SheetHeading(R.string.recent_sort_by)
        ChoiceGroup(TopicSort.entries.map { it to stringResource(it.label) }, view.sort, { chosen ->
            viewModel.changeView { it.copy(sort = chosen) }
        }, Modifier.padding(horizontal = SheetMargin))
    }
}

@Composable
private fun FindField(field: TextFieldState, onFocus: () -> Unit, onDone: () -> Unit) {
    // The other fields' colors would hardly show on a sheet.
    val container = MaterialTheme.colorScheme.surfaceContainerHighest
    PillField(
        field,
        stringResource(R.string.topics_find),
        clearLabel = stringResource(R.string.recent_clear_filter),
        isActive = false,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SheetMargin).onFocusChanged { if (it.isFocused) onFocus() },
        onKeyboardAction = { onDone() },
        container = container,
        activeContainer = container,
    ) { AppIcon(R.drawable.ic_symbol_filter_alt) }
}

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
