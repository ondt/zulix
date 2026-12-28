package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.hasFolders
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.notices.noticeItem
import dev.ondt.zulix.ui.notices.rememberArriving
import dev.ondt.zulix.ui.notices.rememberNotice
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

// The channels you're subscribed to, in their folders as in the web app's left sidebar. For the others, see BrowseChannels.kt.

@HiltViewModel
class ChannelsViewModel @Inject constructor(
    shown: ShownLogin,
    private val settings: TabFilterSettings,
    private val inbox: InboxSettings,
    private val failures: UnseenFailures,
) : ViewModel() {
    private val login = shown.get()
    private val account = login.account

    val filter = ListFilter()

    /** Null for a moment at startup. */
    val filters: StateFlow<ChannelFilters?> = settings.channels(account, viewModelScope)

    /** Whether the View sheet is open. */
    var isViewOpen by mutableStateOf(false)

    val staying = StayingRows<Int>()

    /** Goes up whenever the list is opened anew. */
    var visit by mutableIntStateOf(0)
        private set

    /** The list was left for another tab, rather than for something opened from it. */
    fun onLeft() {
        visit++
    }

    fun change(change: (ChannelFilters) -> ChannelFilters) = settings.changeChannels(account, change)

    fun resetFilters() {
        filter.field.clearText()
        change { ChannelFilters() }
    }

    /** Whether the channels are grouped by folder, which the account keeps. */
    fun setFolders(isOn: Boolean) = failures.request(viewModelScope, login.session, R.string.unseen_folders)
        .also { request -> request.start { login.session.change(AccountSettings.CHANNELS_FOLDERS, isOn) } }.close()

    /** What [isFolded] goes by. Null for a moment at startup. */
    val folded: StateFlow<Set<String>?> = inbox.folded(account, viewModelScope)

    fun setFolded(groups: List<ChannelGroup>, isFolded: Boolean) = inbox.changeFolded(account) { saved ->
        groups.fold(saved) { all, group ->
            val key = group.section.key
            when {
                !isFolded -> if (group.isOnlyHidden) all - key + group.unfoldedKey else all - key
                group.isOnlyHidden -> all - group.unfoldedKey
                else -> all + key
            }
        }
    }
}

/**
 * Whether it's folded in the list of channels, by the saved keys. As in the web app, a section with only hidden channels is by
 * itself. Unlike there, it stays unfolded once you unfold it.
 */
internal fun ChannelGroup.isFolded(saved: Set<String>) = section.key in saved || (isOnlyHidden && unfoldedKey !in saved)

private val ChannelGroup.unfoldedKey get() = "${section.key} unfolded"

/** Apart from the Inbox's own, which are kept in the same place. */
internal val ChannelSection.key
    get() = when (this) {
        ChannelSection.Pinned -> "channels pinned"
        is ChannelSection.Folder -> "channels folder$id"
        is ChannelSection.Rest -> "channels other"
    }

@Composable
internal fun ChannelsTopBar(
    state: HomeUiState?,
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelsViewModel = hiltViewModel(),
) {
    val saved by viewModel.filters.collectAsStateWithLifecycle()
    val filters = saved ?: ChannelFilters()
    val folder = FolderFilter.of(filters.folder, state?.realm?.folders.orEmpty())
    val areOn = listOf(viewModel.filter.text.isNotEmpty(), filters.unread, filters.mentions, folder != FolderFilter.Any)
    FilterTopBar(
        viewModel.filter,
        stringResource(HomeView.CHANNELS.title),
        stringResource(R.string.channels_filter),
        areOn.count { it },
        onBack,
        onView = { viewModel.isViewOpen = true },
        firstAction = {
            AppIconButton(
                R.drawable.ic_symbol_add,
                stringResource(R.string.channels_browse),
                { onNavigate(Screen.BrowseChannels()) },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
internal fun ChannelsTab(
    state: HomeUiState,
    tap: ChannelAction,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelsViewModel = hiltViewModel(),
) {
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return
    val filters = viewModel.filters.collectAsStateWithLifecycle().value ?: return
    val realm = state.realm
    val filter = viewModel.filter
    val query = filter.text
    val folder = FolderFilter.of(filters.folder, realm.folders)
    val visit = viewModel.visit
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    // The list is built again only for what it's given, not for a state it reads.
    val shownExpanded = expanded
    val listState = rememberTabListState()
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val onMenu = { channel: Channel -> menuFor.value = channel.id }
    val reader = countReader()
    val focusManager = LocalFocusManager.current
    val open = { screen: Screen ->
        focusManager.clearFocus()
        onNavigate(screen)
    }
    WhenTabIsLeft(viewModel::onLeft)
    val subscribed = remember(state.channels, filters, folder, query, visit) {
        viewModel.staying.begin(listOf(filters, folder, query, visit))
        state.channels.narrowed(filters, folder, query, viewModel.staying)
    }
    val sections = remember(state.channels) { state.channels.associateBy { it.section } }
    val hidesCounts = realm.settings[AccountSettings.CHANNEL_COUNTS] == AccountSettings.COUNTS_FOR_NO_CHANNEL

    @Composable
    fun Subscribed(next: ChannelRow, shapes: ListItemShapes) {
        val row = rememberWhileSame(next) { it }
        SubscribedRow(row, tap, shapes, hidesCounts, open, onMenu) { reader.read(row.channel, row.counted) }
    }

    val arriving = rememberArriving(rememberNotice(HomeView.CHANNELS))
    // Not read in the list below, which is only made again when what it captures changes.
    val shownNotice = arriving.shown
    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        ChannelsFilterStrip(realm, filters, folder, viewModel)
        FilteredColumn(
            Triple(filters, folder, query),
            filter,
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            PaddingValues(top = 4.dp, bottom = listPadding.calculateBottomPadding()),
            arriving.isStill,
        ) {
            if (query.isEmpty()) noticeItem(shownNotice)
            if (subscribed.groups.isEmpty()) {
                emptyItem(isAtTop = query.isNotEmpty() || filters != ChannelFilters()) {
                    when {
                        query.isNotEmpty() -> NoMatches()

                        filters != ChannelFilters() -> NoMatches(stringResource(R.string.channels_nothing_filtered))

                        else -> EmptyMessage(
                            R.drawable.ic_symbol_tag,
                            stringResource(R.string.channels_empty),
                            action = stringResource(R.string.channels_browse),
                            onAction = { open(Screen.BrowseChannels()) },
                        )
                    }
                }
            }
            for (group in subscribed.groups) {
                val key = group.section.key
                // As it is without the filters.
                val whole = sections[group.section] ?: group
                val hasHeading = state.channels.size > 1
                // What's found shows wherever it is.
                val isFolded = hasHeading && query.isEmpty() && whole.isFolded(folded)
                if (hasHeading) {
                    item(key = key, contentType = "section") {
                        val rows = group.all
                        SectionHeading(
                            sectionName(group.section),
                            isFolded,
                            canFold = query.isEmpty(),
                            unread = rows.filterNot { it.countsOnlyMuted }.sumOf { it.unread },
                            hasMention = rows.any { it.hasMention },
                            mentionsOnlyMuted = rows.none { it.hasMention && !it.mentionsOnlyMuted },
                            mutedUnread = rows.sumOf { it.mutedUnread },
                            modifier = animatedRow().padding(horizontal = GroupMargin).clip(MaterialTheme.shapes.small),
                            hidesCount = hidesCounts,
                            held = group.section.held,
                        ) { viewModel.setFolded(listOf(whole), !isFolded) }
                    }
                }
                if (!isFolded) {
                    // A section with only hidden ones was unfolded to see just those.
                    val isExpanded = key in shownExpanded || (hasHeading && whole.isOnlyHidden)
                    channels(group, isExpanded, hidesCounts, onExpand = { expanded = expanded + key }) { row, shapes ->
                        Subscribed(row, shapes)
                    }
                }
            }
            if (subscribed.leftOut.isNotEmpty()) {
                // What's typed finds these too, but they aren't shown otherwise.
                item(key = "left out", contentType = "heading") {
                    GroupHeading(stringResource(R.string.left_out_by_filters, subscribed.leftOut.size), animatedRow())
                }
                groupItems(
                    subscribed.leftOut,
                    key = { it.channel.id },
                    contentType = { "channel" },
                    modifier = { animatedRow() },
                ) { row, shapes -> Subscribed(row, shapes) }
            }
            if (query.isNotEmpty()) {
                groupItems(
                    goOn(query),
                    key = { "go on " + (it is Screen.AllTopics) },
                    contentType = { "go on" },
                    modifier = { animatedRow() },
                ) { screen, shapes ->
                    GoOnRow(screen, query, shapes) { open(screen) }
                }
            }
        }
    }
    if (viewModel.isViewOpen) ChannelsViewSheet(state, folded, viewModel) { viewModel.isViewOpen = false }
    SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, realm, open, onDismiss, ChannelAction.entries.toSet() - tap) }
}

@Composable
private fun ChannelsFilterStrip(realm: RealmState, filters: ChannelFilters, folder: FolderFilter, viewModel: ChannelsViewModel) {
    val unread = stringResource(R.string.recent_unread)
    val mentions = stringResource(R.string.mentions)
    val folderName = folderName(folder, realm)
    val set = listOfNotNull(
        viewModel.filter.typed(),
        SetFilter(R.drawable.ic_symbol_mark_chat_unread, unread) { viewModel.change { it.copy(unread = false) } }
            .takeIf { filters.unread },
        SetFilter(R.drawable.ic_symbol_alternate_email, mentions) { viewModel.change { it.copy(mentions = false) } }
            .takeIf { filters.mentions },
        SetFilter(R.drawable.ic_symbol_folder, folderName) { viewModel.change { it.copy(folder = FolderFilter.Any.value) } }
            .takeIf { folder != FolderFilter.Any },
    )
    val choices = buildList<@Composable () -> Unit> {
        add {
            AppFilterChip(
                unread,
                filters.unread,
                { viewModel.change { it.copy(unread = !it.unread) } },
                icon = R.drawable.ic_symbol_mark_chat_unread,
            )
        }
        add {
            AppFilterChip(
                mentions,
                filters.mentions,
                { viewModel.change { it.copy(mentions = !it.mentions) } },
                icon = R.drawable.ic_symbol_alternate_email,
            )
        }
        if (realm.hasFolders || folder != FolderFilter.Any) {
            add { FolderChip(realm, folder) { chosen -> viewModel.change { it.copy(folder = chosen.value) } } }
        }
    }
    FilterStrip(viewModel.filter, set, viewModel::resetFilters, choices)
}

/** What the list of channels is. Folding closes the sheet, so that you see what it did. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelsViewSheet(state: HomeUiState, folded: Set<String>, viewModel: ChannelsViewModel, onDismiss: () -> Unit) {
    val hasFolders = state.realm.settings[AccountSettings.CHANNELS_FOLDERS]
    ViewSheet(onDismiss, isDefault = hasFolders != false, { viewModel.setFolders(true) }) {
        if (hasFolders != null) Group { GroupSwitch(stringResource(R.string.inbox_group_by_folder), hasFolders, viewModel::setFolders) }
        if (state.channels.size > 1) {
            val isFolded = state.channels.all { it.isFolded(folded) }
            Group {
                GroupRow(
                    stringResource(if (isFolded) R.string.inbox_expand_all else R.string.channels_collapse_all),
                    onClick = {
                        viewModel.setFolded(state.channels, !isFolded)
                        onDismiss()
                    },
                    icon = if (isFolded) R.drawable.ic_symbol_unfold_more else R.drawable.ic_symbol_unfold_less,
                )
            }
        }
    }
}

/** The rows of a section, the hidden ones behind a row that brings them in its place. */
private fun LazyListScope.channels(
    group: ChannelGroup,
    isExpanded: Boolean,
    hidesCount: Boolean,
    onExpand: () -> Unit,
    row: @Composable (ChannelRow, ListItemShapes) -> Unit,
) {
    // Null: the row for the hidden ones.
    groupItems(
        if (isExpanded || group.hidden.isEmpty()) group.all else group.active + null,
        key = { it?.channel?.id ?: "hidden ${group.section.key}" },
        contentType = { if (it == null) "hidden" else "channel" },
        modifier = { animatedRow() },
    ) { channel, shapes ->
        if (channel == null) HiddenRow(group, shapes, hidesCount, onExpand) else row(channel, shapes)
    }
}

/** A row in a group: its icon, always as wide, then the rest. */
@Composable
internal fun ChannelLine(
    shapes: ListItemShapes,
    presses: ChannelPresses,
    modifier: Modifier = Modifier,
    isMarked: Boolean = false,
    lead: @Composable () -> Unit,
    content: @Composable RowScope.() -> Unit,
) = GroupRow(
    modifier,
    onClick = presses.onClick,
    onClickLabel = presses.label,
    onLongClick = presses.onLongClick,
    onLongClickLabel = presses.longLabel,
    shapes = shapes,
    isMarked = isMarked,
    verticalAlignment = Alignment.CenterVertically, // Material's is at the top from three lines on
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

/** Brings the hidden channels of the [group], and counts what's unread in them, what's muted only if nothing else is. */
@Composable
private fun HiddenRow(group: ChannelGroup, shapes: ListItemShapes, hidesCount: Boolean, onExpand: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onExpand),
    lead = { AppIcon(R.drawable.ic_symbol_keyboard_arrow_down, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
) {
    val hidden = group.hidden
    val (name, action) = when {
        group.muted.isEmpty() -> R.string.channels_inactive to R.plurals.channels_show_inactive
        group.inactive.isEmpty() -> R.string.channels_muted to R.plurals.channels_show_muted
        else -> R.string.channels_inactive_or_muted to R.plurals.channels_show_inactive_or_muted
    }
    val spoken = pluralStringResource(action, hidden.size, hidden.size)
    Text(
        stringResource(name, hidden.size),
        Modifier.weight(1f).padding(end = 8.dp).semantics { contentDescription = spoken },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
    )
    val unread = hidden.filterNot { it.countsOnlyMuted }.sumOf { it.unread }
    val isQuiet = unread == 0
    val mentioned = hidden.filter { it.hasMention }
    MentionAndCount(mentioned.isNotEmpty(), isMuted = isQuiet, onlyMuted = mentioned.all { it.mentionsOnlyMuted }) {
        UnreadCount(if (isQuiet) hidden.sumOf { it.mutedUnread } else unread, isDot = hidesCount, isMuted = it)
    }
}

/** Where to go on with what's typed ([text]) here: to every topic, and to the channels that aren't yours. */
private fun goOn(text: String): List<Screen> =
    listOfNotNull(Screen.AllTopics(text).takeIf { text.length >= TOPIC_SEARCH_MIN }, Screen.BrowseChannels(text))

/** Leads [to] a screen that finds the same [text] in more than this list has. */
@Composable
internal fun GoOnRow(to: Screen, text: String, shapes: ListItemShapes, onOpen: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onOpen),
    lead = {
        val icon = if (to is Screen.AllTopics) R.drawable.ic_symbol_topic else R.drawable.ic_symbol_format_list_bulleted
        AppIcon(icon, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    },
) {
    Text(
        stringResource(if (to is Screen.AllTopics) R.string.topics_search_named else R.string.channels_browse_named, text),
        Modifier.weight(1f),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge,
    )
    AppIcon(R.drawable.ic_symbol_chevron_right, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
