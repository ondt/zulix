package dev.ondt.zulix.ui.feed

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.MentionTint
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.mentionTint
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import java.time.LocalDate

sealed interface FeedItem {
    val key: Any

    /** [firstMessageId] is null above messages that are still on their way, the first of which is [firstLocalId]. */
    data class Recipient(
        val conversation: Conversation,
        val date: LocalDate,
        val firstMessageId: Long?,
        val firstLocalId: String? = null,
    ) : FeedItem {
        override val key get() = "recipient${firstMessageId ?: firstLocalId}"
    }

    /**
     * The line above the first message of a day, [below]. As in the web app it has that message's unread strip too, but not
     * above the first of several unread ones ([followsUnread], message_row.css .recipient_row). Unlike there, it
     * has a mention's background only when [above], the message right above it if there is one, has the same.
     */
    data class Date(val date: LocalDate, val above: Posted?, val below: Posted, val followsUnread: Boolean) : FeedItem {
        val firstMessageId get() = below.message.id
        override val key get() = "date$firstMessageId"
    }

    /**
     * [showSender] is false when it would repeat the message above. [tint] is
     * the background a mention gives it.
     */
    data class Posted(
        val message: Message,
        val showSender: Boolean,
        val reactions: List<ReactionChip> = emptyList(),
        /** The first message below a [Recipient]. */
        val isBelowBar: Boolean = false,
        val tint: MentionTint? = null,
        /** An edit of yours is on its way to the server. */
        val isSaving: Boolean = false,
        /** Yours for this message, the next one first. */
        val reminders: List<Reminder> = emptyList(),
        /** You muted who sent it, so it's hidden until you reveal it: see [isHidden]. */
        val isFromMuted: Boolean = false,
        /** A line parts it from the message above, which isn't the one it followed in the conversation. */
        val hasLineAbove: Boolean = false,
    ) : FeedItem {
        override val key get() = message.id
    }
    data class Outgoing(val message: OutgoingMessage, val showSender: Boolean, val isBelowBar: Boolean = false) : FeedItem {
        override val key get() = message.localId
    }
}

/**
 * Lays out messages the way the web app groups them, newest first because the
 * list is drawn from the bottom up. [showRecipients] is for feeds that mix conversations.
 */
fun feedItems(
    messages: List<Message>,
    outgoing: List<OutgoingMessage>,
    showRecipients: Boolean,
    realm: RealmState,
    /** The messages with an edit on its way. */
    saving: Set<Long> = emptySet(),
    /** For messages that leave out others between them: each says who sent it. */
    separate: Boolean = false,
): List<FeedItem> {
    val items = ArrayList<FeedItem>(messages.size + outgoing.size + 8)
    var previous: Message? = null
    var above: FeedItem.Posted? = null
    // Among the messages under the same bar.
    var followsUnread = false
    for (message in messages) {
        val day = Times.day(message.sentAt)
        val isNewDay = previous == null || Times.day(previous.sentAt) != day
        val isNewRecipient = showRecipients && previous?.conversation != message.conversation
        val showSender = separate || isNewDay || isNewRecipient || previous?.senderId != message.senderId || previous.isMeMessage
        val posted = FeedItem.Posted(
            message,
            showSender,
            message.reactionChips(realm),
            isBelowBar = isNewRecipient,
            tint = message.mentionTint(realm.selfUserId) { it in realm.channels },
            isSaving = message.id in saving,
            reminders = realm.remindersFor(message.id),
            isFromMuted = message.senderId in realm.mutedUserIds,
            hasLineAbove = separate && !isNewDay && !isNewRecipient,
        )
        if (isNewRecipient) followsUnread = false
        when {
            isNewRecipient -> items += FeedItem.Recipient(message.conversation, day, message.id)
            isNewDay -> items += FeedItem.Date(day, above, posted, followsUnread)
        }
        items += posted
        if (!message.isRead) followsUnread = true
        previous = message
        above = posted
    }
    outgoing.forEachIndexed { index, message ->
        // The same rule as above, so nothing moves once the server confirms the message.
        val before = if (index > 0) outgoing[index - 1].conversation else previous?.conversation
        val isNewRecipient = showRecipients && before != message.conversation
        val showSender = isNewRecipient || if (index > 0) {
            outgoing[index - 1].isMeMessage
        } else {
            previous?.senderId != realm.selfUserId || previous.isMeMessage
        }
        if (isNewRecipient) items += FeedItem.Recipient(message.conversation, LocalDate.now(), null, message.localId)
        items += FeedItem.Outgoing(message, showSender, isNewRecipient)
    }
    return items.asReversed()
}

/**
 * [next], with each item that equals one in [previous] replaced by that earlier instance. Compose
 * compares the core types in a row's parameters by identity, so only the rows that changed recompose.
 */
fun reuseUnchanged(previous: List<FeedItem>, next: List<FeedItem>): List<FeedItem> {
    if (previous.isEmpty()) return next
    val byKey = HashMap<Any, FeedItem>(previous.size * 2)
    for (item in previous) byKey[item.key] = item
    return next.map { item -> byKey[item.key]?.takeIf { it == item } ?: item }
}

/** What the server will decide once it has the message. */
val OutgoingMessage.isMeMessage get() = content.startsWith("/me ")
