package dev.ondt.zulix.ui.home

import android.content.ClipData
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.ondt.zulix.data.debug.StartContentShown
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.feed.directNamesWithStatus
import dev.ondt.zulix.ui.feed.namesWithStatus
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.delay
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
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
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
    StartContentShown()
    val now by produceState(Instant.now()) {
        // Desktop redraws its times every minute or so; so does this.
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }
    // Presence is only asked for while direct messages are shown.
    val hasDirect = ui.filters.includeDms || ui.leftOut.any { it.reason == LeftOut.DIRECT }
    val presence = if (hasDirect) viewModel.presence.collectAsStateWithLifecycle(null).value else null
    val use24Hour = use24HourTime(ui.realm.settings)
    val focusManager = LocalFocusManager.current
    val listState = rememberTabListState()
    LaunchedEffect(viewModel, listState) {
        // Other text finds other conversations, the best from the top.
        snapshotFlow { viewModel.field.text.toString() }.drop(1).collect { listState.scrollToItem(0) }
    }

    @Composable
    fun LazyItemScope.Found(row: RecentConversation, index: Int, count: Int, leftOut: LeftOut? = null) = RecentRow(
        row, ui.realm, recentTime(row.lastMessage.sentAt, now, use24Hour), leftOut,
        Modifier.animateItem()
            .padding(
                start = GroupMargin,
                end = GroupMargin,
                bottom = if (index == count - 1) GroupMargin else ListItemDefaults.SegmentedGap,
            )
            .clip(groupShapes(index, count).shape),
        presenceOf = { presence?.of(it) },
        onClick = {
            focusManager.clearFocus()
            onNavigate(row.conversation.toScreen())
        },
        onMarkRead = { viewModel.markRead(row.conversation) },
        onMenu = { menuFor = row.conversation },
    )

    // Above the keyboard, so that every match can be scrolled into view.
    LazyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        item(key = "chips", contentType = "chips") { RecentChips(ui, viewModel) }
        if (ui.rows.isEmpty() && ui.leftOut.isEmpty()) {
            item(key = "empty", contentType = "empty") { NothingLeft(ui, viewModel) }
        }
        itemsIndexed(ui.rows, key = { _, row -> "c" + row.conversation.key() }, contentType = { _, _ -> "row" }) { index, row ->
            Found(row, index, ui.rows.size)
        }
        if (ui.leftOut.isNotEmpty()) {
            item(key = "left out", contentType = "left out") { LeftOutHeading(ui.leftOut.size, Modifier.animateItem()) }
            itemsIndexed(ui.leftOut, key = { _, it -> "c" + it.row.conversation.key() }, contentType = { _, _ -> "row" }) { index, it ->
                Found(it.row, index, ui.leftOut.size, it.reason)
            }
        }
        if (ui.hasOlder && ui.hasAny) {
            item(key = "saved only", contentType = "saved only") {
                Text(
                    stringResource(R.string.recent_saved_only),
                    Modifier.animateItem().fillMaxWidth().padding(16.dp),
                    color = ZulixTheme.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    if (viewModel.isViewOpen) RecentViewSheet(ui, viewModel) { viewModel.isViewOpen = false }
    val menuRow = menuFor?.let { open -> ui.rows.find { it.conversation == open } ?: ui.leftOut.find { it.row.conversation == open }?.row }
    if (menuRow != null) TopicSheet(menuRow, ui.realm, viewModel, sheet) { menuFor = null }
}

/** Between what the view shows of the text in the field and what else has it in its name. */
@Composable
private fun LeftOutHeading(count: Int, modifier: Modifier) = Row(
    modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(R.drawable.ic_symbol_visibility_off, size = 18.dp, tint = ZulixTheme.colors.sectionHeading)
    Text(stringResource(R.string.recent_left_out, count), color = ZulixTheme.colors.sectionHeading, style = controlLabel)
}

/** In place of the rows: what the view leaves out, and a button to include each. Not EmptyState, which scrolls by itself. */
@Composable
private fun NothingLeft(ui: RecentUiState, viewModel: RecentViewModel) = Column(
    Modifier.fillMaxWidth().padding(horizontal = GroupMargin, vertical = 32.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    val colors = ZulixTheme.colors
    val unread = ui.filters.unread
    val isFinding = viewModel.field.text.isNotEmpty()
    AppIcon(
        when {
            isFinding -> R.drawable.ic_filter_alt
            unread -> R.drawable.ic_symbol_done_all
            else -> R.drawable.ic_symbol_schedule
        },
        size = 48.dp,
        tint = colors.brandText,
    )
    Text(
        stringResource(
            when {
                !ui.hasAny -> R.string.recent_empty
                isFinding -> R.string.recent_none_found
                unread -> R.string.recent_nothing_unread
                else -> R.string.recent_nothing
            },
        ),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
    if (isFinding || ui.outside.isEmpty()) return@Column
    Text(
        stringResource(if (unread) R.string.recent_unread_outside else R.string.recent_outside),
        Modifier.widthIn(max = 280.dp),
        color = colors.textMuted,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
    Column(Modifier.padding(top = 16.dp).widthIn(max = 480.dp).clip(RoundedCornerShape(16.dp))) {
        ui.outside.forEachIndexed { index, (reason, count) ->
            if (index > 0) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
            val (icon, name) = reason.outside
            Row(
                Modifier.fillMaxWidth().background(colors.card).heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(icon, size = 24.dp, tint = colors.textMuted)
                Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(stringResource(name), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
                    UnreadCount(count, colors.listBadge, description = R.plurals.recent_count)
                }
                val include = stringResource(R.string.recent_include_what, stringResource(name))
                TextButton({ viewModel.include(reason) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(stringResource(R.string.recent_include), Modifier.semantics { contentDescription = include }, style = controlLabel)
                }
            }
        }
    }
}

/** What [LeftOut] left out, as a group of conversations. */
private val LeftOut.outside: Pair<Int, Int>
    get() = when (this) {
        LeftOut.NOT_FOLLOWED -> R.drawable.ic_follow to R.string.recent_topics_not_followed
        LeftOut.MUTED -> R.drawable.ic_symbol_notifications_off to R.string.recent_topics_muted
        LeftOut.DIRECT -> R.drawable.ic_symbol_chat to R.string.section_direct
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

// region Menu

/**
 * The web app's topic menu, from the visibility icon or a long press: the topic's visibility,
 * marking it read and copying its link. For a direct message, only marking it read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopicSheet(row: RecentConversation, realm: RealmState, viewModel: RecentViewModel, sheet: SheetState, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    fun close(then: suspend () -> Unit = {}) {
        scope.launch {
            then()
            sheet.hide()
            onDismiss()
        }
    }
    val topic = row.conversation as? Conversation.Topic
    AppBottomSheet(onDismiss, sheet) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (topic != null) ChannelIcon(realm.channels[topic.channelId], size = 18.dp)
            Text(
                recentName(row, realm),
                Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontStyle = row.conversation.nameStyle,
            )
        }
        val channel = topic?.let { realm.channels[it.channelId] }
        // The web app's switcher; Unmute only where it means something, as there. Since Zulip 7.0.
        if (topic != null && channel != null && !channel.isArchived && realm.featureLevel >= 170) {
            val choices = listOfNotNull(
                TopicVisibility.MUTED,
                TopicVisibility.INHERIT,
                TopicVisibility.UNMUTED.takeIf { channel.isMuted || row.visibility == TopicVisibility.UNMUTED },
                TopicVisibility.FOLLOWED,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                choices.forEachIndexed { index, choice ->
                    SegmentedButton(
                        row.visibility == choice,
                        { viewModel.setVisibility(topic, choice) },
                        SegmentedButtonDefaults.itemShape(index, choices.size),
                        // The web app's visibility picker draws these in --color-icon-purple (app_components.css).
                        icon = { AppIcon(choice.recentIcon, size = 18.dp, tint = ZulixTheme.colors.menuIcon) },
                        label = { Text(stringResource(choice.label), maxLines = 1) },
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp), color = ZulixTheme.colors.divider)
        if (row.unread > 0) {
            SheetAction(R.string.recent_mark_read, R.drawable.ic_mark_as_read) {
                close { viewModel.markRead(row.conversation) }
            }
        }
        val link = viewModel.link(row)
        if (link != null) {
            SheetAction(R.string.copy_link_to_topic, R.drawable.ic_link_alt) {
                close { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, link))) }
            }
        }
    }
}

@Composable
private fun SheetAction(text: Int, icon: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, tint = ZulixTheme.colors.menuIcon)
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
}

internal val TopicVisibility.icon get() = when (this) {
    TopicVisibility.MUTED -> R.drawable.ic_mute
    TopicVisibility.INHERIT -> R.drawable.ic_inherit
    TopicVisibility.UNMUTED -> R.drawable.ic_unmute
    TopicVisibility.FOLLOWED -> R.drawable.ic_follow
}

/** The same in Recent, with Material's bells for the two the web app has bells for. */
private val TopicVisibility.recentIcon get() = when (this) {
    TopicVisibility.MUTED -> R.drawable.ic_symbol_notifications_off
    TopicVisibility.UNMUTED -> R.drawable.ic_symbol_notifications
    TopicVisibility.INHERIT, TopicVisibility.FOLLOWED -> icon
}

private val TopicVisibility.label get() = when (this) {
    TopicVisibility.MUTED -> R.string.topic_visibility_mute
    TopicVisibility.INHERIT -> R.string.topic_visibility_default
    TopicVisibility.UNMUTED -> R.string.topic_visibility_unmute
    TopicVisibility.FOLLOWED -> R.string.topic_visibility_follow
}

// endregion

// region Words

/** The topic, or the names in a direct conversation as the web app sorts them. */
@Composable
private fun recentName(row: RecentConversation, realm: RealmState): AnnotatedString = when (val c = row.conversation) {
    is Conversation.Topic -> topicNameText(c.topic, realm)
    is Conversation.Direct -> AnnotatedString(realm.directNames(c).joinToString(", "))
}

/** [recentName] with each person's status emoji after their name, as the web app's recent conversations show them. */
@Composable
private fun recentNameWithStatus(row: RecentConversation, realm: RealmState): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val names = (row.conversation as? Conversation.Direct)
        ?.takeIf { direct -> direct.recipientIds(realm.selfUserId).any { realm.statusEmoji(it) != null } }
        ?.let { realm.directNamesWithStatus(it) }
    return if (names != null) namesWithStatus(names) else recentName(row, realm) to emptyMap()
}

/** "2 min" within the hour, then the time today, "Yesterday", the weekday and the date. */
@Composable
private fun recentTime(sentAt: Instant, now: Instant, use24Hour: Boolean): String {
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

/** The last message under each row, which desktop doesn't show. One switch, so either can ship. */
private const val SHOW_PREVIEW = false

private val AvatarSize = 20.dp
private val AvatarGap = 2.dp

/** Above this font size a row's second line is too short for everything on it, and it gets a third. */
private const val LARGE_FONT = 1.3f

/**
 * A Material list item: the channel's icon in its color (or the other person's picture), the topic
 * with its visibility icon, the channel under it, and at the end when it was, who wrote in it and
 * the @ and unread count. An unread one is bold, with a brighter time. [leftOut] is why it doesn't
 * show without text in the field, written after the channel and never cut short.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    row: RecentConversation,
    realm: RealmState,
    time: String,
    leftOut: LeftOut?,
    modifier: Modifier,
    presenceOf: (User) -> PresenceStatus?,
    onClick: () -> Unit,
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
) {
    val conversation = row.conversation
    val unread = row.unread > 0
    val haptics = LocalHapticFeedback.current
    val hasMenu = conversation is Conversation.Topic || unread
    val isLarge = LocalDensity.current.fontScale > LARGE_FONT
    Row(
        modifier.fillMaxWidth().background(ZulixTheme.colors.card)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = stringResource(R.string.recent_topic_menu),
                onLongClick = if (hasMenu) {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMenu()
                    }
                } else {
                    null
                },
            )
            .heightIn(min = 64.dp)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { Lead(conversation, realm, presenceOf) }
        // With one other person, the picture at the start is them.
        val pictures: (@Composable () -> Unit)? = if (conversation is Conversation.Direct && conversation.otherUserIds.size < 2) {
            null
        } else {
            { Participants(row.senders, realm, if (leftOut == null) MAX_AVATARS else 2) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            if (isLarge) {
                Title(row, realm, onMenu, Modifier.fillMaxWidth(), maxLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Place(conversation, realm, Modifier.weight(1f))
                    Counts(row, onMarkRead)
                }
                if (leftOut != null) Quiet(stringResource(leftOut.label))
                Row(Modifier.heightIn(min = AvatarSize), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { pictures?.invoke() }
                    TimeText(time, unread)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Title(row, realm, onMenu, Modifier.weight(1f), maxLines = 1)
                    TimeText(time, unread)
                }
                Row(Modifier.heightIn(min = AvatarSize), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).padding(end = 8.dp)) {
                        Place(conversation, realm, Modifier.weight(1f, fill = false))
                        if (leftOut != null) Quiet(" · " + stringResource(leftOut.label))
                    }
                    pictures?.invoke()
                    Counts(row, onMarkRead)
                }
            }
            if (SHOW_PREVIEW) Preview(row, realm)
        }
    }
}

/** The topic, or the names, cut short if need be, and right after it the visibility or the bot icon, which never is. */
@Composable
private fun Title(row: RecentConversation, realm: RealmState, onMenu: () -> Unit, modifier: Modifier, maxLines: Int) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val colors = ZulixTheme.colors
        val unread = row.unread > 0
        val (name, statusEmoji) = recentNameWithStatus(row, realm)
        Text(
            name, Modifier.weight(1f, fill = false), maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge, fontStyle = row.conversation.nameStyle,
            fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
            color = if (unread) colors.text else colors.text.copy(alpha = 0.85f), inlineContent = statusEmoji,
        )
        val isArchived = (row.conversation as? Conversation.Topic)?.let { realm.channels[it.channelId] }?.isArchived == true
        if (!isArchived) VisibilityIcon(row, onMenu)
        val person = (row.conversation as? Conversation.Direct)?.otherUserIds?.singleOrNull()
        if (person != null && realm.users[person]?.isBot == true) {
            AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), 16.dp, colors.botIcon, stringResource(R.string.bot))
        }
    }

/** The channel, or which kind of direct conversation it is. */
@Composable
private fun Place(conversation: Conversation, realm: RealmState, modifier: Modifier) = Quiet(
    when (conversation) {
        is Conversation.Topic -> realm.channels[conversation.channelId]?.name ?: stringResource(R.string.unknown_channel)
        is Conversation.Direct -> stringResource(if (conversation.otherUserIds.size > 1) R.string.recent_group else R.string.recent_direct)
    },
    modifier,
)

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    color = ZulixTheme.colors.textMuted,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun TimeText(time: String, unread: Boolean) = Text(
    time,
    Modifier.padding(start = 8.dp),
    color = if (unread) ZulixTheme.colors.brandText else ZulixTheme.colors.textMuted,
    maxLines = 1,
    style = MaterialTheme.typography.bodySmall,
)

/** The @ and the unread count, which marks the conversation as read when tapped. Compose widens its touch target to 48dp. */
@Composable
private fun Counts(row: RecentConversation, onMarkRead: () -> Unit) {
    val colors = ZulixTheme.colors
    if (row.hasMention) {
        AppIcon(
            R.drawable.ic_symbol_alternate_email,
            Modifier.padding(start = 8.dp),
            18.dp,
            colors.mentionMarker(),
            stringResource(R.string.mentioned),
        )
    }
    if (row.unread > 0) {
        UnreadCount(
            row.unread,
            colors.listBadge,
            Modifier.padding(start = if (row.hasMention) 4.dp else 8.dp).clickable(
                onClickLabel = stringResource(R.string.recent_mark_read),
                role = Role.Button,
                onClick = onMarkRead,
            ),
        )
    }
}

/** What a row starts with: the channel's symbol in its color, the other person's picture, or a group's icon. */
@Composable
private fun Lead(conversation: Conversation, realm: RealmState, presenceOf: (User) -> PresenceStatus?) {
    val colors = ZulixTheme.colors
    when (conversation) {
        is Conversation.Topic -> {
            val channel = realm.channels[conversation.channelId]
            AppIcon(
                when {
                    channel?.isArchived == true -> R.drawable.ic_symbol_inventory_2
                    channel?.isWebPublic == true -> R.drawable.ic_symbol_public
                    channel?.isPrivate == true -> R.drawable.ic_symbol_lock
                    else -> R.drawable.ic_symbol_tag
                },
                size = 24.dp,
                tint = if (channel == null) colors.textMuted else colors.channelIcon(channel.color),
            )
        }

        is Conversation.Direct -> if (conversation.otherUserIds.size > 1) {
            AppIcon(R.drawable.ic_symbol_group, size = 24.dp, tint = colors.textMuted)
        } else {
            DirectAvatar(conversation, realm, size = 32, presenceOf, groupIcon = colors.textMuted, background = colors.card)
        }
    }
}

/** Follow, unmute or mute, as desktop marks them; tapping it opens the topic menu. Nothing for the default. */
@Composable
private fun VisibilityIcon(row: RecentConversation, onMenu: () -> Unit) {
    if (row.conversation !is Conversation.Topic || row.visibility == TopicVisibility.INHERIT) return
    val description = stringResource(
        when (row.visibility) {
            TopicVisibility.FOLLOWED -> R.string.topic_followed
            TopicVisibility.UNMUTED -> R.string.topic_unmuted
            else -> R.string.topic_muted
        },
    )
    // 0.45, as desktop: the lowest that still has 3:1 contrast on both themes. Compose widens its touch target to 48dp.
    AppIcon(
        row.visibility.recentIcon,
        Modifier.padding(start = 6.dp)
            .clickable(onClickLabel = stringResource(R.string.recent_topic_menu), role = Role.Button, onClick = onMenu)
            .semantics { contentDescription = description },
        16.dp,
        ZulixTheme.colors.visibilityMarker,
    )
}

/**
 * Who wrote in it, most recent first: up to [max] pictures and "+N", or all of one more. A muted user is
 * desktop's user icon; nobody known at all, a people icon.
 */
@Composable
private fun Participants(senders: List<Int>, realm: RealmState, max: Int = MAX_AVATARS) =
    Row(horizontalArrangement = Arrangement.spacedBy(AvatarGap), verticalAlignment = Alignment.CenterVertically) {
        val (shown, more) = participants(senders, max)
        val faded = ZulixTheme.colors.text.copy(alpha = 0.7f)
        if (shown.isEmpty()) {
            Box(Modifier.size(AvatarSize), contentAlignment = Alignment.Center) {
                AppIcon(R.drawable.ic_users, size = 16.dp, tint = faded)
            }
        }
        for (id in shown) {
            if (id in realm.mutedUserIds) {
                Box(Modifier.size(AvatarSize), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_user, size = 16.dp, tint = faded, contentDescription = stringResource(R.string.recent_muted_user))
                }
            } else {
                Avatar(realm.users[id]?.avatarUrl?.let { absoluteUrl(it) }, AvatarSize)
            }
        }
        if (more > 0) {
            Text(
                stringResource(R.string.recent_more_participants, more),
                Modifier.padding(start = 2.dp),
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = ZulixTheme.colors.textMuted,
            )
        }
    }

@Composable
private fun Preview(row: RecentConversation, realm: RealmState) {
    val message = row.lastMessage
    InlineText(
        messagePreview(message, realm),
        Modifier.padding(top = 2.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium.copy(color = ZulixTheme.colors.textMuted),
    )
}

// endregion
