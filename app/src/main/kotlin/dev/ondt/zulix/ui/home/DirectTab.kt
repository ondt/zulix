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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.collectWhileShown
import dev.ondt.zulix.ui.components.AppFilterChip
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.ChoiceMenu
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.markSize
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.components.rowIconColor
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.feed.rememberRealmOfRows
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.notices.noticeItem
import dev.ondt.zulix.ui.notices.rememberArriving
import dev.ondt.zulix.ui.notices.rememberNotice
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

// Every direct conversation, newest first, as the web app's left sidebar lists them (pm_list_data.ts).

@HiltViewModel
class DirectViewModel @Inject constructor(shown: ShownLogin, private val settings: TabFilterSettings) : ViewModel() {
    private val account = shown.get().account

    val filter = ListFilter()

    /** Null for a moment at startup. */
    val filters: StateFlow<DirectFilters?> = settings.direct(account, viewModelScope)

    val staying = StayingRows<Conversation>()

    /** Goes up whenever the list is opened anew. */
    var visit by mutableIntStateOf(0)
        private set

    /** The list was left for another tab, rather than for something opened from it. */
    fun onLeft() {
        visit++
    }

    fun change(change: (DirectFilters) -> DirectFilters) = settings.changeDirect(account, change)

    fun resetFilters() {
        filter.field.clearText()
        change { DirectFilters() }
    }
}

@Composable
internal fun DirectTopBar(onBack: (() -> Unit)?, onNavigate: (Screen) -> Unit, viewModel: DirectViewModel = hiltViewModel()) {
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    FilterTopBar(
        viewModel.filter,
        stringResource(HomeView.DIRECT.title),
        stringResource(R.string.direct_filter),
        (filters?.count ?: 0) + if (viewModel.filter.text.isEmpty()) 0 else 1,
        onBack,
        onView = null,
    ) {
        AppIconButton(
            R.drawable.ic_symbol_format_align_left,
            stringResource(R.string.direct_message_feed),
            { onNavigate(Screen.Feed(Narrow.AllDirect)) },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Presence is only kept up to date while this list is showing. */
@Composable
internal fun DirectTab(
    state: HomeUiState,
    presence: StateFlow<Presence?>,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    viewModel: DirectViewModel = hiltViewModel(),
) {
    val filters = viewModel.filters.collectAsStateWithLifecycle().value ?: return
    val realm = state.realm
    val filter = viewModel.filter
    val query = filter.text
    val visit = viewModel.visit
    val (rows, leftOut) = remember(state.direct, realm.users, query, filters, visit) {
        viewModel.staying.begin(Triple(filters, query, visit))
        realm.narrowed(state.direct, filters, query, viewModel.staying)
    }
    val realmOfRows = rememberRealmOfRows(realm)
    val people = remember(realm.users, realm.mutedUserIds, realm.recentDirect, query) {
        if (query.isEmpty()) emptyList() else realm.peopleToWriteTo(query)
    }
    val current = presence.collectWhileShown()
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { current.value?.of(it) } }
    val now by rememberNow()
    val use24Hour = use24HourTime(realm.settings)
    val listState = rememberTabListState()
    val focusManager = LocalFocusManager.current
    val open = { conversation: Conversation ->
        focusManager.clearFocus()
        onNavigate(conversation.toScreen(isFromList = true))
    }
    val held = rememberHeld()
    val reader = countReader()
    val news = remember(viewModel) { NewDirect() }
    LaunchedEffect(news, state.direct) { news.update(state.direct) }
    val hold = { conversation: Conversation -> held.value = HeldConversation(conversation, messageId = null) }
    WhenTabIsLeft(viewModel::onLeft)

    @Composable
    fun Found(next: ConversationRow, shapes: ListItemShapes) {
        val row = rememberWhileSame(next) { it }
        val time = row.lastMessageAt?.let { recentTime(it, now, use24Hour) }
        HighlightedRow(row.conversation, news, shapes) {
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
    }

    val arriving = rememberArriving(rememberNotice(HomeView.DIRECT))
    // Not read in the list below, which is only made again when what it captures changes.
    val shownNotice = arriving.shown
    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        DirectFilterStrip(filters, viewModel)
        FilteredColumn(
            filters to query,
            filter,
            // Above the keyboard, so that every match can be scrolled into view.
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            PaddingValues(top = 4.dp, bottom = listPadding.calculateBottomPadding()),
            arriving.isStill,
        ) {
            if (query.isEmpty()) noticeItem(shownNotice)
            if (rows.isEmpty()) {
                emptyItem(isAtTop = state.direct.isNotEmpty() || query.isNotEmpty()) {
                    when {
                        state.direct.isEmpty() && query.isEmpty() -> EmptyMessage(
                            R.drawable.ic_symbol_group,
                            stringResource(R.string.direct_empty),
                        )

                        else -> NoMatches(nothingText(filters, query))
                    }
                }
            }
            groupItems(rows, key = { "c" + it.conversation.key() }, contentType = { "row" }, modifier = { animatedRow() }) { row, shapes ->
                Found(row, shapes)
            }
            if (leftOut.isNotEmpty()) {
                item(key = "left out", contentType = "heading") {
                    GroupHeading(stringResource(R.string.left_out_by_filters, leftOut.size), animatedRow())
                }
                groupItems(leftOut, key = { "c" + it.conversation.key() }, contentType = { "row" }, modifier = { animatedRow() }) {
                        row,
                        shapes,
                    ->
                    Found(row, shapes)
                }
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
        }
    }
    SheetFor(held) { open, onDismiss -> ConversationSheet(open, realm, onNavigate, onDismiss) }
}

/** Says that the filters or the typed text leave no conversation. */
@Composable
private fun nothingText(filters: DirectFilters, query: String): String = when {
    query.isNotEmpty() -> stringResource(R.string.no_matches)
    filters == DirectFilters(unread = true) -> stringResource(R.string.direct_nothing_unread)
    else -> stringResource(R.string.filters_nothing)
}

@Composable
private fun DirectFilterStrip(filters: DirectFilters, viewModel: DirectViewModel) {
    val unread = stringResource(R.string.recent_unread)
    val mentions = stringResource(R.string.mentions)
    val kind = stringResource(filters.kind.label)
    val set = listOfNotNull(
        viewModel.filter.typed(),
        SetFilter(R.drawable.ic_symbol_mark_chat_unread, unread) { viewModel.change { it.copy(unread = false) } }
            .takeIf { filters.unread },
        SetFilter(R.drawable.ic_symbol_alternate_email, mentions) { viewModel.change { it.copy(mentions = false) } }
            .takeIf { filters.mentions },
        SetFilter(filters.kind.icon, kind) { viewModel.change { it.copy(kind = DirectKind.ANY) } }
            .takeIf { filters.kind != DirectKind.ANY },
    )
    val choices = listOf<@Composable () -> Unit>(
        {
            AppFilterChip(
                unread,
                filters.unread,
                { viewModel.change { it.copy(unread = !it.unread) } },
                icon = R.drawable.ic_symbol_mark_chat_unread,
            )
        },
        {
            AppFilterChip(
                mentions,
                filters.mentions,
                { viewModel.change { it.copy(mentions = !it.mentions) } },
                icon = R.drawable.ic_symbol_alternate_email,
            )
        },
        { KindChip(filters.kind) { chosen -> viewModel.change { it.copy(kind = chosen) } } },
    )
    FilterStrip(viewModel.filter, set, viewModel::resetFilters, choices)
}

/** Without an icon, so that Reset still fits beside it whatever is chosen, and the list below stays where it is. */
@Composable
private fun KindChip(kind: DirectKind, onChoose: (DirectKind) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    AppFilterChip(
        stringResource(if (kind == DirectKind.ANY) R.string.direct_kind else kind.label),
        kind != DirectKind.ANY,
        { isOpen = true },
        opensMore = true,
    )
    ChoiceMenu(isOpen, { isOpen = false }, DirectKind.entries.map { it to stringResource(it.label) }, kind, onChoose)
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
    val container = rowContainer(isUnread)
    GroupRow(
        modifier.heightIn(min = 64.dp),
        onClick = onClick,
        onLongClick = onHold,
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
                // 18.5sp, inside the preview's 20sp line, so it doesn't make the row taller.
                if (isUnread) {
                    MentionAndCount(row.hasMention, Modifier.padding(start = 8.dp)) {
                        UnreadCount(row.unread, background = rowContainer(isUnread), isMuted = it, onMarkRead = onMarkRead, onHold = onHold)
                    }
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
        val tint = if (isMuted) rowIconColor else ZulixTheme.colors.botIcon
        BotMark(tint)
    }
    if (isMuted) {
        // The web app's icon for muting a person, not the bell of topics.
        Mark(R.drawable.ic_symbol_visibility_off, R.string.muted, Modifier.padding(start = 6.dp))
    }
}

/** How many people are in a group, you included, after their names. */
@Composable
internal fun GroupSize(people: Int) {
    val spoken = pluralStringResource(R.plurals.direct_people, people, people)
    Row(
        Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(2.dp),
        Alignment.CenterVertically,
    ) {
        AppIcon(
            R.drawable.ic_symbol_person,
            size = with(LocalDensity.current) { 16.sp.toDp() },
            tint = rowIconColor,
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
