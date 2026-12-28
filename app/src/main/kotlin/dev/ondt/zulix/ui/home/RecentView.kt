package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.LeftOut
import dev.ondt.zulix.core.recent.MAX_AVATARS
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.recent.participants
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.store.OlderLoad
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.collectWhileShown
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PresenceDot
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.TapTarget
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.asPress
import dev.ondt.zulix.ui.components.avatarShape
import dev.ondt.zulix.ui.components.description
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.isInMutedRow
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.itemBelowEmpty
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.quietTaps
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rememberVibrating
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.components.rowIconColor
import dev.ondt.zulix.ui.components.rowNameColor
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.tapRipple
import dev.ondt.zulix.ui.components.timeColor
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.feed.PagingFailed
import dev.ondt.zulix.ui.feed.QuietLine
import dev.ondt.zulix.ui.feed.rememberRealmOfRows
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.notices.noticeItem
import dev.ondt.zulix.ui.notices.rememberArriving
import dev.ondt.zulix.ui.notices.rememberNotice
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

// The web app's recent conversations view (recent_view_ui.ts and its templates), on a phone, in
// Material: the same data, filters and sorts, each row on two lines instead of the table's one. The
// bar above the list and the filters are in RecentBar.kt, the sheet with the choices in
// RecentViewSheet.kt.

// region List

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentList(
    listPadding: PaddingValues,
    snackbar: SnackbarHostState,
    onNavigate: (Screen) -> Unit,
    viewModel: RecentViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    val menuFor = remember { mutableStateOf<Conversation?>(null) }
    val sheet = rememberHalfSheetState()
    val place = LocalPlace.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            place?.untilShown()
            // The menu stays open after a choice, and would cover the snackbar.
            launch {
                sheet.hide()
                menuFor.value = null
            }
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
    val reader = countReader()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ui = state ?: return KeepSplashScreen()
    val realm = rememberRealmOfRows(ui.realm)
    val now by rememberNow()
    // Presence is only asked for while direct messages are shown.
    val hasDirect = ui.filters.includeDms || ui.leftOut.any { it.reason == LeftOut.DIRECT }
    val presence = if (hasDirect) viewModel.presence.collectWhileShown() else null
    // Read only by the dots, not by each row.
    val presenceOf: (User) -> PresenceStatus? = remember(presence) { { presence?.value?.of(it) } }
    val use24Hour = use24HourTime(ui.realm.settings)
    val focusManager = LocalFocusManager.current
    val listState = rememberTabListState()
    val filter = viewModel.filter
    WhenTabIsLeft(viewModel::onLeft)

    @Composable
    fun LazyItemScope.Found(next: RecentConversation, index: Int, count: Int, leftOut: LeftOut? = null) {
        val row = rememberWhileSame(next) { it }
        RecentRow(
            row, realm, recentTime(row.lastMessage.sentAt, now, use24Hour), leftOut,
            animatedRow().padding(
                start = GroupMargin,
                end = GroupMargin,
                bottom = if (index == count - 1) GroupMargin else ListItemDefaults.SegmentedGap,
            ),
            groupShapes(index, count),
            presenceOf,
            onClick = {
                focusManager.clearFocus()
                onNavigate(row.conversation.toScreen(isFromList = true))
            },
            onNewest = {
                focusManager.clearFocus()
                onNavigate(row.conversation.toScreen().copy(opensAtNewest = true))
            },
            onMarkRead = { reader.read(row.conversation) },
            onMenu = { menuFor.value = row.conversation },
        )
    }

    if (ui.isLoading && !ui.hasAny) {
        LoadingSpinner(Modifier.fillMaxSize().padding(32.dp), isSlow = true)
        return
    }
    StartContentShown()

    val arriving = rememberArriving(rememberNotice(HomeView.RECENT))
    // Not read in the list below, which is only made again when what it captures changes.
    val shownNotice = arriving.shown
    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        RecentFilterStrip(ui, viewModel)
        // Above the keyboard, so that every match can be scrolled into view.
        FilteredColumn(
            Triple(ui.query, ui.filters, ui.sort),
            filter,
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            PaddingValues(top = 4.dp, bottom = listPadding.calculateBottomPadding()),
            arriving.isStill,
        ) {
            if (ui.query.isEmpty()) noticeItem(shownNotice)
            // While something is typed, what it finds of this is listed below.
            val hidden = when {
                ui.query.isNotEmpty() || ui.hiddenByView.isEmpty() -> null
                LeftOut.MUTED !in ui.hiddenByView -> R.string.recent_hides_direct
                LeftOut.DIRECT !in ui.hiddenByView -> R.string.hides_muted
                else -> R.string.recent_hides_both
            }
            val onView = { viewModel.isViewOpen = true }
            if (ui.rows.isEmpty()) {
                emptyItem(isAtTop = ui.hasAny) {
                    if (ui.hasAny) {
                        NoMatchesInView(nothingText(ui), hidden, onView)
                    } else {
                        EmptyMessage(
                            R.drawable.ic_symbol_schedule,
                            stringResource(R.string.recent_empty),
                        )
                    }
                }
            }
            itemsIndexed(ui.rows, key = { _, row -> "c" + row.conversation.key() }, contentType = { _, _ -> "row" }) { index, row ->
                Found(row, index, ui.rows.size)
            }
            for ((isByView, leftOut) in ui.leftOut.groupBy { it.reason.isByView }.toSortedMap()) {
                item(key = "left out $isByView", contentType = "left out") {
                    val heading = if (isByView) R.string.left_out_by_view else R.string.left_out_by_filters
                    GroupHeading(stringResource(heading, leftOut.size), animatedRow())
                }
                itemsIndexed(leftOut, key = { _, it -> "c" + it.row.conversation.key() }, contentType = { _, _ -> "row" }) { index, it ->
                    Found(it.row, index, leftOut.size, it.reason)
                }
            }
            // Those here are only the ones with saved messages.
            if (ui.query.length >= TOPIC_SEARCH_MIN) {
                val screen = Screen.AllTopics(ui.query)
                groupItems(listOf(screen), { "all topics" }, { "go on" }, { animatedRow() }) { _, shapes ->
                    GoOnRow(screen, ui.query, shapes) {
                        focusManager.clearFocus()
                        onNavigate(screen)
                    }
                }
            }
            if (hidden != null && ui.rows.isNotEmpty()) {
                item(key = "hidden", contentType = "hidden") { HiddenByView(stringResource(hidden), onView, animatedRow()) }
            }
            if (ui.hasOlder) itemBelowEmpty(key = "older") { OlderConversations(viewModel, animatedRow()) }
        }
    }
    if (viewModel.isViewOpen) RecentViewSheet(ui, viewModel) { viewModel.isViewOpen = false }
    SheetFor(menuFor) { conversation, onDismiss ->
        val row = ui.rows.find { it.conversation == conversation } ?: ui.leftOut.find { it.row.conversation == conversation }?.row
        when {
            row == null -> Unit

            conversation is Conversation.Topic -> TopicSheet(
                conversation,
                ui.realm,
                viewModel.link(row),
                sheet,
                viewModel::setVisibility,
                onMarkRead = { viewModel.markRead(conversation) },
                onNavigate,
                onDismiss,
            )

            conversation is Conversation.Direct -> DirectSheet(conversation, ui.realm, onNavigate, onDismiss)
        }
    }
}

/** How far back the list goes, and more of it, as the web app has below it (recent_view_ui.ts update_load_more_banner). */
@Composable
private fun OlderConversations(viewModel: RecentViewModel, modifier: Modifier) {
    val load by viewModel.olderLoad.collectAsStateWithLifecycle()
    val since by viewModel.since.collectAsStateWithLifecycle()
    val canLoad by viewModel.canLoadOlder.collectAsStateWithLifecycle()
    // As tall as it was with the button, so that the list doesn't get shorter while it loads.
    var height by remember { mutableIntStateOf(0) }
    val asTall = with(LocalDensity.current) { height.toDp() }
    Column(
        modifier.fillMaxWidth().onSizeChanged { height = it.height }.heightIn(min = asTall),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        when (val now = load) {
            OlderLoad.Loading -> LoadingMore(R.string.loading_older)

            is OlderLoad.Failed -> PagingFailed(R.string.older_failed, now.error, viewModel::loadOlder)

            OlderLoad.None -> {
                since?.let { QuietLine(stringResource(R.string.recent_since, Times.shortDate(Times.day(it)))) }
                TextAction(stringResource(R.string.recent_load_more), viewModel::loadOlder, Modifier.padding(bottom = 8.dp), canLoad)
            }
        }
    }
}

/** Says that there are no rows, with the filter that's on, or that there are several. */
@Composable
private fun nothingText(ui: RecentUiState): String {
    if (ui.query.isNotEmpty()) return stringResource(R.string.no_matches)
    val on = with(ui.filters) {
        listOfNotNull(
            R.string.recent_no_unread.takeIf { unread },
            R.string.recent_no_followed.takeIf { followed },
            R.string.recent_no_part.takeIf { participated },
            R.string.recent_no_in_folder.takeIf { folder != FolderFilter.Any },
        )
    }
    return stringResource(if (on.isEmpty()) R.string.recent_nothing else on.singleOrNull() ?: R.string.filters_nothing)
}

/** Why a row is left out, short enough to stand after a channel's name. */
private val LeftOut.label
    get() = when (this) {
        LeftOut.NOT_IN_FOLDER -> R.string.recent_not_in_folder
        LeftOut.DIRECT -> R.string.recent_not_included
        LeftOut.MUTED -> R.string.muted
        LeftOut.NOT_FOLLOWED -> R.string.recent_not_followed
        LeftOut.NOT_PARTICIPATED -> R.string.recent_not_participated
        LeftOut.READ -> R.string.recent_read
    }

// endregion

// region Words

/** "2 min" within the hour, then the time today, "Yesterday", the weekday and the date. */
@Composable
internal fun recentTime(sentAt: Instant, now: Instant, use24Hour: Boolean): String {
    val minutes = Duration.between(sentAt, now).toMinutes()
    val today = Times.day(now)
    return when {
        minutes < 1 -> stringResource(R.string.recent_now)
        minutes < 60 -> stringResource(R.string.recent_minutes, minutes.toInt())
        Times.day(sentAt) == today.minusDays(1) -> stringResource(R.string.recent_yesterday)
        else -> Times.listStamp(sentAt, use24Hour, today)
    }
}

// endregion

// region Row

private val AvatarSize = 20.dp
private val AvatarGap = 2.dp

/**
 * The web app's row on two lines: "# channel > topic" or "DM > names" as one text that wraps, then who wrote in it, when it
 * was, the @ and the unread count. One with unread messages has the background of unread topics, a bold name and a violet time,
 * unless it's muted. It's as tall once it's read. [leftOut] is why it only shows because of its name.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    row: RecentConversation,
    realm: RealmState,
    time: String,
    leftOut: LeftOut?,
    modifier: Modifier,
    shapes: ListItemShapes,
    presenceOf: (User) -> PresenceStatus?,
    onClick: () -> Unit,
    onNewest: () -> Unit,
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
) = MutedRow(realm.isMuted(row.conversation)) {
    val conversation = row.conversation
    val unread = row.unread > 0
    val container = rowContainer(unread)
    GroupRow(
        modifier.heightIn(min = 64.dp).markReadAction(onMarkRead.takeIf { unread }),
        onClick = onClick,
        onLongClick = onMenu,
        onLongClickLabel = stringResource(conversation.menuLabel),
        shapes = shapes,
        container = container,
        // Less than Material's 10 above and below, so that two lines are 64 dp.
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val density = LocalDensity.current
        val isLarge = isLargeFont()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Name(row, realm, presenceOf, container, onMenu, maxLines = if (isLarge) 6 else 3)
            if (leftOut != null && isLarge) Quiet(stringResource(leftOut.label), Modifier.clearAndSetSemantics {})
            val spoken = spokenDetails(row, realm, time, leftOut)
            // The count is the tallest of these with large text. Its room stays when it goes.
            val height = maxOf(AvatarSize, with(density) { 18.5.sp.toDp() })
            Row(
                Modifier.fillMaxWidth().heightIn(min = height).clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    Participants(row, realm, if (leftOut == null && !isLarge) MAX_AVATARS else 2, onMenu)
                }
                if (leftOut != null && !isLarge) Quiet(stringResource(leftOut.label), Modifier.padding(start = 8.dp))
                // As in the web app, it leads to the message it's the time of, rather than to the first unread one.
                val newest = if (unread) {
                    Modifier.combinedClickable(null, null, onLongClick = onMenu, onClick = onNewest)
                } else {
                    Modifier
                }
                TimeText(time, unread, newest.padding(start = 8.dp))
                Counts(row, container, onMarkRead, onMenu)
            }
        }
    }
}

/** What the second line and the icons show, for TalkBack. */
@Composable
private fun spokenDetails(row: RecentConversation, realm: RealmState, time: String, leftOut: LeftOut?): String {
    val topic = row.conversation as? Conversation.Topic
    val people = if (topic == null && (row.conversation as Conversation.Direct).otherUserIds.size < 2) emptyList() else row.senders
    val (shown, more) = participants(people)
    val muted = stringResource(R.string.recent_muted_user)
    return listOfNotNull(
        shownVisibility(row.conversation, realm)?.let { stringResource(it.description) },
        if (row.hasMention) stringResource(R.string.mentioned) else null,
        if (row.unread > 0) pluralStringResource(R.plurals.unread_count, row.unread, row.unread) else null,
        leftOut?.let { stringResource(it.label) },
        time,
        if (shown.isEmpty()) {
            null
        } else {
            stringResource(R.string.recent_written_by, shown.joinToString { if (it in realm.mutedUserIds) muted else realm.userName(it) })
        },
        if (more > 0) stringResource(R.string.recent_more_people, more) else null,
    ).joinToString()
}

/** What names the conversation, with a topic's visibility right behind it, which opens the topic's menu. */
@Composable
private fun Name(
    row: RecentConversation,
    realm: RealmState,
    presenceOf: (User) -> PresenceStatus?,
    background: Color,
    onMenu: () -> Unit,
    maxLines: Int,
) {
    val isMuted = isInMutedRow
    val unread = row.unread > 0 && !isMuted
    val color = if (unread) ZulixTheme.colors.textStrong else rowNameColor
    val style = MaterialTheme.typography.bodyLarge.copy(color = color)
    val weight = if (unread) FontWeight.Bold else FontWeight.Normal
    val placeWeight = if (unread) FontWeight.Medium else FontWeight.Normal
    val placeColor = if (unread || isMuted) rowNameColor else rowDetailsColor
    when (val conversation = row.conversation) {
        is Conversation.Topic -> PathText(
            realm.channel(conversation.channelId),
            topicNameText(conversation.topic, realm),
            maxLines = maxLines,
            style = style,
            channelWeight = placeWeight,
            channelColor = placeColor,
            endWeight = weight,
            endStyle = conversation.nameStyle,
            isSteady = true,
            // It opens the menu, and TalkBack has it in [spokenDetails].
            state = shownVisibility(conversation, realm),
            onStateClick = onMenu,
        )

        is Conversation.Direct -> {
            val you = if (conversation.otherUserIds.isEmpty()) stringResource(R.string.you_marker) else null
            val note = SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Normal)
            PathText(
                stringResource(R.string.recent_dm),
                // Without status emoji, as in the Inbox and unlike the web app.
                buildAnnotatedString {
                    append(realm.directNames(conversation).joinToString())
                    if (you != null) withStyle(note) { append(" $you") }
                },
                stringResource(if (conversation.otherUserIds.size > 1) R.string.recent_group else R.string.recent_direct),
                maxLines = maxLines,
                style = style,
                nameWeight = placeWeight,
                nameColor = placeColor,
                endWeight = weight,
                isSteady = true,
                symbol = { DirectSymbol(conversation, realm, it, presenceOf, background) },
            )
        }
    }
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    color = rowDetailsColor,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
internal fun TimeText(time: String, unread: Boolean, modifier: Modifier = Modifier.padding(start = 8.dp)) = Text(
    time,
    modifier,
    color = timeColor(unread),
    maxLines = 1,
    style = MaterialTheme.typography.bodySmall,
)

/** The @ and the unread count, which marks the conversation as read when tapped. Compose widens its touch target to 48dp. */
@Composable
private fun Counts(row: RecentConversation, background: Color, onMarkRead: () -> Unit, onHold: () -> Unit) {
    if (row.unread > 0) {
        MentionAndCount(row.hasMention, Modifier.padding(start = 8.dp)) {
            UnreadCount(row.unread, background = background, isMuted = it, onMarkRead = onMarkRead, onHold = onHold)
        }
    }
}

/** In front of a direct conversation's name: the other person's activity, or the icon of a group or a bot. */
@Composable
private fun DirectSymbol(
    conversation: Conversation.Direct,
    realm: RealmState,
    size: Dp,
    presenceOf: (User) -> PresenceStatus?,
    background: Color,
) = Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    val person = realm.users[conversation.recipientIds(realm.selfUserId).singleOrNull()]
    when {
        conversation.otherUserIds.size > 1 -> AppIcon(
            R.drawable.ic_symbol_group,
            size = size,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        person == null -> Unit

        // Without a name beside it, the usual color of bots would be too pale on light.
        person.isBot -> AppIcon(
            R.drawable.ic_bot,
            size = size,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            contentDescription = stringResource(R.string.bot),
        )

        else -> PresenceDot(
            remember(presenceOf, person) { { presenceOf(person) } },
            background,
            size = size * 0.55f,
            isAlone = true,
        )
    }
}

/**
 * Who wrote in it, most recent first: up to [max] pictures and "+N", or all of one more. A muted user is desktop's user icon;
 * nobody known at all, a people icon. What there's no room for is left out whole. As in the web app, a picture opens the
 * person's card; the others and "+N" do what the row does.
 */
@Composable
private fun Participants(row: RecentConversation, realm: RealmState, max: Int, onLongClick: () -> Unit) {
    val (shown, more) = participants(row.senders, max)
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    val hold = rememberVibrating(onLongClick)
    // One area for all of them, which Compose widens to 48dp: beside or between two, the nearest is meant.
    val presses = remember(shown.size) { List(shown.size) { MutableInteractionSource() } }
    val touch = Modifier.pointerInput(row.conversation, shown, realm.mutedUserIds, openPerson, hold) {
        quietTaps(onLongPress = hold) { at ->
            val index = ((at.x + AvatarGap.toPx() / 2) / (AvatarSize + AvatarGap).toPx()).toInt()
            val person = if (index < shown.size || more == 0) shown.getOrNull(index.coerceAtMost(shown.lastIndex)) else null
            if (person == null || person in realm.mutedUserIds) {
                null // The row's.
            } else {
                TapTarget({ presses[index.coerceAtMost(shown.lastIndex)].asPress().show(at) }) { openPerson(person, row.conversation) }
            }
        }
    }
    Layout(
        content = {
            if (shown.isEmpty()) PersonIcon(R.drawable.ic_symbol_group, rowIconColor)
            shown.forEachIndexed { index, id ->
                if (id in realm.mutedUserIds) {
                    PersonIcon(R.drawable.ic_symbol_person, rowIconColor)
                } else {
                    Avatar(
                        realm.users[id]?.avatarUrl?.let { absoluteUrl(it) },
                        AvatarSize,
                        Modifier.tapRipple(presses[index], room = PaddingValues(), shape = avatarShape(AvatarSize)),
                    )
                }
            }
            if (more > 0) {
                Text(
                    stringResource(R.string.recent_more_participants, more),
                    Modifier.padding(start = 2.dp),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = rowDetailsColor,
                )
            }
        },
        modifier = touch,
    ) { measurables, constraints ->
        val gap = AvatarGap.roundToPx()
        var end = -gap
        val fitting = measurables.map { it.measure(Constraints()) }.takeWhile { part ->
            (end + gap + part.width <= constraints.maxWidth).also { if (it) end += gap + part.width }
        }
        val height = fitting.maxOfOrNull { it.height } ?: 0
        layout(end.coerceAtLeast(0), height) {
            var x = 0
            for (part in fitting) {
                part.place(x, (height - part.height) / 2)
                x += part.width + gap
            }
        }
    }
}

@Composable
private fun PersonIcon(@DrawableRes icon: Int, tint: Color) =
    Box(Modifier.size(AvatarSize), contentAlignment = Alignment.Center) { AppIcon(icon, size = 16.dp, tint = tint) }

// endregion
