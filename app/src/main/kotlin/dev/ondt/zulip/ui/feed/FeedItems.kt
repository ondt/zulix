package dev.ondt.zulip.ui.feed

import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.core.model.Message
import dev.ondt.zulip.core.session.OutgoingMessage
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.ui.Times
import java.time.LocalDate

sealed interface FeedItem {
    val key: Any

    data class Recipient(val conversation: Conversation, val date: LocalDate, val firstMessageId: Long) : FeedItem {
        override val key get() = "recipient$firstMessageId"
    }
    data class Date(val date: LocalDate, val firstMessageId: Long) : FeedItem {
        override val key get() = "date$firstMessageId"
    }
    /** [showSender] is false when it would repeat the message above. */
    data class Posted(val message: Message, val showSender: Boolean, val reactions: List<ReactionChip> = emptyList()) : FeedItem {
        override val key get() = message.id
    }
    data class Outgoing(val message: OutgoingMessage, val showSender: Boolean) : FeedItem {
        override val key get() = message.localId
    }
}

/**
 * Lays out messages the way the web app groups them, newest first because the
 * list is drawn from the bottom up. [showRecipients] is for feeds that mix conversations.
 */
fun feedItems(
    messages: List<Message>, outgoing: List<OutgoingMessage>, showRecipients: Boolean, realm: RealmState,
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
        val showSender = isNewDay || isNewRecipient || previous?.senderId != message.senderId || previous.isMeMessage
        items += FeedItem.Posted(message, showSender, message.reactionChips(realm))
        previous = message
    }
    outgoing.forEachIndexed { index, message ->
        items += FeedItem.Outgoing(message, showSender = index == 0 && previous?.senderId != realm.selfUserId)
    }
    return items.asReversed()
}
