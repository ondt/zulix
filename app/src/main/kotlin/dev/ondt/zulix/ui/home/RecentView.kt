package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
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
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.LeftOut
import dev.ondt.zulix.core.recent.MAX_AVATARS
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.recent.participants
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.channel.description
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.MentionMark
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
import dev.ondt.zulix.ui.components.centeredOnLine
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.isInMutedRow
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.quietTaps
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rowContainer
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.components.rowNameColor
import dev.ondt.zulix.ui.components.tapRipple
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.rememberRealmOfRows
import dev.ondt.zulix.ui.feed.rememberWhileSame
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.flow.drop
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
    val ui = state ?: return
    val realm = rememberRealmOfRows(ui.realm)
    val now by rememberNow()
    // Presence is only asked for while direct messages are shown.
    val hasDirect = ui.filters.includeDms || ui.leftOut.any { it.reason == LeftOut.DIRECT }
    val presence = if (hasDirect) viewModel.presence.collectAsStateWithLifecycle(null) else null
    // Read only by the dots, not by each row.
    val presenceOf: (User) -> PresenceStatus? = remember(presence) { { presence?.value?.of(it) } }
    val use24Hour = use24HourTime(ui.realm.settings)
    val focusManager = LocalFocusManager.current
    val listState = rememberTabListState()
    val filter = viewModel.filter
    val isTabLeft = LocalIsTabLeft.current
    val isShown = place?.isShown != false
    DisposableEffect(viewModel, isShown) { onDispose { if (isTabLeft()) viewModel.onLeft() } }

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
                onNavigate(row.conversation.toScreen())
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

    Column(Modifier.fillMaxSize().nestedScroll(rememberStripScroll(filter, listState))) {
        RecentFilterStrip(ui, viewModel)
        // Above the keyboard, so that every match can be scrolled into view.
        FilteredColumn(
            Triple(ui.query, ui.filters, ui.sort),
            filter,
            Modifier.weight(1f).fillMaxWidth().imePadding(),
            listState,
            PaddingValues(top = 4.dp, bottom = listPadding.calculateBottomPadding()),
        ) {
            if (ui.rows.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    if (ui.hasAny) {
                        NothingFiltered(nothingText(ui))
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
            // While something is typed, what it finds of this is listed above.
            if (ui.query.isEmpty() && ui.hiddenByView.isNotEmpty()) {
                item(key = "hidden", contentType = "hidden") {
                    val hidden = when {
                        LeftOut.MUTED !in ui.hiddenByView -> R.string.recent_hides_direct
                        LeftOut.DIRECT !in ui.hiddenByView -> R.string.hides_muted
                        else -> R.string.recent_hides_both
                    }
                    HiddenByView(stringResource(hidden), { viewModel.isViewOpen = true }, animatedRow())
                }
            }
            if (ui.hasOlder && ui.hasAny) {
                item(key = "saved only", contentType = "saved only") {
                    Text(
                        stringResource(R.string.recent_saved_only),
                        animatedRow().fillMaxWidth().padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }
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

            conversation is Conversation.Direct -> DirectSheet(conversation, ui.realm, onDismiss)
        }
    }
}

/** Says that there are no rows, with the filter that's on, or that there are several. */
@Composable
private fun nothingText(ui: RecentUiState): String {
    val on = with(ui.filters) {
        listOfNotNull(
            (R.string.recent_no_unread to R.string.recent_no_unread_named).takeIf { unread },
            (R.string.recent_no_followed to R.string.recent_no_followed_named).takeIf { followed },
            (R.string.recent_no_part to R.string.recent_no_part_named).takeIf { participated },
            (R.string.recent_no_in_folder to R.string.recent_no_in_folder_named).takeIf { folder != FolderFilter.Any },
        )
    }
    val (plain, named) = when (on.size) {
        0 -> R.string.recent_nothing to R.string.recent_nothing_named
        1 -> on.single()
        else -> R.string.filters_nothing to R.string.filters_nothing_named
    }
    return if (ui.query.isEmpty()) stringResource(plain) else stringResource(named, ui.query)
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

/** Of the symbol a row starts with, and what's between it and the text. */
private val SymbolSize = 20.sp
private val SymbolGap = 8.dp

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
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
) = MutedRow(realm.isMuted(row.conversation)) {
    val conversation = row.conversation
    val unread = row.unread > 0
    val haptics = LocalHapticFeedback.current
    val openMenu = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onMenu()
    }
    val container = rowContainer(unread)
    GroupRow(
        modifier.heightIn(min = 64.dp).markReadAction(onMarkRead.takeIf { unread }),
        onClick = onClick,
        onLongClick = openMenu,
        onLongClickLabel = stringResource(conversation.menuLabel),
        shapes = shapes,
        container = container,
        // Less than Material's 10 above and below, so that two lines are 64 dp.
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val density = LocalDensity.current
        val symbol = with(density) { SymbolSize.toDp() }.coerceAtMost(28.dp)
        val isLarge = isLargeFont()
        Row(horizontalArrangement = Arrangement.spacedBy(SymbolGap)) {
            Box(
                Modifier.centeredOnLine(MaterialTheme.typography.bodyLarge).width(symbol),
                contentAlignment = Alignment.Center,
            ) { Symbol(conversation, realm, symbol, presenceOf, container) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Name(row, realm, onMenu, maxLines = if (isLarge) 6 else 3)
                if (leftOut != null && isLarge) Quiet(stringResource(leftOut.label), Modifier.clearAndSetSemantics {})
                val spoken = spokenDetails(row, realm, time, leftOut)
                // The count is the tallest of these with large text. Its room stays when it goes.
                val height = maxOf(AvatarSize, with(density) { 18.5.sp.toDp() })
                Row(
                    Modifier.fillMaxWidth().heightIn(min = height).clearAndSetSemantics { contentDescription = spoken },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        Participants(row, realm, if (leftOut == null && !isLarge) MAX_AVATARS else 2, openMenu)
                    }
                    if (leftOut != null && !isLarge) Quiet(stringResource(leftOut.label), Modifier.padding(start = 8.dp))
                    TimeText(time, unread)
                    Counts(row, container, onMarkRead, onMenu)
                }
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
        topic?.let { shownVisibility(row, it, realm) }?.let { stringResource(it.description) },
        if (row.unread > 0) pluralStringResource(R.plurals.unread_count, row.unread, row.unread) else null,
        if (row.hasMention) stringResource(R.string.mentioned) else null,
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

/** What the icon after a topic's name says. It's muted also when only its channel is, as nothing else says why it's gray. */
private fun shownVisibility(row: RecentConversation, topic: Conversation.Topic, realm: RealmState): TopicVisibility? = when {
    realm.channel(topic.channelId)?.isArchived == true -> null
    realm.isMuted(topic) -> TopicVisibility.MUTED
    else -> row.visibility.takeIf { it != TopicVisibility.INHERIT }
}

/** What names the conversation, with a topic's visibility right behind it, which opens the topic's menu. */
@Composable
private fun Name(row: RecentConversation, realm: RealmState, onMenu: () -> Unit, maxLines: Int) {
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
            hasSymbol = false,
            isSteady = true,
            mark = shownVisibility(row, conversation, realm)?.let { { VisibilityMark(it, onMenu) } },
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
    color = if (unread && !isInMutedRow) MaterialTheme.colorScheme.primary else rowDetailsColor,
    maxLines = 1,
    style = MaterialTheme.typography.bodySmall,
)

/** The @ and the unread count, which marks the conversation as read when tapped. Compose widens its touch target to 48dp. */
@Composable
private fun Counts(row: RecentConversation, background: Color, onMarkRead: () -> Unit, onHold: () -> Unit) {
    if (row.hasMention) MentionMark(Modifier.padding(start = 8.dp))
    if (row.unread > 0) {
        UnreadCount(
            row.unread,
            Modifier.padding(start = if (row.hasMention) 4.dp else 8.dp),
            background,
            onMarkRead = onMarkRead,
            onHold = onHold,
        )
    }
}

/** What a row starts with: the channel's symbol in its color, the other person's activity, or the icon of a group or a bot. */
@Composable
private fun Symbol(conversation: Conversation, realm: RealmState, size: Dp, presenceOf: (User) -> PresenceStatus?, background: Color) {
    when (conversation) {
        is Conversation.Topic -> ChannelIcon(realm.channel(conversation.channelId), size = size)

        is Conversation.Direct -> {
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
    }
}

/** Follow, unmute or mute, as desktop marks them; tapping it opens the topic menu. TalkBack has it in [spokenDetails]. */
@Composable
private fun VisibilityMark(visibility: TopicVisibility, onMenu: () -> Unit) = Mark(
    visibility.symbol,
    visibility.description,
    // Compose widens its touch target to 48dp.
    Modifier.clearAndSetSemantics {}.clip(MaterialTheme.shapes.extraSmall).clickable(onClick = onMenu),
)

/**
 * Who wrote in it, most recent first: up to [max] pictures and "+N", or all of one more. A muted user is desktop's user icon;
 * nobody known at all, a people icon. What there's no room for is left out whole. As in the web app, a picture opens the
 * person's card; the others and "+N" do what the row does.
 */
@Composable
private fun Participants(row: RecentConversation, realm: RealmState, max: Int, onLongClick: () -> Unit) {
    val (shown, more) = participants(row.senders, max)
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    // One area for all of them, which Compose widens to 48dp: beside or between two, the nearest is meant.
    val presses = remember(shown.size) { List(shown.size) { MutableInteractionSource() } }
    val touch = Modifier.pointerInput(row.conversation, shown, realm.mutedUserIds, openPerson, onLongClick) {
        quietTaps(onLongPress = onLongClick) { at ->
            val index = ((at.x + AvatarGap.toPx() / 2) / (AvatarSize + AvatarGap).toPx()).toInt()
            val person = if (index < shown.size || more == 0) shown.getOrNull(index.coerceAtMost(shown.lastIndex)) else null
            if (person == null || person in realm.mutedUserIds) {
                null // The row's.
            } else {
                TapTarget({ presses[index.coerceAtMost(shown.lastIndex)].asPress().show(at) }) { openPerson(person, row.conversation) }
            }
        }
    }
    val faded = if (isInMutedRow) rowDetailsColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    Layout(
        content = {
            if (shown.isEmpty()) PersonIcon(R.drawable.ic_symbol_group, faded)
            shown.forEachIndexed { index, id ->
                if (id in realm.mutedUserIds) {
                    PersonIcon(R.drawable.ic_symbol_person, faded)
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
