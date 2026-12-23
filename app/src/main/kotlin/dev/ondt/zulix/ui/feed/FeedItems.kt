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

    /** Whether a message is the last of its run, or null for what isn't a message. */
    val isBottomEdge: Boolean? get() = null

    data class Recipient(val conversation: Conversation, val date: LocalDate, val firstMessageId: Long) : FeedItem {
        override val key get() = "recipient$firstMessageId"
    }
    data class Date(val date: LocalDate, val firstMessageId: Long) : FeedItem {
        override val key get() = "date$firstMessageId"
    }

    /**
     * [showSender] is false when it would repeat the message above. Messages in such a
     * run stay close together, with more room at its [isTopEdge] and [isBottomEdge]. [tint] is
     * the background a mention gives it.
     */
    data class Posted(
        val message: Message,
        val showSender: Boolean,
        val reactions: List<ReactionChip> = emptyList(),
        val isTopEdge: Boolean = showSender,
        override val isBottomEdge: Boolean = true,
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
    data class Outgoing(val message: OutgoingMessage, val showSender: Boolean, override val isBottomEdge: Boolean = true) : FeedItem {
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
    for (message in messages) {
        val day = Times.day(message.sentAt)
        val isNewDay = previous == null || Times.day(previous.sentAt) != day
        val isNewRecipient = showRecipients && previous?.conversation != message.conversation
        when {
            isNewRecipient -> items += FeedItem.Recipient(message.conversation, day, message.id)
            isNewDay -> items += FeedItem.Date(day, message.id)
        }
        val showSender = separate || isNewDay || isNewRecipient || previous?.senderId != message.senderId || previous.isMeMessage
        items += FeedItem.Posted(
            message,
            showSender,
            message.reactionChips(realm),
            tint = message.mentionTint(realm.selfUserId) { it in realm.channels },
            isSaving = message.id in saving,
            reminders = realm.remindersFor(message.id),
            isFromMuted = message.senderId in realm.mutedUserIds,
            hasLineAbove = separate && !isNewDay && !isNewRecipient,
        )
        previous = message
    }
    outgoing.forEachIndexed { index, message ->
        // The same rule as above, so nothing moves once the server confirms the message.
        val showSender = if (index > 0) {
            outgoing[index - 1].isMeMessage
        } else {
            previous?.senderId != realm.selfUserId || previous.isMeMessage
        }
        items += FeedItem.Outgoing(message, showSender, isBottomEdge = index == outgoing.lastIndex)
    }
    for (index in items.indices) {
        val item = items[index] as? FeedItem.Posted ?: continue
        val above = items.getOrNull(index - 1) as? FeedItem.Posted
        val below = items.getOrNull(index + 1)
        val continuesBelow = (below is FeedItem.Posted && !below.showSender) || (below is FeedItem.Outgoing && !below.showSender)
        // A mention's tint has edges of its own, even in the middle of a run.
        val tint = item.tint
        items[index] = item.copy(
            isTopEdge = item.showSender || (tint != null && above?.tint != tint),
            isBottomEdge = !continuesBelow || (tint != null && (below as? FeedItem.Posted)?.tint != tint),
        )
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
