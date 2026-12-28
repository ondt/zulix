package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.ondt.zulix.core.content.LocalRendering
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.MentionTint
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.mentionTint
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.withoutUnreads
import kotlinx.collections.immutable.persistentHashMapOf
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
     * above the first of several unread ones ([followsUnread], message_row.css .recipient_row). Its background is always a
     * plain message's, also above a mention, unlike there.
     */
    data class Date(val date: LocalDate, val below: Posted, val followsUnread: Boolean) : FeedItem {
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
        val tint: MentionTint? = null,
        /** An edit of yours is on its way to the server. */
        val isSaving: Boolean = false,
        /** Yours for this message, the next one first. */
        val reminders: List<Reminder> = emptyList(),
        /** You muted who sent it, so it's hidden until you reveal it: see [isHidden]. */
        val isFromMuted: Boolean = false,
    ) : FeedItem {
        override val key get() = message.id
    }

    /**
     * The line where you subscribed to the channel or unsubscribed from it, below the message [aboveId]. That's also its
     * [key], so that it stays as it is when the first message after it comes.
     */
    data class Subscription(val isSubscribed: Boolean, val aboveId: Long, val day: LocalDate) : FeedItem {
        override val key get() = "subscription$aboveId"
    }

    /** [rendering] is null where only the server can tell how it will look. Then it's shown as it was written. */
    data class Outgoing(
        val message: OutgoingMessage,
        val showSender: Boolean,
        val rendering: LocalRendering? = null,
        val tint: MentionTint? = null,
    ) : FeedItem {
        override val key get() = message.localId
    }
}

/**
 * Lays out messages the way the web app groups them, newest first because the
 * list is drawn from the bottom up. [showRecipients] is for feeds that mix conversations.
 *
 * In one channel's feed, a line shows where you subscribed or unsubscribed. As in the web app (message_list_view.ts
 * get_possible_group_subscription_markers), the messages tell: each says whether you got it when it was sent. A moved one
 * says that of where it was sent, so it's passed over.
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
    /** Whether all messages are of one channel. */
    isOneChannel: Boolean = false,
    /** Whether you're subscribed to that channel by now, and [messages] go on to the newest. */
    endsSubscribed: Boolean = false,
): List<FeedItem> {
    val items = ArrayList<FeedItem>(messages.size + outgoing.size + 8)
    var previous: Message? = null
    // Whether you weren't subscribed as the last message that tells was sent.
    var wasAway: Boolean? = null
    // Among the messages under the same bar.
    var followsUnread = false
    for (message in messages) {
        val day = Times.day(message.sentAt)
        val isNewDay = previous == null || Times.day(previous.sentAt) != day
        val isNewRecipient = showRecipients && previous?.conversation != message.conversation
        val showSender = separate || isNewDay || isNewRecipient || previous?.senderId != message.senderId || previous.isMeMessage ||
            // Also where you subscribed or unsubscribed, as in the web app.
            previous.isHistorical != message.isHistorical
        val posted = FeedItem.Posted(
            message,
            showSender,
            message.reactionChips(realm),
            tint = message.mentionTint(realm.selfUserId) { it in realm.channels },
            isSaving = message.id in saving,
            reminders = realm.remindersFor(message.id),
            isFromMuted = message.senderId in realm.mutedUserIds,
        )
        if (isOneChannel && !message.isMoved) {
            if (wasAway != null && wasAway != message.isHistorical && previous != null) {
                items += FeedItem.Subscription(wasAway, previous.id, Times.day(previous.sentAt))
            }
            wasAway = message.isHistorical
        }
        if (isNewRecipient) followsUnread = false
        when {
            isNewRecipient -> items += FeedItem.Recipient(message.conversation, day, message.id)
            isNewDay -> items += FeedItem.Date(day, posted, followsUnread)
        }
        items += posted
        if (!message.isRead) followsUnread = true
        previous = message
    }
    if (isOneChannel && endsSubscribed && wasAway == true && previous != null) {
        items += FeedItem.Subscription(true, previous.id, Times.day(previous.sentAt))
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
        val rendering = message.rendering.value
        val tint = rendering?.let { shown ->
            mentionTint(shown.flags, message.conversation, realm.selfUserId, { it in realm.channels }) { shown.content }
        }
        items += FeedItem.Outgoing(message, showSender, rendering, tint)
    }
    return items.asReversed()
}

/**
 * [next], with each item that equals one in [previous] replaced by that earlier instance. Compose
 * compares the core types in a row's parameters by identity, so only the rows that changed recompose, and none if it's the
 * same list.
 */
fun reuseUnchanged(previous: List<FeedItem>, next: List<FeedItem>): List<FeedItem> {
    if (previous.isEmpty()) return next
    val byKey = HashMap<Any, FeedItem>(previous.size * 2)
    for (item in previous) byKey[item.key] = item
    val items = next.map { item -> byKey[item.key]?.takeIf { it == item } ?: item }
    return if (items.size == previous.size && items.indices.all { items[it] === previous[it] }) previous else items
}

/** [value] as it was before, for as long as [what] of it stays equal, so that nothing is composed again for the rest of it. */
@Composable
internal fun <T> rememberWhileSame(value: T, what: (T) -> Any?): T {
    val last = remember { mutableListOf(value) }
    if (last[0] !== value && what(last[0]) != what(value)) last[0] = value
    return last[0]
}

/** [realm] for rows that don't show its unread counts, which change all the time. */
@Composable
internal fun rememberRealmOfRows(realm: RealmState): RealmState = rememberWhileSame(realm, RealmState::withoutUnreads)

/** The same for rows that show nothing of a channel either, such as its color, which you may be trying out over them. */
@Composable
internal fun rememberRealmWithoutChannels(realm: RealmState): RealmState =
    rememberWhileSame(realm) { it.withoutUnreads().copy(channels = persistentHashMapOf()) }

/** What the server will decide once it has the message. */
val OutgoingMessage.isMeMessage get() = rendering.value?.isMeMessage ?: content.startsWith("/me ")
