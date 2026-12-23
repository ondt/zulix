package dev.ondt.zulix.ui.channel

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.feed.MutedAvatar
import dev.ondt.zulix.ui.home.ConversationRow
import dev.ondt.zulix.ui.home.LARGE_FONT
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.recentTime
import dev.ondt.zulix.ui.home.symbol
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.use24HourTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** How the list writes times, the same for every row. */
@Immutable
internal data class TopicTimes(
    val now: Instant,
    val use24Hour: Boolean,
    /** Room for any of them, so that the icons before them line up. */
    val width: Dp,
    /** The same where "Yesterday" isn't a heading but among the times. */
    val widthWithYesterday: Dp,
)

@Composable
internal fun rememberTopicTimes(realm: RealmState, now: Instant): TopicTimes {
    val use24Hour = use24HourTime(realm.settings)
    val measurer = rememberTextMeasurer()
    val style = timeStyle
    val density = LocalDensity.current
    val minutes = stringResource(R.string.recent_minutes, 59)
    val yesterday = stringResource(R.string.recent_yesterday)
    val (width, wide) = remember(use24Hour, style, density, minutes, yesterday) {
        val late = LocalDate.of(2025, 11, 28).atTime(LocalTime.of(22, 58)).atZone(ZoneId.systemDefault()).toInstant()
        fun width(text: String) = with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
        val width = maxOf(width(minutes), width(Times.time(late, use24Hour)), width(Times.recentDate(Times.day(late), withYear = false)))
        width to maxOf(width, width(yesterday))
    }
    return TopicTimes(now, use24Hour, width, wide)
}

private val timeStyle: TextStyle @Composable get() = MaterialTheme.typography.bodySmall

/** How much is left of what's muted: of a topic, its name, icons and count. */
internal const val MUTED = 0.62f

/** Of a muted topic's time, which is small and grey already: any less wouldn't be readable. */
private const val MUTED_TIME = 0.95f

/**
 * A topic is what several people talk about, so its name leads. One among the new ones also has the last
 * message, and stays as tall after you've read it. The others are only a line: the name, then what's special
 * about it and when it was last written in, each in a place of its own.
 */
@Composable
internal fun TopicRow(
    row: ConversationRow,
    section: TopicSection,
    realm: RealmState,
    times: TopicTimes,
    shapes: ListItemShapes,
    onClick: () -> Unit,
    onMarkRead: () -> Unit,
    onMenu: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val isNew = section == TopicSection.NEW
    GroupRow(
        // Less than Material's 56: there may be hundreds of these.
        Modifier.heightIn(min = 48.dp),
        onClick = onClick,
        onLongClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onMenu()
        },
        onLongClickLabel = stringResource(R.string.recent_topic_menu),
        shapes = shapes,
        container = if (isNew) ZulixTheme.colors.unreadCard else ZulixTheme.colors.card,
    ) {
        if (isNew) NewTopic(row, realm, times, onMarkRead) else ReadTopic(row, section, realm, times)
    }
}

@Composable
private fun NewTopic(row: ConversationRow, realm: RealmState, times: TopicTimes, onMarkRead: () -> Unit) {
    val colors = ZulixTheme.colors
    val isUnread = row.unread > 0
    val isLarge = LocalDensity.current.fontScale > LARGE_FONT
    val time = @Composable {
        // Before its message is known, so is the time.
        val sentAt = row.lastMessageAt
        Text(
            if (sentAt == null) "" else recentTime(sentAt, times.now, times.use24Hour),
            Modifier.heightIn(min = nameLine),
            color = if (isUnread) colors.brandText else colors.textMuted,
            maxLines = 1,
            style = timeStyle.copy(lineHeight = MaterialTheme.typography.bodyLarge.lineHeight),
        )
    }
    Column(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NewName(row, realm, Modifier.weight(1f))
            if (!isLarge) time()
        }
        if (isLarge) time()
        val picture = with(LocalDensity.current) { PictureSize.toDp() }.coerceAtMost(32.dp)
        Row(Modifier.heightIn(min = maxOf(picture, 20.dp)), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val message = row.lastMessage
            if (message == null) Spacer(Modifier.weight(1f)) else LastMessage(message, realm, picture, Modifier.weight(1f))
            if (row.hasMention) {
                AppIcon(R.drawable.ic_symbol_alternate_email, Modifier, iconSize, colors.brandText, stringResource(R.string.mentioned))
            }
            if (isUnread) {
                UnreadCount(
                    row.unread,
                    colors.badgeOn(colors.unreadCard),
                    Modifier.clickable(onClickLabel = stringResource(R.string.recent_mark_read), role = Role.Button, onClick = onMarkRead),
                )
            }
        }
    }
}

/** With the icon of its visibility right behind the last word, on whichever line that is. */
@Composable
private fun NewName(row: ConversationRow, realm: RealmState, modifier: Modifier) {
    val colors = ZulixTheme.colors
    val topic = row.conversation as Conversation.Topic
    val name = topicNameText(topic.topic, realm)
    val text = if (row.visibility == TopicVisibility.INHERIT) {
        name
    } else {
        buildAnnotatedString {
            append(name)
            append('\u00A0') // doesn't let the icon go to a line of its own
            appendInlineContent(VISIBILITY, stringResource(row.visibility.description))
        }
    }
    val icon = InlineTextContent(Placeholder(20.sp, 16.sp, PlaceholderVerticalAlign.TextCenter)) {
        AppIcon(row.visibility.symbol, Modifier.padding(start = 2.dp), iconSize, colors.textMuted)
    }
    Text(
        text,
        modifier,
        color = if (row.unread > 0) colors.textStrong else colors.text,
        fontStyle = topic.nameStyle,
        fontWeight = if (row.unread > 0) FontWeight.Bold else FontWeight.Normal,
        inlineContent = mapOf(VISIBILITY to icon),
        style = MaterialTheme.typography.bodyLarge,
    )
}

private const val VISIBILITY = "visibility"

/** Whose it is and how it starts, as in the other lists. Nothing of someone you muted. */
@Composable
private fun LastMessage(message: Message, realm: RealmState, picture: Dp, modifier: Modifier) {
    val colors = ZulixTheme.colors
    val style = MaterialTheme.typography.bodyMedium
    val isMuted = message.senderId in realm.mutedUserIds
    if (isMuted) MutedAvatar(picture) else Avatar(message.senderAvatarUrl?.let { absoluteUrl(it) }, picture)
    Row(modifier, Arrangement.spacedBy(4.dp)) {
        if (!isMuted) {
            val isYou = message.senderId == realm.selfUserId
            Text(
                if (isYou) stringResource(R.string.you) else message.senderName,
                // A long name leaves the message two fifths of the line.
                Modifier.layout { text, constraints ->
                    val placed = text.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth * 3 / 5))
                    layout(placed.width, placed.height) { placed.placeRelative(0, 0) }
                },
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = style,
            )
        }
        InlineText(
            if (isMuted) listOf(Inline.Text(stringResource(R.string.muted_message))) else message.content.preview,
            Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = style.copy(color = colors.textMuted),
        )
    }
}

@Composable
private fun ReadTopic(row: ConversationRow, section: TopicSection, realm: RealmState, times: TopicTimes) {
    val isLarge = LocalDensity.current.fontScale > LARGE_FONT
    val name = @Composable { modifier: Modifier ->
        val topic = row.conversation as Conversation.Topic
        Text(
            realm.nameWithoutCheck(topic),
            modifier.dimmed(row, MUTED),
            color = ZulixTheme.colors.text,
            fontStyle = topic.nameStyle,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    val padding = Modifier.padding(vertical = 3.dp)
    if (isLarge) {
        Column(padding, Arrangement.spacedBy(4.dp)) {
            name(Modifier)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Time(row, section, times, Modifier.weight(1f), TextAlign.Start)
                Marks(row)
            }
        }
    } else {
        Row(padding, Arrangement.spacedBy(8.dp)) {
            name(Modifier.weight(1f))
            Row(Modifier.heightIn(min = nameLine), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Marks(row)
                Time(
                    row,
                    section,
                    times,
                    Modifier.widthIn(min = if (section == TopicSection.OTHERS) times.widthWithYesterday else times.width),
                    TextAlign.End,
                )
            }
        }
    }
}

private fun Modifier.dimmed(row: ConversationRow, alpha: Float) = if (row.isMuted) alpha(alpha) else this

/** The count, only of a muted one, then the check and the visibility. The last place is kept free if there are none. */
@Composable
private fun Marks(row: ConversationRow) = Row(
    Modifier.dimmed(row, MUTED),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colors = ZulixTheme.colors
    if (row.hasMention) {
        AppIcon(R.drawable.ic_symbol_alternate_email, Modifier, iconSize, colors.textMuted, stringResource(R.string.mentioned))
    }
    UnreadCount(row.unread, colors.badgeOn(colors.card))
    Row(Modifier.widthIn(min = iconSize), Arrangement.spacedBy(4.dp, Alignment.End)) {
        if ((row.conversation as Conversation.Topic).isResolved) Mark(R.drawable.ic_symbol_check, R.string.topics_resolved)
        if (row.visibility != TopicVisibility.INHERIT) Mark(row.visibility.symbol, row.visibility.description)
    }
}

@Composable
internal fun Mark(@DrawableRes icon: Int, description: Int) =
    AppIcon(icon, Modifier, iconSize, ZulixTheme.colors.textMuted, stringResource(description))

/** What the heading doesn't say already: under Yesterday, only the time of day. */
@Composable
private fun Time(row: ConversationRow, section: TopicSection, times: TopicTimes, modifier: Modifier, align: TextAlign) {
    val sentAt = row.lastMessageAt
    Text(
        when {
            sentAt == null -> ""
            section == TopicSection.YESTERDAY -> Times.time(sentAt, times.use24Hour)
            else -> recentTime(sentAt, times.now, times.use24Hour)
        },
        modifier.dimmed(row, MUTED_TIME),
        color = ZulixTheme.colors.textMuted,
        maxLines = 1,
        style = timeStyle,
        textAlign = align,
    )
}

internal val TopicVisibility.description
    get() = when (this) {
        TopicVisibility.MUTED -> R.string.muted
        TopicVisibility.UNMUTED -> R.string.topic_unmuted
        TopicVisibility.FOLLOWED, TopicVisibility.INHERIT -> R.string.recent_followed
    }

/** The height of the name's first line, for what's beside it. */
private val nameLine: Dp @Composable get() = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }

/** 18 dp, and larger with large text, but not as much. */
internal val iconSize: Dp @Composable get() = (18.dp * LocalDensity.current.fontScale).coerceIn(18.dp, 28.dp)

/** The last sender's, as big as the pictures in Recent at the usual font size. */
private val PictureSize = 20.sp
