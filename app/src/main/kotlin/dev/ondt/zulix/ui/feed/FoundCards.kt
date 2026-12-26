package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.excerpt
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.session.FeedState
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.WithDeactivation
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.home.menuLabel
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.use24HourTime
import java.time.Instant
import java.time.LocalDate

/** What a search found in one conversation. */
internal class FoundCard(
    /** Never changes while the card shows. */
    val id: Long,
    val conversation: Conversation,
    /** Newest first. */
    val shown: List<Message>,
    /** How many more are loaded. */
    val hidden: Int,
    /** You asked for all of them. */
    val hasGrown: Boolean,
)

/**
 * Sorts what a search found into cards. A card never moves or goes away once it shows: older pages add
 * matches to those there are and new cards below them, and what's written meanwhile comes above.
 */
internal class FoundCardsViewModel : ViewModel() {
    private class Place(val id: Long) {
        /** The oldest message shown, once there are [FIRST] of them. */
        var oldest: Long? = null
        var isExpanded = false
    }

    private val places = HashMap<Conversation, Place>()
    private var order: List<Conversation> = emptyList()
    private var newest = 0L

    /** Grows when a card is expanded, for [cards] to be called again. */
    var changes by mutableIntStateOf(0)
        private set

    fun expand(conversation: Conversation) {
        places[conversation]?.isExpanded = true
        changes++
    }

    /** [messages] are oldest first. The card with the message [openAt] shows all down to it. */
    fun cards(messages: List<Message>, openAt: Long?, showsAll: Boolean): List<FoundCard> {
        val found = messages.groupBy { it.conversation }
        val (above, below) = found.keys.filter { it !in places }.sortedByDescending { found.getValue(it).last().id }
            .partition { places.isNotEmpty() && found.getValue(it).last().id > newest }
        for (conversation in above + below) places[conversation] = Place(found.getValue(conversation).last().id)
        order = above + order + below
        newest = maxOf(newest, messages.lastOrNull()?.id ?: 0)
        return order.mapNotNull { conversation ->
            val all = found[conversation]?.asReversed() ?: return@mapNotNull null
            val place = places.getValue(conversation)
            if (place.oldest == null && all.size >= FIRST) {
                place.oldest = minOf(all[FIRST - 1].id, openAt?.takeIf { id -> all.any { it.id == id } } ?: Long.MAX_VALUE)
            }
            val oldest = place.oldest
            val shown = if (showsAll || place.isExpanded || oldest == null) all else all.takeWhile { it.id >= oldest }
            FoundCard(place.id, conversation, shown, all.size - shown.size, place.isExpanded)
        }
    }

    private companion object {
        /** How many matches of a conversation show at first. */
        const val FIRST = 2
    }
}

/** One line of a card, which are the items of the list: a card may have hundreds of messages. */
private sealed interface CardRow {
    val card: FoundCard
    val key: String

    /** Whether the card ends with it. */
    val isLast: Boolean get() = true

    data class Header(override val card: FoundCard) : CardRow {
        override val key get() = "h${card.id}"
        override val isLast get() = false
    }
    data class Match(override val card: FoundCard, val message: Message, override val isLast: Boolean) : CardRow {
        override val key get() = "m${message.id}"
    }

    /** Shows the matches loaded already. */
    data class More(override val card: FoundCard) : CardRow {
        override val key get() = "e${card.id}"
    }

    /** The server may have more of them, which come faster in a search of their own. */
    data class SearchHere(override val card: FoundCard) : CardRow {
        override val key get() = "s${card.id}"
    }
}

private fun FoundCard.rows(isAllLoaded: Boolean, isOnly: Boolean): List<CardRow> {
    val button = when {
        hidden > 0 -> CardRow.More(this)

        // Where only a few matches show, that's likely all there is.
        hasGrown && !isOnly && !isAllLoaded -> CardRow.SearchHere(this)

        else -> null
    }
    val matches = shown.mapIndexed { index, message -> CardRow.Match(this, message, isLast = button == null && index == shown.lastIndex) }
    return listOf(CardRow.Header(this)) + matches + listOfNotNull(button)
}

/** What a search found as a card for each conversation, the one with the newest match on top. */
@Composable
internal fun FoundCards(
    narrow: Narrow,
    state: FeedUiState,
    found: FoundFeed,
    actions: FeedActions,
    onLongPress: (Message) -> Unit,
    onOpen: (Conversation, messageId: Long) -> Unit,
    /** Less while the text box opens. */
    bottomPadding: () -> Dp,
    model: FoundCardsViewModel = viewModel { FoundCardsViewModel() },
) {
    val feed = state.feed
    val realm = state.realm
    val messages = remember(state.items) { state.items.mapNotNull { (it as? FeedItem.Posted)?.message }.asReversed() }
    var isThere by remember { mutableStateOf(found.leftAt == null) }
    if (!isThere) {
        val oldest = messages.lastOrNull()?.id
        if (oldest == null || oldest <= found.leftAt!! || feed.hasOldest || feed.error != null) {
            isThere = true
        } else {
            LaunchedEffect(oldest, feed.isLoadingOlder) { if (!feed.isLoadingOlder) actions.loadOlder() }
            return FoundLoading()
        }
    }
    // In a search of one conversation there are no others to leave room for.
    val isOnly = remember(narrow, realm.selfUserId) { narrow.isOneConversation(realm.selfUserId) }
    val changes = model.changes
    val isAllLoaded = feed.hasOldest && feed.hasNewest
    val rows = remember(messages, isAllLoaded, isOnly, changes) {
        model.cards(messages, feed.initialAnchor ?: found.leftAt, isOnly).flatMap { it.rows(isAllLoaded, isOnly) }
    }
    val opening = remember {
        feed.initialAnchor?.let { anchor -> rows.indexOfFirst { it is CardRow.Match && it.message.id == anchor } }?.coerceAtLeast(0) ?: 0
    }
    val list = rememberLazyListState(opening)
    StayOnTop(list, rows.firstOrNull()?.key, feed.hasNewest)
    // It stays when the typing ends, by scrolling too, or the results would move up.
    val hasHeading = rememberSaveable { !found.isReading }
    val shownRows by rememberUpdatedState(rows)
    LaunchedEffect(list, found) {
        found.onPlace {
            if (list.canScrollBackward) {
                val keys = list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
                shownRows.firstNotNullOfOrNull { row -> (row as? CardRow.Match)?.message?.id?.takeIf { row.key in keys } }
            } else {
                null
            }
        }
    }
    val width = with(LocalDensity.current) { "${LocalWindowInfo.current.containerSize.width} $density $fontScale" }
    val saved = FeedPlace.remember(list)
    // Before the first layout, so that the list never shows anywhere else first.
    val place = remember(saved, width) {
        val before = if (hasHeading) 1 else 0
        saved.apply {
            find(
                width,
                feed.hasNewest,
                indexOf = { key -> rows.indexOfFirst { it.key == key }.let { if (it < 0) it else it + before } },
                open = { list.requestScrollToItem(opening + before) },
            )
        }
    }
    val scope = rememberCoroutineScope()
    val isSubscribed = narrow.channelId?.let { it in realm.channels } == true
    val pages = rememberPages(list, rows.size, feed, isSubscribed, actions)
    val now = remember(messages) { Instant.now() }
    val use24Hour = use24HourTime(realm.settings)
    LazyColumn(
        Modifier.fillMaxSize().onGloballyPositioned { place.onLaidOut(scope) },
        list,
        remember(bottomPadding) { MovingPadding(0.dp, bottomPadding) },
    ) {
        if (hasHeading) item(key = "messages") { GroupHeading(stringResource(R.string.search_found_messages)) }
        items(rows, key = { it.key }, contentType = { it::class }) { row ->
            CardPart(isFirst = row is CardRow.Header, isLast = row.isLast) {
                when (row) {
                    is CardRow.Header -> {
                        val match = row.card.shown.first()
                        CardHeader(
                            row.card.conversation,
                            realm,
                            feed.topicMatches[match.id].orEmpty(),
                            onHold = { actions.onHoldBar(row.card.conversation, match.id) },
                        ) {
                            onOpen(row.card.conversation, match.id)
                        }
                    }

                    is CardRow.Match -> MatchRow(
                        row.message,
                        row.message === row.card.shown.first(),
                        realm,
                        now,
                        use24Hour,
                        onLongPress = { onLongPress(row.message) },
                        onClick = { onOpen(row.message.conversation, row.message.id) },
                    )

                    is CardRow.More -> CardButton(
                        // The number is only told when the server has no more either.
                        if (isAllLoaded) {
                            stringResource(R.string.search_show_more, row.card.hidden)
                        } else {
                            stringResource(R.string.search_show_more_unknown)
                        },
                    ) { model.expand(row.card.conversation) }

                    is CardRow.SearchHere -> CardButton(stringResource(R.string.search_all_here)) {
                        found.onSearchIn(row.card.conversation)
                    }
                }
            }
        }
        val error = feed.error
        if (feed.isLoadingOlder || feed.isCheckingOlder) {
            item(key = "older") { LoadingMore(R.string.loading_older) }
        } else if (error != null && !feed.isErrorNewer && !feed.hasOldest) {
            item(key = "older") { PagingFailed(R.string.older_failed, error, actions.loadOlder) }
        } else if (pages.waits) {
            item(key = "older") {
                Box(Modifier.fillMaxWidth(), Alignment.Center) {
                    TextAction(stringResource(R.string.search_load_older), pages::goOn)
                }
            }
        } else if (feed.hasOldest && rows.isNotEmpty()) {
            item(key = "oldest") { OldestNote(narrow, realm, found.onSearch) }
        }
    }
}

private fun Narrow.isOneConversation(selfUserId: Int): Boolean {
    val wanted = toSearch(selfUserId).terms.filter { !it.isNegated }.map { it.operator }
    return "dm" in wanted || "with" in wanted || ("channel" in wanted && "topic" in wanted)
}

/** At the very top, a card that comes above shows. Anywhere else the list stays where it is. */
@Composable
private fun StayOnTop(list: LazyListState, first: String?, hasNewest: Boolean) {
    var last by remember { mutableStateOf(first) }
    SideEffect {
        if (first == last) return@SideEffect
        val isAtTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
        if (last != null && hasNewest && isAtTop) list.requestScrollToItem(0)
        last = first
    }
}

/** Loads more as you near the ends. */
private class Pages(private val loadOlder: () -> Unit) {
    /** How many pages in a row added nothing to see, as they were all of conversations with a card. */
    var fruitless by mutableIntStateOf(0)
    var rowCount = 0

    /** Loading went on for long enough, and now waits for you. */
    val waits get() = fruitless >= MOST_FRUITLESS

    fun goOn() {
        fruitless = 0
        loadOlder()
    }

    companion object {
        const val MOST_FRUITLESS = 3
    }
}

@Composable
private fun rememberPages(list: LazyListState, rowCount: Int, feed: FeedState, isSubscribed: Boolean, actions: FeedActions): Pages {
    val pages = remember(actions) { Pages(actions.loadOlder) }
    val isNearEnd by remember(list) {
        derivedStateOf {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last != null && last.index >= info.totalItemsCount - NEAR
        }
    }
    val isNearTop by remember(list) { derivedStateOf { list.firstVisibleItemIndex < NEAR } }
    val oldest = feed.messages.firstOrNull()?.id
    LaunchedEffect(isNearEnd, oldest, feed.hasOldest, feed.isLoadingOlder, feed.error) {
        if (!isNearEnd || feed.hasOldest || feed.isLoadingOlder || feed.isLoadingNewer || feed.error != null) return@LaunchedEffect
        pages.fruitless = if (rowCount == pages.rowCount) pages.fruitless + 1 else 0
        pages.rowCount = rowCount
        if (!pages.waits) actions.loadOlder()
    }
    val newest = feed.messages.lastOrNull()?.id
    // Once you subscribe to the channel, there's one more look, as in the joined feed.
    LaunchedEffect(isNearTop, newest, feed.hasNewest, feed.isLoadingOlder, feed.isLoadingNewer, feed.error, isSubscribed) {
        if (isNearTop && !feed.hasNewest && !feed.isLoadingNewer && !feed.isLoadingOlder && feed.error == null) actions.loadNewer()
    }
    return pages
}

/** How many rows from an end the next page is loaded. */
private const val NEAR = 6

private val CardPadding = 16.dp
private val PictureSize = 24.dp
private val PictureGap = 10.dp

/** A card is as wide as a group of rows elsewhere and as round, but each of its lines is an item of the list. */
@Composable
private fun CardPart(isFirst: Boolean, isLast: Boolean, content: @Composable () -> Unit) {
    val round = MaterialTheme.shapes.large
    val none = CornerSize(0.dp)
    val shape = when {
        isFirst && isLast -> round
        isFirst -> round.copy(bottomStart = none, bottomEnd = none)
        isLast -> round.copy(topStart = none, topEnd = none)
        else -> RectangleShape
    }
    Box(
        Modifier.padding(start = GroupMargin, end = GroupMargin, bottom = if (isLast) GroupMargin else 0.dp)
            .fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }
}

@Composable
private fun CardHeader(conversation: Conversation, realm: RealmState, matches: List<IntRange>, onHold: () -> Unit, onClick: () -> Unit) =
    Box(
        Modifier.fillMaxWidth()
            .holdable(stringResource(conversation.menuLabel), onHold, stringResource(R.string.search_open_result), Role.Button, onClick)
            .semantics(mergeDescendants = true) { heading() }
            .heightIn(min = 40.dp).padding(start = CardPadding, end = CardPadding, top = 10.dp, bottom = 5.dp),
        Alignment.CenterStart,
    ) {
        CompositionLocalProvider(LocalContentColor provides ZulixTheme.colors.textStrong) {
            ConversationLine(conversation, realm, matches = matches)
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MatchRow(
    message: Message,
    isFirst: Boolean,
    realm: RealmState,
    now: Instant,
    use24Hour: Boolean,
    onLongPress: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isLarge = isLargeFont()
    val isMuted = message.senderId in realm.mutedUserIds
    val style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface)
    val hidden = stringResource(R.string.muted_message)
    val text = remember(message, isMuted, hidden) {
        if (isMuted) {
            listOf(Inline.Text(hidden))
        } else {
            val name = Inline.Styled(Inline.Style.BOLD, listOf(Inline.Text(message.senderName)))
            listOf(name, Inline.Text(" ")) + message.content.excerpt(BEFORE)
        }
    }
    val time = @Composable {
        Text(
            matchTime(message.sentAt, now, use24Hour),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = style.lineHeight),
        )
    }
    Column(
        Modifier.combinedClickable(
            onClickLabel = stringResource(R.string.search_open_result),
            onLongClickLabel = stringResource(R.string.message_menu),
            onLongClick = onLongPress,
            onClick = onClick,
        ).padding(horizontal = CardPadding),
    ) {
        if (!isFirst) HorizontalDivider()
        Row(
            Modifier.heightIn(min = 48.dp).wrapContentHeight().padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(PictureGap),
        ) {
            val sender = if (isMuted) null else realm.users[message.senderId]
            WithDeactivation(sender, colors.surfaceContainer) { Avatar(sender?.avatarUrl?.let { absoluteUrl(it) }, PictureSize) }
            Column(Modifier.weight(1f)) {
                InlineText(text, style = style, maxLines = if (isLarge) 4 else 2, overflow = TextOverflow.Ellipsis)
                if (isLarge) time()
            }
            if (!isLarge) time()
        }
    }
}

/** How many characters before the first match an excerpt starts: it's in the first two lines, also after a long name. */
private const val BEFORE = 28

/** "16:40" today, then "Yesterday", the weekday and the date. */
@Composable
private fun matchTime(sentAt: Instant, now: Instant, use24Hour: Boolean): String {
    val today: LocalDate = Times.day(now)
    return if (Times.day(sentAt) == today.minusDays(1)) stringResource(R.string.yesterday) else Times.listStamp(sentAt, use24Hour, today)
}

@Composable
private fun CardButton(text: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = CardPadding),
) {
    HorizontalDivider()
    Text(
        text,
        Modifier.heightIn(min = 47.dp).wrapContentHeight().padding(start = PictureSize + PictureGap),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
    )
}
