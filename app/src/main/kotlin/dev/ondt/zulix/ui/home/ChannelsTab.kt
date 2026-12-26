package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.feed.rememberWhileSame
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import javax.inject.Inject

// The channels you're subscribed to, in their folders as in the web app's left sidebar. For the others, see OtherChannels.kt.

@HiltViewModel
class ChannelsViewModel @Inject constructor(shown: ShownLogin, private val settings: InboxSettings) : ViewModel() {
    private val account = shown.get().account

    /** "Filter channels". */
    val finding = Finding()

    /** What [isFolded] goes by. Null for a moment at startup. */
    val folded: StateFlow<Set<String>?> = settings.folded(account, viewModelScope)

    fun setFolded(group: ChannelGroup, isFolded: Boolean) = settings.changeFolded(account) { all ->
        val key = group.section.key
        when {
            !isFolded -> if (group.isDemoted) all - key + group.unfoldedKey else all - key
            group.isDemoted -> all - group.unfoldedKey
            else -> all + key
        }
    }
}

/**
 * Whether it's folded in the list of channels, by the saved keys. As in the web app, a demoted folder is by itself
 * (stream_list.ts sections_with_only_inactive_or_muted). Unlike there, it stays unfolded once you unfold it.
 */
internal fun ChannelGroup.isFolded(saved: Set<String>) = section.key in saved || (isDemoted && unfoldedKey !in saved)

private val ChannelGroup.unfoldedKey get() = "${section.key} unfolded"

/** Apart from the Inbox's own, which are kept in the same place. */
internal val ChannelSection.key
    get() = when (this) {
        ChannelSection.Pinned -> "channels pinned"
        is ChannelSection.Folder -> "channels folder$id"
        is ChannelSection.Rest -> "channels other"
    }

@Composable
internal fun ChannelsTopBar(onBack: (() -> Unit)?, viewModel: ChannelsViewModel = hiltViewModel()) =
    FindTopBar(viewModel.finding, stringResource(R.string.channels_filter), onBack)

@Composable
internal fun ChannelsTab(
    state: HomeUiState,
    tap: ChannelAction,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelsViewModel = hiltViewModel(),
) {
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return
    val query = viewModel.finding.field.text.toString().trim()
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val listState = rememberTabListState()
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val onMenu = { channel: Channel -> menuFor.value = channel.id }
    val reader = countReader()
    val focusManager = LocalFocusManager.current
    val open = { screen: Screen ->
        focusManager.clearFocus()
        onNavigate(screen)
    }
    LaunchedEffect(viewModel, listState) {
        // Other text finds other channels, the best from the top.
        snapshotFlow { viewModel.finding.field.text.toString() }.drop(1).collect { listState.scrollToItem(0) }
    }
    val groups = remember(state.channels, query) { if (query.isEmpty()) state.channels else state.channels.found(query) }
    val realm = state.realm

    val hidesCounts = realm.settings[AccountSettings.CHANNEL_COUNTS] == AccountSettings.COUNTS_FOR_NO_CHANNEL

    SteadyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        for (group in groups) {
            val key = group.section.key
            val hasHeading = state.channels.size > 1
            // What's found shows wherever it is.
            val isFolded = hasHeading && query.isEmpty() && group.isFolded(folded)
            if (hasHeading) {
                item(key = key, contentType = "section") {
                    val rows = group.active + group.inactive
                    SectionHeading(
                        sectionName(group.section),
                        isFolded,
                        canFold = query.isEmpty(),
                        unread = rows.filterNot { it.countsOnlyMuted }.sumOf { it.unread },
                        hasMention = rows.any { it.hasMention },
                        mentionsOnlyMuted = rows.none { it.hasMention && !it.mentionsOnlyMuted },
                        mutedUnread = rows.filter { it.countsOnlyMuted }.sumOf { it.unread },
                        modifier = animatedRow().padding(horizontal = GroupMargin).clip(MaterialTheme.shapes.small),
                        hidesCount = hidesCounts,
                    ) { viewModel.setFolded(group, !isFolded) }
                }
            }
            if (!isFolded) {
                // A demoted folder was unfolded to see just those.
                channels(group, isExpanded = key in expanded || group.isDemoted, onExpand = { expanded = expanded + key }) {
                        next,
                        shapes,
                    ->
                    val row = rememberWhileSame(next) { it }
                    SubscribedRow(row, tap, shapes, hidesCounts, open, onMenu) { reader.read(row.channel, row.counted) }
                }
            }
        }
        if (groups.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                if (query.isEmpty()) {
                    NothingHere(R.drawable.ic_symbol_tag, R.string.channels_empty)
                } else {
                    NothingHere(R.drawable.ic_symbol_filter_alt, R.string.channels_none_found)
                }
            }
        }
    }
    SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, realm, open, onDismiss, ChannelTaps.views - tap) }
}

/** The rows of a section, the inactive ones behind a row that brings them. */
private fun LazyListScope.channels(
    group: ChannelGroup,
    isExpanded: Boolean,
    onExpand: () -> Unit,
    row: @Composable (ChannelRow, ListItemShapes) -> Unit,
) {
    val hidesInactive = group.inactive.isNotEmpty() && !isExpanded
    // Null: the row for the inactive ones.
    groupItems(
        if (hidesInactive) group.active + null else group.active + group.inactive,
        key = { it?.channel?.id ?: "inactive ${group.section.key}" },
        contentType = { if (it == null) "inactive" else "channel" },
        modifier = { animatedRow() },
    ) { channel, shapes ->
        if (channel == null) InactiveRow(group.inactive.size, shapes, onExpand) else row(channel, shapes)
    }
}

/** A row in a group: its icon, always as wide, then the rest. */
@Composable
internal fun ChannelLine(
    shapes: ListItemShapes,
    presses: ChannelPresses,
    modifier: Modifier = Modifier,
    lead: @Composable () -> Unit,
    content: @Composable RowScope.() -> Unit,
) = GroupRow(
    modifier,
    onClick = presses.onClick,
    onClickLabel = presses.label,
    onLongClick = presses.onLongClick,
    onLongClickLabel = presses.longLabel,
    shapes = shapes,
    verticalAlignment = ListItemDefaults.verticalAlignment(),
    lead = { Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { lead() } },
) { Row(verticalAlignment = Alignment.CenterVertically, content = content) }

@Composable
internal fun ChannelName(name: String, isUnread: Boolean, modifier: Modifier = Modifier, state: TopicVisibility? = null) {
    NameWithState(
        AnnotatedString(name),
        state,
        modifier,
        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
        maxLines = if (isLargeFont()) 2 else 1,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun SubscribedRow(
    row: ChannelRow,
    tap: ChannelAction,
    shapes: ListItemShapes,
    hidesCount: Boolean,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
    onMarkRead: () -> Unit,
) = MutedRow(row.channel.isMuted) {
    val channel = row.channel
    ChannelLine(
        shapes,
        channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
        Modifier.markReadAction(onMarkRead.takeIf { row.unread > 0 }),
        lead = { ChannelIcon(channel, size = 20.dp) },
    ) {
        ChannelName(
            channel.name,
            isUnread = row.unread > 0 && !row.countsOnlyMuted && !channel.isMuted,
            Modifier.weight(1f).padding(end = 8.dp),
            channel.shownVisibility,
        )
        MentionAndCount(row.hasMention, isMuted = row.countsOnlyMuted, onlyMuted = row.mentionsOnlyMuted) {
            UnreadCount(row.unread, isDot = hidesCount, isMuted = it, onMarkRead = onMarkRead) { onMenu(channel) }
        }
    }
}

@Composable
private fun InactiveRow(count: Int, shapes: ListItemShapes, onExpand: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onExpand),
    lead = { AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
) {
    Text(
        pluralStringResource(R.plurals.inactive_channels, count, count),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** In place of the rows of a list that has something above them. */
@Composable
internal fun NothingHere(icon: Int, text: Int) = EmptyMessage(icon, stringResource(text))
