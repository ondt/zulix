package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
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
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.MentionMark
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PresenceDot
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.centeredOnLine
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.isLargeFont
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
// field above the list and what's under it are in RecentBar.kt, the sheet with the choices in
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
    var menuFor by remember { mutableStateOf<Conversation?>(null) }
    val sheet = rememberModalBottomSheetState()
    val place = LocalPlace.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            place?.untilShown()
            // The menu stays open after a choice, and would cover the snackbar.
            launch {
                sheet.hide()
                menuFor = null
            }
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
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
    LaunchedEffect(viewModel, listState) {
        // Other text finds other conversations, the best from the top.
        snapshotFlow { viewModel.field.text.toString() }.drop(1).collect { listState.scrollToItem(0) }
    }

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
            onMarkRead = { viewModel.markRead(row.conversation) },
            onMenu = { menuFor = row.conversation },
        )
    }

    if (ui.isLoading && !ui.hasAny) {
        LoadingSpinner(Modifier.fillMaxSize().padding(32.dp), isSlow = true)
        return
    }
    StartContentShown()

    // Above the keyboard, so that every match can be scrolled into view.
    SteadyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        item(key = "chips", contentType = "chips") { RecentChips(ui, viewModel) }
        if (ui.rows.isEmpty() && ui.leftOut.isEmpty()) {
            item(key = "empty", contentType = "empty") { NothingLeft(ui, viewModel) }
        }
        itemsIndexed(ui.rows, key = { _, row -> "c" + row.conversation.key() }, contentType = { _, _ -> "row" }) { index, row ->
            Found(row, index, ui.rows.size)
        }
        if (ui.leftOut.isNotEmpty()) {
            item(key = "left out", contentType = "left out") { LeftOutHeading(ui.leftOut.size, animatedRow()) }
            itemsIndexed(ui.leftOut, key = { _, it -> "c" + it.row.conversation.key() }, contentType = { _, _ -> "row" }) { index, it ->
                Found(it.row, index, ui.leftOut.size, it.reason)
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
    if (viewModel.isViewOpen) RecentViewSheet(ui, viewModel) { viewModel.isViewOpen = false }
    val menuRow = menuFor?.let { open -> ui.rows.find { it.conversation == open } ?: ui.leftOut.find { it.row.conversation == open }?.row }
    if (menuRow != null) {
        TopicSheet(
            menuRow.conversation,
            ui.realm,
            viewModel.link(menuRow),
            sheet,
            viewModel::setVisibility,
            onMarkRead = { viewModel.markRead(menuRow.conversation) },
            onNavigate,
            onDismiss = { menuFor = null },
        )
    }
}

/** Between what the view shows of the text in the field and what else has it in its name. */
@Composable
private fun LeftOutHeading(count: Int, modifier: Modifier) =
    GroupHeading(stringResource(R.string.recent_left_out, count), modifier, R.drawable.ic_symbol_visibility_off)

/** In place of the rows: what the view leaves out, and a button to include each. */
@Composable
private fun NothingLeft(ui: RecentUiState, viewModel: RecentViewModel) = Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val unread = ui.filters.unread
    val isFinding = viewModel.field.text.isNotEmpty()
    val outside = if (isFinding) emptyList() else ui.outside
    EmptyMessage(
        when {
            isFinding -> R.drawable.ic_symbol_filter_alt
            unread -> R.drawable.ic_symbol_done_all
            else -> R.drawable.ic_symbol_schedule
        },
        stringResource(
            when {
                !ui.hasAny -> R.string.recent_empty
                isFinding -> R.string.recent_none_found
                unread -> R.string.recent_nothing_unread
                else -> R.string.recent_nothing
            },
        ),
        text = if (outside.isEmpty()) null else stringResource(if (unread) R.string.recent_unread_outside else R.string.recent_outside),
    )
    if (outside.isEmpty()) return@Column
    // Any wider, the buttons would be far from what they include.
    Group(Modifier.widthIn(max = 480.dp)) {
        for ((reason, count) in outside) {
            val (icon, name) = reason.outside
            GroupRow(
                lead = { AppIcon(icon) },
                buttons = {
                    val include = stringResource(R.string.recent_include_what, stringResource(name))
                    TextAction(
                        stringResource(R.string.recent_include),
                        { viewModel.include(reason) },
                        Modifier.semantics { contentDescription = include },
                    )
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(name), Modifier.weight(1f, fill = false))
                    UnreadCount(count, description = R.plurals.recent_count)
                }
            }
        }
    }
}

/** What [LeftOut] left out, as a group of conversations. */
private val LeftOut.outside: Pair<Int, Int>
    get() = when (this) {
        LeftOut.NOT_FOLLOWED -> R.drawable.ic_follow to R.string.recent_topics_not_followed
        LeftOut.MUTED -> R.drawable.ic_mute to R.string.recent_topics_muted
        LeftOut.DIRECT -> R.drawable.ic_symbol_group to R.string.section_direct
        LeftOut.NOT_IN_FOLDER -> R.drawable.ic_symbol_folder to R.string.recent_other_folders
        LeftOut.NOT_PARTICIPATED -> R.drawable.ic_symbol_person to R.string.recent_took_no_part
        LeftOut.READ -> R.drawable.ic_symbol_done_all to R.string.recent_read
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
 * was, the @ and the unread count. One with unread messages has the background of unread topics, a bold name and a violet time.
 * It's as tall once it's read. [leftOut] is why it doesn't show without text in the field.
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
) {
    val conversation = row.conversation
    val unread = row.unread > 0
    val haptics = LocalHapticFeedback.current
    val openMenu: (() -> Unit)? = if (conversation is Conversation.Topic || unread) {
        {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onMenu()
        }
    } else {
        null
    }
    val container = if (unread) ZulixTheme.colors.unreadCard else MaterialTheme.colorScheme.surfaceContainer
    val markRead = stringResource(R.string.recent_mark_read)
    GroupRow(
        modifier.heightIn(min = 64.dp).semantics {
            // The count is part of what the row says, so what a tap on it does is an action of the row.
            if (unread) {
                customActions = listOf(
                    CustomAccessibilityAction(markRead) {
                        onMarkRead()
                        true
                    },
                )
            }
        },
        onClick = onClick,
        onLongClick = openMenu,
        onLongClickLabel = stringResource(R.string.recent_topic_menu),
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
                Modifier.centeredOnLine(MaterialTheme.typography.bodyLarge.lineHeight).width(symbol),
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
                        Participants(row, realm, if (leftOut == null && !isLarge) MAX_AVATARS else 2, onClick, openMenu)
                    }
                    if (leftOut != null && !isLarge) Quiet(stringResource(leftOut.label), Modifier.padding(start = 8.dp))
                    TimeText(time, unread)
                    Counts(row, container, onMarkRead)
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
        row.visibility.takeIf { topic != null && it != TopicVisibility.INHERIT && !isArchived(topic, realm) }
            ?.let { stringResource(it.description) },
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

private fun isArchived(topic: Conversation.Topic, realm: RealmState) = realm.channel(topic.channelId)?.isArchived == true

/** What names the conversation, with a topic's visibility right behind it, which opens the topic's menu. */
@Composable
private fun Name(row: RecentConversation, realm: RealmState, onMenu: () -> Unit, maxLines: Int) {
    val unread = row.unread > 0
    val color = if (unread) ZulixTheme.colors.textStrong else MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.bodyLarge.copy(color = color)
    val weight = if (unread) FontWeight.Bold else FontWeight.Normal
    val placeWeight = if (unread) FontWeight.Medium else FontWeight.Normal
    val placeColor = with(MaterialTheme.colorScheme) { if (unread) onSurface else onSurfaceVariant }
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
            mark = if (row.visibility == TopicVisibility.INHERIT || isArchived(conversation, realm)) {
                null
            } else {
                { VisibilityMark(row.visibility, onMenu) }
            },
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
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
internal fun TimeText(time: String, unread: Boolean, modifier: Modifier = Modifier.padding(start = 8.dp)) = Text(
    time,
    modifier,
    color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    style = MaterialTheme.typography.bodySmall,
)

/** The @ and the unread count, which marks the conversation as read when tapped. Compose widens its touch target to 48dp. */
@Composable
private fun Counts(row: RecentConversation, background: Color, onMarkRead: () -> Unit) {
    if (row.hasMention) {
        MentionMark(Modifier.padding(start = 8.dp), onlyMuted = row.visibility == TopicVisibility.MUTED)
    }
    if (row.unread > 0) {
        UnreadCount(row.unread, Modifier.padding(start = if (row.hasMention) 4.dp else 8.dp), background, onMarkRead = onMarkRead)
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
private fun Participants(row: RecentConversation, realm: RealmState, max: Int, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val (shown, more) = participants(row.senders, max)
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    // One area for all of them, which Compose widens to 48dp: beside or between two, the nearest is meant.
    val touch = Modifier.pointerInput(row.conversation, shown, realm.mutedUserIds, openPerson, onClick, onLongClick) {
        detectTapGestures(onLongPress = onLongClick?.let { { _ -> it() } }) { at ->
            val index = ((at.x + AvatarGap.toPx() / 2) / (AvatarSize + AvatarGap).toPx()).toInt()
            val person = if (index < shown.size || more == 0) shown.getOrNull(index.coerceAtMost(shown.lastIndex)) else null
            if (person == null || person in realm.mutedUserIds) onClick() else openPerson(person, row.conversation)
        }
    }
    val faded = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    Layout(
        content = {
            if (shown.isEmpty()) PersonIcon(R.drawable.ic_symbol_group, faded)
            for (id in shown) {
                if (id in realm.mutedUserIds) {
                    PersonIcon(R.drawable.ic_symbol_person, faded)
                } else {
                    Avatar(realm.users[id]?.avatarUrl?.let { absoluteUrl(it) }, AvatarSize)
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
