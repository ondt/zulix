package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.withoutLinkPreviews
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.MentionTint
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canViewEditHistory
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.GuestMark
import dev.ondt.zulix.ui.components.HoldAreas
import dev.ondt.zulix.ui.components.LocalHoldAreas
import dev.ondt.zulix.ui.components.LocalNameLinks
import dev.ondt.zulix.ui.components.LocalTapAreas
import dev.ondt.zulix.ui.components.PulseTint
import dev.ondt.zulix.ui.components.TapAreas
import dev.ondt.zulix.ui.components.WithDeactivation
import dev.ondt.zulix.ui.components.asPress
import dev.ondt.zulix.ui.components.avatarShape
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.holdAreas
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.quietTap
import dev.ondt.zulix.ui.components.rememberNameLinks
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.components.tapAreas
import dev.ondt.zulix.ui.components.tapRipple
import dev.ondt.zulix.ui.content.CollapsibleMessage
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.LocalMessageContext
import dev.ondt.zulix.ui.content.LocalMessageInFeed
import dev.ondt.zulix.ui.content.LocalMessageLongPress
import dev.ondt.zulix.ui.content.LocalWholeParts
import dev.ondt.zulix.ui.content.LongMessage
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.MessageContext
import dev.ondt.zulix.ui.content.MessageLength
import dev.ondt.zulix.ui.content.heldParts
import dev.ondt.zulix.ui.content.rowFocus
import dev.ondt.zulix.ui.content.spokenName
import dev.ondt.zulix.ui.content.wholeParts
import dev.ondt.zulix.ui.history.editHistory
import dev.ondt.zulix.ui.history.editHistoryAction
import dev.ondt.zulix.ui.home.InboxRowHeight
import dev.ondt.zulix.ui.home.menuLabel
import dev.ondt.zulix.ui.theme.MessageStyles
import dev.ondt.zulix.ui.theme.MessageTypography
import dev.ondt.zulix.ui.theme.WEB_EM
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.drawnLine
import dev.ondt.zulix.ui.theme.messageTextStyle
import dev.ondt.zulix.ui.widget.MessageBody
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.min
import kotlin.time.Duration.Companion.seconds

/** 2.5em of the web app's 16px text (--message-box-avatar-height). */
private val AvatarSize = 40.dp

/** To where the text starts: the web app's 3.2857em (--message-box-avatar-column-width). */
private val AvatarColumn = 52.5.dp

/**
 * Above the picture, besides [MessagePadding]. It's in the middle of the sender's line and the first line of text, so that a
 * short message has the same room above and below it. Large text would move it down from the name, so there it has the
 * place it has in the web app, 1.4s from the message's top (message_row.css .message-avatar).
 */
private val AvatarTop: Dp
    @Composable get() {
        val line = ZulixTheme.messageLine
        return if (isLargeFont()) InterelementSpace * 0.4f else ((line * 2 + SenderToContent - AvatarSize) / 2).coerceAtLeast(0.dp)
    }
internal val Gutter = 12.dp

/** The web app's star and bot icon, 1em. They grow with the text, as there. */
private val IconSize @Composable get() = with(LocalDensity.current) { 16.sp.toDp() }

/** To the middle of the first line. */
private val StarTop @Composable get() = with(LocalDensity.current) { 3.sp.toDp() }

/** Before EDITED or MOVED beside a name or text. */
private val NoticeGap = 4.5.dp

/** Before the star of a message without a sender line. */
private val StarGap = 6.dp

/**
 * Between two messages there's 2s, whoever sent them, as in the web app: the last block's bottom
 * margin s and the next message's top padding s (message_row.css .message_content). It keeps that
 * equal to the room between two paragraphs on purpose (rendered_markdown.css p + p), so a run of
 * one-line messages reads like one message of several paragraphs. It's the same in every feed: unlike the web app, there's no
 * more of it below a recipient bar or at the end of its messages (message_header.css .recipient_row).
 */
private val MessagePadding @Composable get() = PaddingValues(horizontal = Gutter, vertical = InterelementSpace)

/**
 * Under the sender's line the web app has s/2 more than between two lines of text: its sender line
 * is a one-line message tall (a 22.4px line and 2s), and the content is pulled up by 1.5s into it
 * (message_row.css .message_sender, .message_content).
 */
private val SenderToContent @Composable get() = InterelementSpace / 2

@Composable
fun MessageRow(
    item: FeedItem.Posted,
    sender: User?,
    length: MessageLength,
    onLongPress: () -> Unit,
    onReact: (Emoji) -> Unit,
    onShowReactors: (Emoji) -> Unit,
    /** "Show more" of a collapsed message. */
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    /** Whether a tap on a reaction adds or removes yours. */
    canReact: Boolean = true,
    statusEmoji: StatusEmoji? = null,
    /** What a tap on EDITED or MOVED opens. */
    history: EditHistoryLink? = null,
    /** Someone is typing an edit of it. */
    isBeingEdited: Boolean = false,
    onOpenReminder: (Reminder) -> Unit = {},
    /** For a tap on the message itself, which otherwise does nothing. */
    onClick: (() -> Unit)? = null,
    /** For two quick taps where a tap does nothing. */
    onDoubleTap: (() -> Unit)? = null,
    /** Whether the button that goes through unread messages is at it now. */
    isFocused: Boolean = false,
    /** How much of the tint of an [AskedMessage] shows. */
    pulse: (() -> Float)? = null,
    /** While messages are being selected, whether this one is. Null otherwise. */
    isSelected: Boolean? = null,
    onSelect: () -> Unit = {},
) {
    // Only the strip shows whether it's been read. All that's on the screen is marked as read at once.
    val shown = rememberWhileSame(item) { it.copy(message = it.message.copy(flags = it.message.flags - MessageFlag.READ)) }
    // They come with a new message, also where that looks the same.
    val longPress by rememberUpdatedState(onLongPress)
    val react by rememberUpdatedState(onReact)
    val showReactors by rememberUpdatedState(onShowReactors)
    val expand by rememberUpdatedState(onExpand)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    val background = if (isSelected == true) MaterialTheme.colorScheme.secondaryContainer else messageBackground(item)
    val wholeParts = LocalMessageChanges.current?.wholeParts
    Box(modifier.fillMaxWidth().wholeParts(wholeParts)) {
        CompositionLocalProvider(LocalWholeParts provides wholeParts) {
            MessageRowContent(
                shown, sender, background,
                onLongPress = remember { { longPress() } },
                onReact = remember { { react(it) } },
                onShowReactors = remember { { showReactors(it) } },
                statusEmoji,
                history = history, onOpenReminder = onOpenReminder, length = length, onExpand = remember { { expand() } },
                canReact = canReact, opensPeople = true, onClick = onClick, isBeingEdited = isBeingEdited, isSelecting = isSelected != null,
                onDoubleTap = if (onDoubleTap == null || onClick != null) null else remember { { doubleTap?.invoke() } },
            )
        }
        UnreadStrip(isShown = !item.message.isRead)
        if (isFocused) FocusedLook()
        if (pulse != null) PulseTint(pulse)
        if (isSelected != null) SelectionBox(shown, isSelected, onSelect)
    }
}

/**
 * While messages are being selected, all of the row is one checkbox. It shows in place of the sender's picture, or of what's in
 * the picture's column beside the first line, so that nothing moves.
 */
@Composable
private fun BoxScope.SelectionBox(item: FeedItem.Posted, isSelected: Boolean, onSelect: () -> Unit) {
    val message = item.message
    val hasPicture = item.showSender || message.isMeMessage
    Box(
        Modifier.matchParentSize().toggleable(isSelected, role = Role.Checkbox) { onSelect() }
            .semantics { contentDescription = "${message.senderName}. ${message.content.plainText}" }
            .padding(start = Gutter, top = InterelementSpace + if (hasPicture) AvatarTop else 0.dp),
    ) {
        Box(Modifier.width(AvatarSize).height(if (hasPicture) AvatarSize else ZulixTheme.messageLine), Alignment.Center) {
            Checkbox(isSelected, onCheckedChange = null)
        }
    }
}

/**
 * An outline around the message that the button that goes through unread ones is at, as on desktop, but inside its row and clear
 * of the [UnreadStrip]. It's around all of a message taller than the screen, so there only its sides show in the middle.
 */
@Composable
private fun BoxScope.FocusedLook() {
    val color = MaterialTheme.colorScheme.primary
    // In a layer of its own, so the message isn't drawn anew as it comes and goes.
    Box(
        Modifier.matchParentSize().graphicsLayer().drawBehind {
            val line = 1.dp.toPx()
            val start = Offset(6.dp.toPx() + line / 2, 2.dp.toPx() + line / 2)
            drawRoundRect(
                color,
                topLeft = start,
                size = Size(size.width - 2 * start.x, size.height - 2 * start.y),
                cornerRadius = CornerRadius(6.dp.toPx() - line / 2),
                style = Stroke(line),
            )
        },
    )
}

/** The web app's strip, in Zulip's violet instead of blue, fading once a message counts as read (message_row.css .fast_fade). */
@Composable
private fun BoxScope.UnreadStrip(isShown: Boolean) {
    val color by animateColorAsState(
        if (isShown) ZulixTheme.colors.unreadStrip else Color.Transparent,
        tween(durationMillis = 300, easing = EaseOut),
        label = "unread",
    )
    // In a layer of its own, so the fade redraws only the strip and not the message.
    Box(
        Modifier.matchParentSize().graphicsLayer().drawBehind {
            drawRect(color, size = Size(3.dp.toPx(), size.height))
        },
    )
}

@Composable
internal fun messageBackground(item: FeedItem.Posted): Color = messageBackground(item.tint.takeUnless { item.isHidden() })

@Composable
private fun messageBackground(tint: MentionTint?): Color = when (tint) {
    MentionTint.GROUP -> ZulixTheme.colors.groupMentionBackground
    MentionTint.YOU -> ZulixTheme.colors.directMentionBackground
    null -> ZulixTheme.colors.messageBackground
}

/**
 * The message as [MessageRow] draws it, for showing it over the feed: always with its sender, all
 * of it however long it is, and without the unread strip. With [isContentHidden], only who sent it and
 * when. A collapsed one stays the bar it is in the feed if [staysCollapsed].
 */
@Composable
internal fun WholeMessage(
    item: FeedItem.Posted,
    sender: User?,
    statusEmoji: StatusEmoji?,
    isContentHidden: Boolean = false,
    staysCollapsed: Boolean = false,
    /** The text keeps the width it has in the row, so its lines break the same, also if the row has no sender. */
    breaksAsRow: Boolean = false,
) = MessageRowContent(
    item.copy(showSender = true),
    sender,
    messageBackground(item),
    onLongPress = {},
    onReact = {},
    onShowReactors = {},
    statusEmoji,
    isCollapsed = staysCollapsed && item.message.isCollapsed,
    isContentHidden = isContentHidden,
    hasRoomForStar = breaksAsRow && !item.showSender && !item.message.isMeMessage,
)

/** Where a message's text starts, for the same message drawn elsewhere to start in the same place. */
internal val BodyTop = HorizontalAlignmentLine(::min)

private fun Modifier.bodyTop() = layout { measurable, constraints ->
    val body = measurable.measure(constraints)
    layout(body.width, body.height, mapOf(BodyTop to 0)) { body.place(0, 0) }
}

@Composable
private fun MessageRowContent(
    item: FeedItem.Posted,
    sender: User?,
    background: Color,
    onLongPress: () -> Unit,
    onReact: (Emoji) -> Unit,
    onShowReactors: (Emoji) -> Unit,
    statusEmoji: StatusEmoji?,
    /** Null shows all of it. */
    length: MessageLength? = null,
    isCollapsed: Boolean = item.message.isCollapsed,
    onExpand: () -> Unit = {},
    history: EditHistoryLink? = null,
    onOpenReminder: (Reminder) -> Unit = {},
    isContentHidden: Boolean = false,
    hasRoomForStar: Boolean = false,
    canReact: Boolean = true,
    /** Whether a tap on the sender or a mention opens the person's card. */
    opensPeople: Boolean = false,
    onClick: (() -> Unit)? = null,
    isBeingEdited: Boolean = false,
    /** Something else is drawn in place of the picture then, and says what the row is. */
    isSelecting: Boolean = false,
    onDoubleTap: (() -> Unit)? = null,
) {
    val message = withPreviewsAsChosen(item.message)
    val isHidden = item.isHidden()
    val environment = LocalContentEnvironment.current
    val openPerson: ((Int) -> Unit)? = if (opensPeople) ({ environment.onOpenPerson(it, message.conversation) }) else null
    val holdAreas = remember { HoldAreas() }
    val longPress = { (holdAreas.atPress() ?: onLongPress)() }
    val tapAreas = remember { TapAreas() }
    val fade = Modifier.fadesInOnceEdited(message.timesEdited)
    Row(
        Modifier
            .fillMaxWidth()
            .background(background)
            .rowFocus(LocalMessageInFeed.current?.rowFocus)
            .combinedClickable(
                onClickLabel = if (onClick != null) stringResource(R.string.search_open_result) else null,
                onClick = onClick ?: {},
                onLongClick = longPress,
                // A tap for something in the message is taken by that first, so it doesn't wait for a second one.
                onDoubleClick = onDoubleTap,
                indication = null,
                interactionSource = null,
            )
            .then(if (isSelecting) Modifier.clearAndSetSemantics {} else Modifier)
            .then(if (openPerson != null) Modifier.partActions(message, isHidden, openPerson) else Modifier)
            .tapAreas(tapAreas)
            .holdAreas(holdAreas)
            .padding(MessagePadding),
    ) {
        val context = MessageContext.of(message.flags, message.conversation.takeIf { opensPeople })
        val currentLongPress by rememberUpdatedState(longPress)
        val pressLink = remember { { currentLongPress() } }
        CompositionLocalProvider(
            LocalMessageContext provides context,
            LocalMessageLongPress provides pressLink,
            LocalTapAreas provides tapAreas,
            LocalHoldAreas provides holdAreas.takeIf { opensPeople },
        ) {
            MessageLayout(
                showSender = item.showSender,
                name = if (isHidden) stringResource(R.string.widget_muted_user) else message.senderName,
                avatarUrl = message.senderAvatarUrl ?: sender?.avatarUrl,
                isBot = sender?.isBot == true && !isHidden,
                isMuted = isHidden,
                sender = sender,
                isGuest = environment.directory.showsGuests && sender?.isGuest == true && !isHidden,
                background = background,
                time = Times.time(message.sentAt, environment.use24HourTime),
                isStarred = message.isStarred,
                notice = when {
                    isHidden -> null
                    item.isSaving -> R.string.edit_saving_notice
                    message.showsEdited -> R.string.edited
                    message.isMoved -> R.string.moved
                    else -> null
                },
                meMessage = message.content.takeIf { message.isMeMessage && !isContentHidden && !isHidden },
                statusEmoji = statusEmoji.takeUnless { isHidden },
                noticeActions = history.takeIf { !item.isSaving }?.let { EditNoticeActions(it, longPress) },
                hasRoomForStar = hasRoomForStar,
                isBeingEdited = isBeingEdited && !isHidden,
                onOpenSender = openPerson?.let { { it(message.senderId) } },
                meModifier = fade,
                hidesPicture = isSelecting,
            ) {
                if (isHidden) {
                    HiddenMessage(Modifier.bodyTop())
                } else if (!message.isMeMessage && !isContentHidden) {
                    val top = (if (item.showSender) Modifier.padding(top = SenderToContent) else Modifier).bodyTop().then(fade)
                    CollapsibleMessage(isCollapsed, onExpand, background, top) {
                        if (length == null) {
                            MessageBody(message, onLongPress)
                        } else {
                            LongMessage(length, background) { MessageBody(message, onLongPress) }
                        }
                    }
                }
                if (item.isFromMuted && !isHidden) HideAgainButton()
                if (!isHidden) ReactionRow(item.reactions, onReact.takeIf { canReact }, onShowReactors)
                if (item.reminders.isNotEmpty()) ReminderMarks(item.reminders, onOpenReminder, longPress)
            }
        }
    }
}

/**
 * An edit that comes while the message shows fades in over a second, as in the web app (message_row.css .fade-in-message), but
 * only the content does. Everything is in its place from the start.
 */
@Composable
private fun Modifier.fadesInOnceEdited(times: Int): Modifier {
    val timesAtFirst = remember { times }
    if (times <= timesAtFirst) return this
    // Invisible in the very frame in which the new content comes.
    val alpha = remember(times) { Animatable(0f) }
    LaunchedEffect(alpha) { alpha.animateTo(1f, tween(EDIT_FADE_TIME)) }
    return graphicsLayer { this.alpha = alpha.value }
}

private const val EDIT_FADE_TIME = 1000

/** For TalkBack, to which the whole message is one thing: the cards and groups that taps on its sender and mentions open, and the menus of what can be held. */
@Composable
private fun Modifier.partActions(message: Message, isHidden: Boolean, onOpen: (Int) -> Unit): Modifier {
    val resources = LocalResources.current
    val unknown = stringResource(R.string.widget_unknown_user)
    val muted = stringResource(R.string.widget_muted_user)
    val environment = LocalContentEnvironment.current
    val directory = environment.directory
    return semantics {
        val mentions = if (isHidden) emptySequence() else MentionedUser.findAll(message.html)
        val mentioned = mentions.mapNotNull { it.groupValues[1].toIntOrNull() }
        val people = (sequenceOf(message.senderId) + mentioned).distinct().take(MAX_PERSON_ACTIONS)
        val groups = if (isHidden) emptySequence() else MentionedGroup.findAll(message.html)
        val groupSheets =
            groups.mapNotNull { it.groupValues[1].toIntOrNull()?.let(directory.userGroups::get) }.distinct().take(MAX_PERSON_ACTIONS)
                .map { group ->
                    CustomAccessibilityAction(resources.getString(R.string.group_open, directory.groupName(group))) {
                        environment.onOpenGroup(group.id, message.conversation)
                        true
                    }
                }
        val parts = if (isHidden) emptyList() else environment.heldParts(message.content).distinct().take(MAX_PART_ACTIONS)
        val partMenus = parts.map { part ->
            CustomAccessibilityAction(resources.getString(R.string.held_options, part.spokenName(resources))) {
                environment.onHold(part)
                true
            }
        }
        customActions = people.map { id ->
            val name = if (isHidden) muted else directory.users[id]?.name ?: if (id == message.senderId) message.senderName else unknown
            CustomAccessibilityAction(resources.getString(R.string.person_open, name)) {
                onOpen(id)
                true
            }
        }.toList() + groupSheets + partMenus
    }
}

/** A person's mention in the HTML; those of groups and of everyone have no number there. */
private val MentionedUser = Regex("data-user-id=\"(\\d+)\"")
private val MentionedGroup = Regex("data-user-group-id=\"(\\d+)\"")

/** A message that mentions a whole team would make a long menu. */
private const val MAX_PERSON_ACTIONS = 8
private const val MAX_PART_ACTIONS = 12

/**
 * [message] without its link previews if you hid them. When that changes, here or on another
 * device, they come or go a frame later, once the feed holds the message in place.
 */
@Composable
private fun withPreviewsAsChosen(message: Message): Message {
    var isHidden by remember { mutableStateOf(message.hidesLinkPreviews) }
    if (isHidden != message.hidesLinkPreviews) {
        val inFeed = LocalMessageInFeed.current
        SideEffect {
            if (!message.isCollapsed) inFeed?.keepInView()
            isHidden = message.hidesLinkPreviews
        }
    }
    return remember(message, isHidden) { if (isHidden) message.copy(content = message.content.withoutLinkPreviews()) else message }
}

/** Opens a message's history. [label] says so. */
class EditHistoryLink(@param:StringRes val label: Int, val open: () -> Unit)

/** For a message whose history you may see. */
@Composable
internal fun editHistoryLink(message: Message, realm: RealmState, onNavigate: (Screen) -> Unit): EditHistoryLink? =
    remember(message, realm.messageRules, onNavigate) {
        if (!realm.canViewEditHistory(message)) return@remember null
        EditHistoryLink(editHistoryAction(message, realm)) { onNavigate(message.editHistory()) }
    }

/** What a message's label does: a tap opens its history, and a long press the message's menu. */
private class EditNoticeActions(val history: EditHistoryLink, val onLongPress: () -> Unit)

/**
 * "EDITED", "MOVED", or "SAVING" while an edit is on its way, as the web app's .message_edit_notice (message_row.css): small, the text's
 * color at half opacity, on one line, cut short with an ellipsis where there's no room. It takes
 * no more room than its text, but taps around it count too: Compose gives anything clickable a
 * touch area of 48dp where nothing else is. With [fits], for the avatar's column, large text gets
 * smaller instead of being cut short.
 */
@Composable
private fun EditNotice(@StringRes text: Int, actions: EditNoticeActions?, modifier: Modifier, fits: Boolean = false) = Text(
    stringResource(text),
    if (actions == null) {
        modifier
    } else {
        val presses = remember { MutableInteractionSource() }
        modifier.tapArea(actions.history.open, presses).combinedClickable(
            presses,
            indication = null,
            role = Role.Button,
            onClickLabel = stringResource(actions.history.label),
            onLongClick = actions.onLongPress,
            onClick = actions.history.open,
        ).tapRipple(presses)
    },
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    softWrap = false,
    autoSize = if (fits) {
        TextAutoSize.StepBased(minFontSize = 4.sp, maxFontSize = MessageStyles.notice.fontSize, stepSize = 0.5.sp)
    } else {
        null
    },
    style = MessageStyles.notice,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The web app's three dots for someone typing an edit (message_row.css .message-editing-animation), each a little after the last. */
@Composable
private fun EditingDots(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.being_edited)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val part by rememberInfiniteTransition("editing").animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(DOTS_TIME, easing = LinearEasing)),
        label = "dots",
    )
    Canvas(modifier.size(DotsWidth, DotSize * 2).semantics { contentDescription = label }) {
        val radius = DotSize.toPx() / 2
        repeat(3) { dot ->
            // From nothing to full and back, going up a little.
            val height = 1 - abs(2 * ((part - dot * 0.2f + 1) % 1) - 1)
            val x = if (layoutDirection == LayoutDirection.Rtl) 2 - dot else dot
            val center = Offset(radius + x * (size.width / 2 - radius), size.height - radius - height * radius)
            drawCircle(color, radius, center, alpha = height)
        }
    }
}

private const val DOTS_TIME = 1000
private val DotSize = 4.5.dp
private val DotsWidth = 20.dp

/**
 * The time is at the right edge of the sender's line, with a star to its left, as in
 * the web app. Unlike there, messages that don't repeat the sender have no time: it
 * would need a column of its own, and on a phone the text needs that width more.
 *
 * Where it was edited or moved, "EDITED" or "MOVED" goes where the web app puts it (message_body.hbs,
 * message_row.css): next to the sender's name; after the text of a /me message; and for a
 * message without a sender line, in the avatar's column, in the middle of its first line.
 */
@Composable
private fun MessageLayout(
    showSender: Boolean,
    name: String,
    avatarUrl: String?,
    isBot: Boolean,
    time: String,
    isStarred: Boolean,
    /** EDITED, MOVED or SAVING. */
    @StringRes notice: Int?,
    meMessage: MessageContent?,
    /** Leaves what's in the picture's column out, but not its room. */
    hidesPicture: Boolean = false,
    /** For the text of a /me message. */
    meModifier: Modifier = Modifier,
    statusEmoji: StatusEmoji? = null,
    noticeActions: EditNoticeActions? = null,
    /** Leaves the room beside the text that the star takes in a message without a sender line. */
    hasRoomForStar: Boolean = false,
    isMuted: Boolean = false,
    /** Dots move in the notice's place then. Not in a /me message, whose text would wrap differently for them. */
    isBeingEdited: Boolean = false,
    /** For showing that their account is deactivated, on the message's [background]. */
    sender: User? = null,
    background: Color = Color.Unspecified,
    /** Whether "(guest)" is after the name. */
    isGuest: Boolean = false,
    /** What a tap on the picture and the name does. */
    onOpenSender: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = ZulixTheme.colors
    Row {
        if (showSender || meMessage != null) {
            val picture = Modifier.opensSender(onOpenSender) { tapRipple(it, room = PaddingValues(), shape = avatarShape(AvatarSize)) }
            // The room below matters only for a /me message, which has no line under the first.
            Box(Modifier.padding(vertical = AvatarTop).then(if (hidesPicture) Modifier.alpha(0f) else Modifier)) {
                if (isMuted) {
                    MutedSenderPicture(AvatarSize, picture)
                } else {
                    WithDeactivation(sender, background) { Avatar(avatarUrl?.let { absoluteUrl(it) }, AvatarSize, picture) }
                }
            }
            Spacer(Modifier.width(AvatarColumn - AvatarSize))
        } else {
            // The web app's "edited" grid area: centered on the first line, with 5.5px to spare at its end.
            Box(Modifier.width(AvatarColumn).height(ZulixTheme.messageLine).padding(end = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (hidesPicture) {
                    // Its room is taken.
                } else if (isBeingEdited) {
                    EditingDots()
                } else if (notice != null) {
                    EditNotice(notice, noticeActions, Modifier, fits = true)
                }
            }
        }
        CompositionLocalProvider(LocalTextStyle provides messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)) {
            Column(Modifier.weight(1f)) {
                if (showSender || meMessage != null) {
                    Row(if (meMessage != null) Modifier.padding(top = meMessageTop()).bodyTop() else Modifier) {
                        if (meMessage != null) {
                            MeLine(notice, noticeActions, Modifier.weight(1f).alignByBaseline()) {
                                Box(meModifier) { MessageContentView(meMessage.withoutMeCommand(name)) }
                            }
                        } else {
                            // The name gets what the rest leaves, down to nothing: the picture opens the person's card too.
                            Row(Modifier.weight(1f).alignByBaseline()) {
                                Text(
                                    name,
                                    Modifier.weight(1f, fill = false).alignByBaseline().opensSender(onOpenSender) { tapRipple(it) },
                                    fontWeight = FontWeight.Bold,
                                    // The web app's .user-name.muted.
                                    color = if (isMuted) colors.mutedSender else colors.textStrong,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isGuest) GuestMark(Modifier.alignByBaseline(), color = colors.textStrong)
                                if (statusEmoji != null) {
                                    // Beside a sender the web app adds 3px to the emoji's own (.sender_name's column-gap).
                                    StatusEmojiView(
                                        statusEmoji,
                                        Modifier.align(Alignment.CenterVertically).padding(start = 3.5.dp),
                                        fontSize = messageTextStyle.fontSize * WEB_EM,
                                    )
                                }
                                if (isBot) {
                                    AppIcon(
                                        R.drawable.ic_bot,
                                        Modifier.align(Alignment.CenterVertically).padding(start = 5.5.dp),
                                        IconSize,
                                        colors.botIcon,
                                    )
                                }
                                if (isBeingEdited) {
                                    EditingDots(Modifier.align(Alignment.CenterVertically).padding(start = NoticeGap))
                                } else if (notice != null) {
                                    EditNotice(notice, noticeActions, Modifier.padding(start = NoticeGap).alignByBaseline())
                                }
                            }
                        }
                        if (isStarred) {
                            AppIcon(
                                R.drawable.ic_star_filled,
                                Modifier.padding(start = 8.dp, top = StarTop),
                                IconSize,
                                colors.star,
                                stringResource(R.string.starred),
                            )
                        }
                        Text(
                            time,
                            Modifier.padding(start = 8.dp).alignByBaseline(),
                            maxLines = 1,
                            style = MessageStyles.time,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (hasRoomForStar && isStarred) {
                    Column(Modifier.padding(end = IconSize + StarGap)) { content() }
                } else {
                    content()
                }
            }
        }
        if (!showSender && meMessage == null &&
            isStarred
        ) {
            AppIcon(R.drawable.ic_star_filled, Modifier.padding(start = StarGap, top = StarTop), IconSize, colors.star)
        }
    }
}

/** A tap opens the sender's card, if [onOpen] does, and shows a [ripple]. A long press is the row's, as everywhere on it. */
@Composable
private fun Modifier.opensSender(onOpen: (() -> Unit)?, ripple: @Composable Modifier.(InteractionSource) -> Modifier): Modifier {
    if (onOpen == null) return this
    val presses = remember { MutableInteractionSource() }
    val press = remember(presses) { presses.asPress() }
    return tapArea(onOpen, presses).quietTap(press) { onOpen }.ripple(presses)
}

/**
 * As desktop's me-messages (message_row.css .is-me-message: the avatar's line-height is its
 * height, and the text and time sit on that line's baseline): the first line is centered on the
 * avatar, with the time beside it, and any more lines go on below.
 */
@Composable
private fun meMessageTop(): Dp = AvatarTop + ((AvatarSize - ZulixTheme.messageLine) / 2).coerceAtLeast(0.dp)

/**
 * The [text] of a /me message with its [notice] beside it. Where large text or a narrow window
 * leaves few letters to a line, the notice goes below a [text] that needs the whole line, so that
 * it doesn't squeeze it into a column of single words.
 */
@Composable
private fun MeLine(@StringRes notice: Int?, noticeActions: EditNoticeActions?, modifier: Modifier, text: @Composable () -> Unit) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    if (windowWidth < IconSize * 15) {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(NoticeGap)) {
            Box(Modifier.alignByBaseline()) { text() }
            if (notice != null) EditNotice(notice, noticeActions, Modifier.alignByBaseline())
        }
    } else {
        Row(modifier) {
            Box(Modifier.weight(1f, fill = false).alignByBaseline()) { text() }
            if (notice != null) EditNotice(notice, noticeActions, Modifier.padding(start = NoticeGap).alignByBaseline())
        }
    }
}

/** A /me message on its own, outside a feed. A tap on it is one on its [sender]. */
@Composable
internal fun MeMessage(
    sender: String,
    avatarUrl: String?,
    content: MessageContent,
    modifier: Modifier = Modifier,
    onOpenSender: () -> Unit,
) = Box(modifier.quietTap { onOpenSender }) {
    MessageLayout(
        showSender = true,
        name = sender,
        avatarUrl,
        isBot = false,
        time = "",
        isStarred = false,
        notice = null,
        meMessage = content,
    ) {}
}

/** "/me waves" reads as "**Name** waves". */
private fun MessageContent.withoutMeCommand(name: String): MessageContent {
    val first = blocks.firstOrNull() as? Block.Paragraph ?: return this
    val text = first.inlines.firstOrNull() as? Inline.Text ?: return this
    val rest = text.text.removePrefix("/me").trimStart()
    val inlines = listOf(Inline.Styled(Inline.Style.BOLD, listOf(Inline.Text(name))), Inline.Text(" $rest")) + first.inlines.drop(1)
    return MessageContent(listOf(Block.Paragraph(inlines)) + blocks.drop(1))
}

/** After how long a message on its way says so (compose.ts). */
private val SLOW_SEND = 5.seconds

@Composable
fun OutgoingRow(
    item: FeedItem.Outgoing,
    self: User?,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
    statusEmoji: StatusEmoji? = null,
) {
    val message: OutgoingMessage = item.message
    val environment = LocalContentEnvironment.current
    val rendering = item.rendering
    val background = messageBackground(item.tint)
    val error = message.error
    // As in the web app, only what takes long says so.
    var isSlow by remember { mutableStateOf(false) }
    if (error == null) {
        LaunchedEffect(Unit) {
            isSlow = false
            delay(SLOW_SEND)
            isSlow = true
        }
    }
    Row(modifier.fillMaxWidth().background(background).padding(MessagePadding)) {
        // What isn't shown as it will be is grayed out.
        val alpha = if (error == null && rendering == null) 0.55f else 1f
        val meMessage = when {
            !message.isMeMessage -> null
            rendering != null -> rendering.content
            else -> MessageContent(listOf(Block.Paragraph(listOf(Inline.Text(message.content)))))
        }
        MessageLayout(
            item.showSender, self?.name.orEmpty(), self?.avatarUrl, isBot = false,
            // It takes room beside a /me message, which would wrap differently without it.
            time = if (rendering == null) "" else Times.time(message.writtenAt, environment.use24HourTime),
            isStarred = false,
            notice = if (isSlow && error == null) R.string.sending_notice else null,
            meMessage, meModifier = Modifier.alpha(alpha), statusEmoji = statusEmoji,
            isGuest = environment.directory.showsGuests && self?.isGuest == true,
        ) {
            val top = Modifier.padding(top = if (item.showSender) SenderToContent else 0.dp)
            if (meMessage == null && rendering != null) {
                CompositionLocalProvider(LocalMessageContext provides MessageContext.of(rendering.flags)) {
                    LongMessage(remember { MessageLength(isCondensed = true, wasUnread = false) }, background, top) {
                        MessageContentView(rendering.content)
                    }
                }
            } else if (meMessage == null) {
                Text(message.content, top.alpha(alpha))
            }
            if (error != null) {
                Text(
                    stringResource(R.string.send_failed, errorMessage(error)),
                    style = MessageTypography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                val button = MessageTypography.labelLarge
                Row {
                    TextButton(onRetry) { Text(stringResource(R.string.retry), style = button) }
                    TextButton(onDiscard) { Text(stringResource(R.string.discard), style = button) }
                }
            }
        }
    }
}

/**
 * The height of a [RecipientHeader], also of the one stuck to the top: as high as a line in the Inbox. It grows with the text.
 * Large text has two lines in every one of them.
 */
internal val RecipientBarHeight: Dp
    @Composable get() {
        val line = RecipientBarText.drawnLine(LocalDensity.current)
        return if (isLargeFont()) line * 2 + 22.dp else maxOf(InboxRowHeight, line)
    }

/** How a [RecipientHeader] looks, and the bars like it above other messages. */
@Composable
internal fun Modifier.topicBar(): Modifier = background(ZulixTheme.colors.topicBar)

/** Names the conversation below it. Only the channel's icon has the channel's color. Tap to open it at the message below. */
@Composable
fun RecipientHeader(
    conversation: Conversation,
    date: LocalDate,
    realm: RealmState,
    showChannel: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onDateClick: (() -> Unit)? = null,
    onHold: (() -> Unit)? = null,
    /** Where in the topic's name a search found its words. */
    matches: List<IntRange> = emptyList(),
) {
    val holdLabel = stringResource(conversation.menuLabel)
    // Without a tap of its own it's only a picture of a bar.
    val links = if (onClick == null) null else rememberNameLinks(conversation, realm)
    CompositionLocalProvider(LocalNameLinks provides links) {
        ConversationLine(
            conversation,
            realm,
            modifier.fillMaxWidth().topicBar()
                .then(if (onClick != null) Modifier.holdable(holdLabel, onHold, onClick = onClick) else Modifier)
                .then(if (links != null) Modifier.tapAreas(links.areas) else Modifier)
                .height(RecipientBarHeight).padding(start = Gutter),
            showsChannel = showChannel,
            matches = matches,
            // All the bars are as high, as the one stuck to the top takes any of their places.
            topicLines = 1,
        ) {
            // As high as the bar and up to its end, to be easy to hit.
            val presses = remember { MutableInteractionSource() }
            Box(Modifier.dateClickable(presses, onDateClick, holdLabel, onHold).fillMaxHeight().padding(end = Gutter), Alignment.Center) {
                Text(
                    dayName(date),
                    Modifier.tapRipple(presses),
                    style = MessageTypography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Modifier.dateClickable(
    presses: MutableInteractionSource,
    onClick: (() -> Unit)?,
    holdLabel: String? = null,
    onHold: (() -> Unit)? = null,
): Modifier = if (onClick == null) {
    this
} else {
    combinedClickable(
        presses,
        indication = null,
        role = Role.Button,
        onClickLabel = stringResource(R.string.scroll_to),
        onLongClickLabel = holdLabel,
        onLongClick = onHold,
        onClick = onClick,
    )
}

/**
 * As in the web app, a little larger than the messages: 1.0714em of the base on a 1.2 line
 * (message_header.css .message-header-contents), so 17sp there and 16sp in Roboto, on 20.5sp.
 */
internal val RecipientBarText = MessageTypography.bodyLarge.copy(lineHeight = 20.5.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun DateDivider(item: FeedItem.Date, onClick: () -> Unit) = Box {
    Row(
        Modifier.fillMaxWidth().background(ZulixTheme.colors.messageBackground).padding(horizontal = Gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val presses = remember { MutableInteractionSource() }
        HorizontalDivider(Modifier.weight(1f))
        Text(
            dayName(item.date),
            Modifier.dateClickable(presses, onClick).padding(horizontal = 10.dp, vertical = 10.dp).tapRipple(presses),
            style = MessageTypography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
    UnreadStrip(isShown = item.followsUnread && !item.below.message.isRead)
}

/** Where you subscribed or unsubscribed, with the look of [DateDivider]. */
@Composable
internal fun SubscriptionDivider(isSubscribed: Boolean) = Row(
    Modifier.fillMaxWidth().background(ZulixTheme.colors.messageBackground).padding(horizontal = Gutter),
    verticalAlignment = Alignment.CenterVertically,
) {
    HorizontalDivider(Modifier.weight(1f))
    Text(
        stringResource(if (isSubscribed) R.string.feed_subscribed else R.string.feed_unsubscribed),
        Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
        style = MessageTypography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    HorizontalDivider(Modifier.weight(1f))
}

@Composable
private fun dayName(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> Times.shortDate(date, today)
    }
}
