package dev.ondt.zulix.ui.home

import androidx.compose.foundation.background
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.MentionMark
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.ViewSheet
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.markSize
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.feed.rememberRealmOfRows
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject

// Every direct conversation, newest first, as the web app's left sidebar lists them (pm_list_data.ts).

@HiltViewModel
class DirectViewModel @Inject constructor() : ViewModel() {
    /** "Filter direct messages". */
    val finding = Finding()

    /** Leaves only what's unread, until Zulix is closed. Finding looks among all of them. */
    var isOnlyUnread by mutableStateOf(false)

    var isViewOpen by mutableStateOf(false)
}

@Composable
internal fun DirectTopBar(onBack: (() -> Unit)?, viewModel: DirectViewModel = hiltViewModel()) =
    FindTopBar(viewModel.finding, stringResource(R.string.direct_filter), onBack, onView = { viewModel.isViewOpen = true })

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
    val realmOfRows = rememberRealmOfRows(realm)
    val people = remember(realm.users, realm.mutedUserIds, realm.recentDirect, query) {
        if (query.isEmpty()) emptyList() else realm.peopleToWriteTo(query)
    }
    val current = presence.collectAsStateWithLifecycle(null)
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { current.value?.of(it) } }
    val now by rememberNow()
    val use24Hour = use24HourTime(realm.settings)
    val listState = rememberTabListState()
    val focusManager = LocalFocusManager.current
    val open = { conversation: Conversation ->
        focusManager.clearFocus()
        onNavigate(conversation.toScreen())
    }
    val held = rememberHeld()
    val reader = countReader()
    val hold = { conversation: Conversation -> held.value = HeldConversation(conversation, messageId = null) }
    LaunchedEffect(viewModel, listState) {
        // Other text finds other people, the best from the top.
        snapshotFlow { viewModel.finding.field.text.toString() }.drop(1).collect { listState.scrollToItem(0) }
    }

    SteadyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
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
            modifier = { animatedRow() },
        ) { next, shapes ->
            val row = rememberWhileSame(next) { it }
            val time = row.lastMessageAt?.let { recentTime(it, now, use24Hour) }
            DirectRow(
                row,
                realmOfRows,
                time,
                shapes,
                presenceOf,
                onHold = { hold(row.conversation) },
                onMarkRead = { reader.read(row.conversation) },
            ) { open(row.conversation) }
        }
        if (people.isNotEmpty()) {
            item(key = "people", contentType = "heading") { GroupHeading(stringResource(R.string.direct_start), animatedRow()) }
            groupItems(people, key = { "person${it.id}" }, contentType = { "person" }, modifier = { animatedRow() }) {
                    person,
                    shapes,
                ->
                val conversation = Conversation.Direct.of(listOf(person.id), realm.selfUserId)
                PersonRow(conversation, realmOfRows, shapes, presenceOf, onHold = { hold(conversation) }) { open(conversation) }
            }
        }
        if (rows.isEmpty() && people.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                when {
                    query.isNotEmpty() -> NothingHere(R.drawable.ic_symbol_filter_alt, R.string.direct_none_found)
                    isOnlyUnread -> NothingHere(R.drawable.ic_symbol_done_all, R.string.direct_nothing_unread)
                    else -> NothingHere(R.drawable.ic_symbol_group, R.string.direct_empty)
                }
            }
        }
    }
    SheetFor(held) { open, onDismiss -> ConversationSheet(open, realm, onNavigate, onDismiss) }
    if (viewModel.isViewOpen) DirectViewSheet(viewModel, onOpenFeed = { onNavigate(Screen.Feed(Narrow.AllDirect)) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectViewSheet(viewModel: DirectViewModel, onOpenFeed: () -> Unit) {
    val sheet = rememberHalfSheetState()
    val scope = rememberCoroutineScope()
    val reset = { viewModel.isOnlyUnread = false }
    ViewSheet({ viewModel.isViewOpen = false }, reset.takeIf { viewModel.isOnlyUnread }, sheet) {
        PlainSwitch(stringResource(R.string.recent_only_unread), viewModel.isOnlyUnread, { viewModel.isOnlyUnread = it })
        PlainRow(
            stringResource(R.string.direct_message_feed),
            {
                scope.launch {
                    sheet.hide()
                    viewModel.isViewOpen = false
                    onOpenFeed()
                }
            },
            end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
        )
    }
}

/** A row in the group: a picture, then the lines beside it. One that [isUnread] and not muted has the background of unread topics. */
@Composable
private fun PictureRow(
    conversation: Conversation.Direct,
    realm: RealmState,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    isMuted: Boolean = false,
    isUnread: Boolean = false,
    modifier: Modifier = Modifier,
    onHold: () -> Unit,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) = MutedRow(isMuted) {
    val haptics = LocalHapticFeedback.current
    val container = rowContainer(isUnread)
    GroupRow(
        modifier.heightIn(min = 64.dp),
        onClick = onClick,
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onHold()
        },
        onLongClickLabel = stringResource(conversation.menuLabel),
        shapes = shapes,
        container = container,
        // More than Material's 10 above and below, for the height of its two-line rows with a picture this large.
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = ListItemDefaults.verticalAlignment(),
        lead = { DirectAvatar(conversation, realm, 40, presenceOf, container) },
        content = content,
    )
}

/** It's as tall once it's read. */
@Composable
private fun DirectRow(
    row: ConversationRow,
    realm: RealmState,
    time: String?,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    onHold: () -> Unit,
    onMarkRead: () -> Unit,
    onClick: () -> Unit,
) {
    val conversation = row.conversation as Conversation.Direct
    val isUnread = row.unread > 0
    val isLarge = isLargeFont()
    val markRead = Modifier.markReadAction(onMarkRead.takeIf { isUnread })
    PictureRow(conversation, realm, shapes, presenceOf, row.isMuted, isUnread, markRead, onHold, onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Names(conversation, realm, isUnread, row.isMuted, Modifier.weight(1f), maxLines = if (isLarge) 2 else 1, isSteady = true)
                if (time != null && !isLarge) TimeText(time, isUnread)
            }
            // Large text leaves no room for it beside the names.
            if (time != null && isLarge) TimeText(time, isUnread, Modifier)
            // With small text the @ is taller than the line. Its room stays when it goes.
            Row(Modifier.heightIn(min = markSize), verticalAlignment = Alignment.CenterVertically) {
                InlineText(
                    row.lastMessage?.let { messagePreview(it, realm) }.orEmpty(),
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium.copy(color = rowDetailsColor),
                )
                if (row.hasMention) MentionMark(Modifier.padding(start = 8.dp))
                // 18.5sp, inside the preview's 20sp line, so it doesn't make the row taller.
                if (isUnread) {
                    UnreadCount(
                        row.unread,
                        Modifier.padding(start = 8.dp),
                        rowContainer(isUnread),
                        onMarkRead = onMarkRead,
                        onHold = onHold,
                    )
                }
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
    /** Whether it's as tall in bold and not. */
    isSteady: Boolean = false,
) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    val (name, statusEmoji) = directNameWithStatus(conversation, realm)
    val isBold = isUnread && !isMuted
    val text = @Composable { weight: FontWeight, textModifier: Modifier ->
        Text(
            name,
            textModifier,
            fontWeight = weight,
            inlineContent = statusEmoji,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    Box(Modifier.weight(1f, fill = false)) {
        // Bold may take a line more, so its room is there also without it.
        if (isSteady && !isBold && maxLines > 1) text(FontWeight.Bold, Modifier.alpha(0f).clearAndSetSemantics {})
        text(if (isBold) FontWeight.Bold else FontWeight.Normal, Modifier)
    }
    val others = conversation.otherUserIds
    if (others.size > 1) GroupSize(others.size + 1)
    if (others.size == 1 && realm.users[others.single()]?.isBot == true) {
        val tint = if (isMuted) rowDetailsColor else ZulixTheme.colors.botIcon
        AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), markSize, tint, stringResource(R.string.bot))
    }
    if (isMuted) {
        // The web app's icon for muting a person, not the bell of topics.
        Mark(R.drawable.ic_symbol_visibility_off, R.string.muted, Modifier.padding(start = 6.dp))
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
        AppIcon(
            R.drawable.ic_symbol_person,
            size = with(LocalDensity.current) { 16.sp.toDp() },
            tint = rowDetailsColor,
        )
        Text("$people", color = rowDetailsColor, maxLines = 1, style = MaterialTheme.typography.bodySmall)
    }
}

/** Someone you have no conversation with yet. */
@Composable
private fun PersonRow(
    conversation: Conversation.Direct,
    realm: RealmState,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    onHold: () -> Unit,
    onClick: () -> Unit,
) = PictureRow(conversation, realm, shapes, presenceOf, onHold = onHold, onClick = onClick) {
    Names(conversation, realm, isUnread = false, isMuted = false, Modifier.fillMaxWidth(), maxLines = 2)
}
