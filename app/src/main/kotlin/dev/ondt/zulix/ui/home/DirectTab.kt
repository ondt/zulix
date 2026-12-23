package dev.ondt.zulix.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.MUTED
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SwitchRow
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

// Every direct conversation, newest first, as the web app's left sidebar lists them (pm_list_data.ts).

@HiltViewModel
class DirectViewModel @Inject constructor() : ViewModel() {
    /** "Find someone". */
    val finding = Finding()

    /** Leaves only what's unread, until Zulix is closed. Finding looks among all of them. */
    var isOnlyUnread by mutableStateOf(false)

    var isViewOpen by mutableStateOf(false)
}

@Composable
internal fun DirectTopBar(onBack: (() -> Unit)?, viewModel: DirectViewModel = hiltViewModel()) =
    FindTopBar(viewModel.finding, stringResource(R.string.direct_find), onBack, onView = { viewModel.isViewOpen = true })

/** Presence is only kept up to date while this list is showing. */
@Composable
internal fun DirectTab(
    state: HomeUiState,
    presence: Flow<Presence?>,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: DirectViewModel = hiltViewModel(),
) {
    val realm = state.realm
    val query = viewModel.finding.field.text.toString().trim()
    val isOnlyUnread = viewModel.isOnlyUnread && query.isEmpty()
    val rows = remember(state.direct, realm.users, query, isOnlyUnread) {
        when {
            query.isNotEmpty() -> state.direct.filter { realm.isFound(it.conversation as Conversation.Direct, query) }
            isOnlyUnread -> state.direct.filter { it.unread > 0 }
            else -> state.direct
        }
    }
    val people = remember(realm.users, realm.mutedUserIds, realm.recentDirect, query) {
        if (query.isEmpty()) emptyList() else realm.peopleToWriteTo(query)
    }
    val current = presence.collectAsStateWithLifecycle(null)
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { current.value?.of(it) } }
    val now by produceState(Instant.now()) {
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }
    val use24Hour = use24HourTime(realm.settings)
    val listState = rememberTabListState()
    val focusManager = LocalFocusManager.current
    val open = { conversation: Conversation ->
        focusManager.clearFocus()
        onNavigate(conversation.toScreen())
    }
    LaunchedEffect(viewModel, listState) {
        // Other text finds other people, the best from the top.
        snapshotFlow { viewModel.finding.field.text.toString() }.drop(1).collect { listState.scrollToItem(0) }
    }

    LazyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        item(key = "chips", contentType = "chips") {
            // Never without a height: the list would take the first row for its top, and show this above it, out of view.
            Box(Modifier.fillMaxWidth().heightIn(min = 4.dp).padding(horizontal = GroupMargin)) {
                if (isOnlyUnread) {
                    RemovableChip(
                        SetFilter(R.drawable.ic_symbol_mark_chat_unread, stringResource(R.string.recent_unread)) {
                            viewModel.isOnlyUnread = false
                        },
                    )
                }
            }
        }
        groupItems(
            rows,
            key = { it.conversation.key() },
            contentType = { "row" },
            modifier = { Modifier.animateItem() },
        ) { row, shapes ->
            val time = row.lastMessageAt?.let { recentTime(it, now, use24Hour) }
            DirectRow(row, realm, time, shapes, presenceOf) { open(row.conversation) }
        }
        if (people.isNotEmpty()) {
            item(key = "people", contentType = "heading") { GroupHeading(stringResource(R.string.direct_start), Modifier.animateItem()) }
            groupItems(people, key = { "person${it.id}" }, contentType = { "person" }, modifier = { Modifier.animateItem() }) {
                    person,
                    shapes,
                ->
                val conversation = Conversation.Direct.of(listOf(person.id), realm.selfUserId)
                PersonRow(conversation, realm, shapes, presenceOf) { open(conversation) }
            }
        }
        if (rows.isEmpty() && people.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                when {
                    query.isNotEmpty() -> NothingHere(R.drawable.ic_filter_alt, R.string.direct_none_found)
                    isOnlyUnread -> NothingHere(R.drawable.ic_symbol_done_all, R.string.direct_nothing_unread)
                    else -> NothingHere(R.drawable.ic_symbol_group, R.string.direct_empty)
                }
            }
        }
    }
    if (viewModel.isViewOpen) DirectViewSheet(viewModel, onOpenFeed = { onNavigate(Screen.Feed(Narrow.AllDirect)) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectViewSheet(viewModel: DirectViewModel, onOpenFeed: () -> Unit) {
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val reset = { viewModel.isOnlyUnread = false }
    ViewSheet({ viewModel.isViewOpen = false }, reset.takeIf { viewModel.isOnlyUnread }, sheet) {
        SwitchRow(R.string.recent_only_unread, viewModel.isOnlyUnread, { viewModel.isOnlyUnread = it })
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                scope.launch {
                    sheet.hide()
                    viewModel.isViewOpen = false
                    onOpenFeed()
                }
            }.heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.direct_message_feed), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            AppIcon(R.drawable.ic_symbol_chevron_right, size = 24.dp, tint = ZulixTheme.colors.textMuted)
        }
    }
}

/** A row in the group: a picture, then the lines beside it. */
@Composable
private fun PictureRow(
    conversation: Conversation.Direct,
    realm: RealmState,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    isDimmed: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val dimmed = if (isDimmed) Modifier.alpha(MUTED) else Modifier
    GroupRow(
        Modifier.heightIn(min = 64.dp),
        onClick = onClick,
        shapes = shapes,
        // More than Material's 10 above and below, for the height of its two-line rows with a picture this large.
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        lead = { Box(dimmed) { DirectAvatar(conversation, realm, 40, presenceOf, background = ZulixTheme.colors.card) } },
    ) { Box(dimmed) { content() } }
}

@Composable
private fun DirectRow(
    row: ConversationRow,
    realm: RealmState,
    time: String?,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    onClick: () -> Unit,
) {
    val colors = ZulixTheme.colors
    val conversation = row.conversation as Conversation.Direct
    val isUnread = row.unread > 0
    val isLarge = LocalDensity.current.fontScale > LARGE_FONT
    PictureRow(conversation, realm, shapes, presenceOf, isDimmed = row.isMuted, onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Names(conversation, realm, isUnread, row.isMuted, Modifier.weight(1f), maxLines = if (isLarge) 2 else 1)
                if (time != null && !isLarge) TimeText(time, isUnread)
            }
            // Large text leaves no room for it beside the names.
            if (time != null && isLarge) TimeText(time, isUnread, Modifier)
            Row(verticalAlignment = Alignment.CenterVertically) {
                InlineText(
                    row.lastMessage?.let { messagePreview(it, realm) }.orEmpty(),
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium.copy(color = colors.textMuted),
                )
                if (row.hasMention) {
                    AppIcon(
                        R.drawable.ic_symbol_alternate_email,
                        Modifier.padding(start = 8.dp),
                        18.dp,
                        colors.mentionMarker(),
                        stringResource(R.string.mentioned),
                    )
                }
                // 18.5sp, inside the preview's 20sp line, so it doesn't make the row taller.
                if (isUnread) UnreadCount(row.unread, colors.listBadge, Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Who it's with, cut short if need be, and right after them what never is: how many are in a group, a bot's or a muted person's icon. */
@Composable
private fun Names(
    conversation: Conversation.Direct,
    realm: RealmState,
    isUnread: Boolean,
    isMuted: Boolean,
    modifier: Modifier,
    maxLines: Int,
) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    val colors = ZulixTheme.colors
    val (name, statusEmoji) = conversationNameWithStatus(conversation, realm, oneToOneOnly = true)
    Text(
        name,
        Modifier.weight(1f, fill = false),
        color = if (isUnread) colors.text else colors.text.copy(alpha = 0.85f),
        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
        inlineContent = statusEmoji,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge,
    )
    val others = conversation.otherUserIds
    if (others.size > 1) GroupSize(others.size + 1)
    if (others.size == 1 && realm.users[others.single()]?.isBot == true) {
        AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), noteIconSize, colors.botIcon, stringResource(R.string.bot))
    }
    if (isMuted) {
        AppIcon(
            R.drawable.ic_symbol_notifications_off,
            Modifier.padding(start = 6.dp),
            noteIconSize,
            colors.textMuted,
            stringResource(R.string.muted),
        )
    }
}

@Composable
private fun GroupSize(people: Int) {
    val spoken = pluralStringResource(R.plurals.direct_people, people, people)
    Row(
        Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(2.dp),
        Alignment.CenterVertically,
    ) {
        AppIcon(R.drawable.ic_symbol_person, size = noteIconSize, tint = ZulixTheme.colors.textMuted)
        Text("$people", color = ZulixTheme.colors.textMuted, maxLines = 1, style = MaterialTheme.typography.bodySmall)
    }
}

/** Someone you have no conversation with yet. */
@Composable
private fun PersonRow(
    conversation: Conversation.Direct,
    realm: RealmState,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    onClick: () -> Unit,
) = PictureRow(conversation, realm, shapes, presenceOf, onClick = onClick) {
    Names(conversation, realm, isUnread = false, isMuted = false, Modifier.fillMaxWidth(), maxLines = 2)
}
