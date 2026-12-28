package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reaction
import kotlinx.serialization.Serializable

/** Someone who wrote in a conversation, with the ID of their newest saved message there. */
data class ConversationSender(val conversation: Conversation, val senderId: Int, val newestId: Long)

/** A message with its reactions, for counting the emoji you use. */
data class ReactedMessage(val id: Long, val conversation: Conversation, val reactions: List<Reaction>)

/**
 * How far the continuous history goes, which is what fetching older messages and pruning work
 * from. IDs are the server's message IDs, which grow with time.
 */
@Serializable
data class HistoryMeta(
    /**
     * Every message from this ID up to the newest is saved, as of the last time the app was
     * connected. 0 means from the very first message.
     */
    val from: Long,
    /** Whether the history goes back as far as the limits ask, so there's nothing older to fetch. */
    val isComplete: Boolean = false,
    /** Messages saved before a gap the app hasn't filled in yet. Older than [from]. */
    val older: Stretch? = null,
    /**
     * Saved messages that may have changed while no event queue was there to say so, and
     * that haven't been fetched again since. Null when every saved message is known current.
     */
    val unchecked: Unchecked? = null,
    /** When the history was last pruned, in milliseconds. 0 if it never was. */
    val prunedAt: Long = 0,
    /**
     * By narrow ([NarrowKey]) whose oldest message a fetch reached: whether the organization's plan leaves out older ones. Empty where
     * it never did.
     */
    val limited: Map<String, Boolean> = emptyMap(),
)

/** Every message from [first] to [last] is saved. */
@Serializable
data class Stretch(val first: Long, val last: Long, val isComplete: Boolean)

/** The saved messages from [first] to [last], by ID, need fetching again. */
@Serializable
data class Unchecked(val first: Long, val last: Long)

/**
 * The account's event queues on the server, so a later start can fetch the events it missed
 * while the app wasn't running.
 */
@Serializable
data class SavedQueues(
    /** The server's feature level when it was last asked, which decides how long a queue may last. */
    val featureLevel: Int? = null,
    /** The queue in use. */
    val live: SavedQueue? = null,
    /** Queues of earlier runs whose events aren't in the history yet, oldest first. */
    val draining: List<SavedQueue> = emptyList(),
    /** The channels you were in, so that after a gap the store knows which you were in all along. */
    val subscribed: Set<Int>? = null,
    /**
     * An answer with their events is being taken in. If a start finds this, the app died of it, or was killed in that
     * moment, so it must not take in the same events again.
     */
    val isTakingIn: Boolean = false,
)

@Serializable
data class SavedQueue(
    val id: String,
    /** The last event applied to the history. */
    val lastEventId: Long,
    /** How long the server keeps the queue while nobody asks, as it said when it was made. */
    val timeoutSeconds: Int,
    /** When the app last heard from it, in milliseconds since 1970 by the phone's clock. */
    val polledAt: Long,
    /**
     * The journal ([MessageDb.journal]) has every event after this one, up to [lastEventId], that may change the account's
     * state. Only [MessageStore.saveQueues] sets it.
     */
    val journalFrom: Long = lastEventId,
)

/** Which rows a query of a narrow's messages finds. */
sealed interface RowFilter {
    /** By [MessageCodec.key]. */
    data class InConversation(val key: String) : RowFilter
    data class InChannel(val channelId: Int) : RowFilter
    data object Mentions : RowFilter
    data object Starred : RowFilter

    /** Messages of [senderId] with reactions. */
    data class Reactions(val senderId: Int) : RowFilter
    data class SentBy(val senderId: Int) : RowFilter
    data object AllDirect : RowFilter
    data object All : RowFilter

    companion object {
        fun of(narrow: Narrow, selfUserId: Int): RowFilter = when (narrow) {
            is Narrow.InConversation -> InConversation(MessageCodec.key(narrow.conversation))
            is Narrow.InChannel -> InChannel(narrow.channelId)
            Narrow.Mentions -> Mentions
            Narrow.Starred -> Starred
            Narrow.Reactions -> Reactions(selfUserId)
            is Narrow.SentBy -> SentBy(narrow.userId)
            Narrow.AllDirect -> AllDirect
            Narrow.CombinedFeed -> All
            is Narrow.Search -> throw IllegalArgumentException("The store can't search")
        }
    }
}

/** An edit of a message's content. */
data class ContentEdit(
    val content: String,
    /** Null if the edit didn't say. */
    val isMeMessage: Boolean?,
    /** When it was edited, or null for a change of rendering only, which isn't an edit. */
    val editedAt: Long?,
    /** The [MessageFlags.FROM_CONTENT] bits after the edit, or null to keep them. */
    val contentFlags: Int?,
)

/** Messages moved to another topic or channel. */
data class Move(
    val to: Conversation.Topic,
    /** When, or null for resolving or unresolving a topic, which doesn't count as a move. */
    val movedAt: Long?,
    /** The topic's links as raw JSON, null for none, when [replacesTopicLinks]. */
    val topicLinks: String? = null,
    val replacesTopicLinks: Boolean = false,
)

/** A message that a transaction added. */
data class InsertedRow(val conversation: Conversation, val flags: Int)

/** What a transaction changed, so that what shows messages can follow. */
data class DbChanges(
    val inserted: Map<Long, InsertedRow> = emptyMap(),
    /** Rows that were there before and still are, with anything about them changed. Moved ones included. */
    val updated: Set<Long> = emptySet(),
    val deleted: Set<Long> = emptySet(),
    /** Of [updated], those now in another conversation. */
    val moved: Map<Long, Conversation> = emptyMap(),
    /** Conversations, by [MessageCodec.key], that may have another [ListedConversation] now, or none. */
    val conversations: Set<String> = emptySet(),
    /** Conversations, by [MessageCodec.key], that messages weren't in any more when they came again, with where they are now. */
    val left: Map<String, Set<Conversation>> = emptyMap(),
) {
    fun isEmpty() = inserted.isEmpty() && updated.isEmpty() && deleted.isEmpty() && conversations.isEmpty()
}

/**
 * Where the messages are kept: a database on the phone, or memory in tests. Writes happen in
 * a [transaction], which they open themselves when called outside one; each transaction also
 * keeps the newest message of every conversation current. Calls block, so make them off the
 * main thread. Only one thread writes.
 *
 * SQLite 3.18 (Android 8) has no UPSERT, so an implementation updates and then inserts where
 * nothing was there. INSERT OR REPLACE would delete the row first.
 */
interface MessageDb {
    /**
     * Goes up each time the database is made anew, for example after its file was deleted
     * while it was open, so that the store knows to start over.
     */
    val generation: Int get() = 0

    /** Runs [block] in one transaction. One inside another joins it. */
    fun <T> transaction(block: () -> T): T

    /** What the transactions since the last call changed. Call it outside any transaction. */
    fun takeChanges(): DbChanges

    fun meta(): HistoryMeta?
    fun setMeta(meta: HistoryMeta)

    fun queues(): SavedQueues?
    fun setQueues(queues: SavedQueues?)

    /** The events after the one with the ID [after] that [addToJournal] was given, as JSON, by ID. */
    fun journal(after: Long): Map<Long, String>

    /** How many events the journal has. */
    fun journalSize(): Int
    fun addToJournal(events: Map<Long, String>)

    /** Drops the events up to this one from the journal, or all of them if null. */
    fun trimJournal(upTo: Long?)

    // region Writing messages

    /** Saves [messages], taking over everything about them. */
    fun upsert(messages: Collection<StoredMessage>)

    /**
     * What a fetch of all your messages from [range] found: rows in [range] that aren't among
     * [messages] are gone, except [MessageFlags.HISTORICAL] ones, which that stream never holds.
     */
    fun replace(range: LongRange, messages: Collection<StoredMessage>)

    /** Drops every row in [range], historical ones too, as pruning does. */
    fun deleteRange(range: LongRange)

    fun delete(ids: Collection<Long>)

    fun move(ids: Collection<Long>, move: Move)

    fun edit(id: Long, edit: ContentEdit)

    fun setReactions(id: Long, reactions: List<Reaction>)

    /** Sets a message's [StoredMessage.submessages], the server's JSON. */
    fun setSubmessages(id: Long, submessages: String?)

    /** Sets or clears the [MessageFlags] in [mask] on [ids], or on every row if null. */
    fun setFlags(ids: Collection<Long>?, mask: Int, on: Boolean)

    // endregion

    // region Reading

    /** The saved ones among [ids], by ID. */
    fun get(ids: Collection<Long>): List<StoredMessage>

    /** How many messages are saved with an ID of at least [from]. */
    fun count(from: Long): Int

    /** The newest saved message, or null if there's none. */
    fun newestId(): Long?

    /** The oldest message with an ID of at least [from]. */
    fun oldest(from: Long): StoredMessage?

    /** Every saved message's ID, sorted. Reads only an index, so it takes a small part of what going over the messages does. */
    fun allIds(): LongArray

    /** When a saved message was sent, in seconds, or null if it isn't saved. */
    fun timestamp(id: Long): Long?

    /** Every conversation with saved messages, or those with these [keys], in no order. */
    fun conversations(keys: Collection<String>? = null): List<ListedConversation>

    /**
     * Every saved message with reactions, from this ID on. The reactions themselves may only be
     * decoded when they're looked at, so that the store's thread doesn't have to.
     */
    fun reacted(from: Long): List<ReactedMessage>

    /** IDs of the saved channel messages with links to messages in them, on this server or another. The newest first. */
    fun linkingIds(): List<Long>

    /** Those among [ids] that are such messages. */
    fun linking(ids: Collection<Long>): List<LinkingMessage>

    /** Where the saved ones among [ids] are. */
    fun places(ids: Collection<Long>): List<MessagePlace>

    /** Everyone who wrote in each conversation, or in those with these [keys], as far as the saved messages go. */
    fun senders(keys: Collection<String>? = null): List<ConversationSender>

    /**
     * IDs of rows whose flags have any bit of [mask] if [set], or none of them if not. By ID. Only
     * those among [ids], if given, which saves going over every row where no index helps.
     */
    fun idsWithFlags(mask: Int, set: Boolean, ids: Collection<Long>? = null): List<Long>

    /**
     * IDs of the rows [filter] finds from [from] to [to], both included: the first [limit]
     * going up, or going down if [descending], in that order. Only unread ones if [unreadOnly].
     */
    fun ids(filter: RowFilter, from: Long, to: Long, descending: Boolean, limit: Int, unreadOnly: Boolean = false): List<Long>

    /** How many rows [filter] finds from [from] to [to]. */
    fun count(filter: RowFilter, from: Long, to: Long): Int

    // endregion

    // region What's known of channels and conversations

    /** By channel: every message sent to it from this ID on reached you. */
    fun receivedFrom(): Map<Int, Long>

    /** Null forgets it. */
    fun setReceivedFrom(channelId: Int, from: Long?)

    /** Conversations opened lately, by [MessageCodec.key], most recent first. */
    fun opened(limit: Int): List<String>

    /** Records that a conversation was opened at [at], keeping the [keep] most recent. */
    fun touch(key: String, at: Long, keep: Int)

    // endregion

    // region Topic lists

    /** A channel's list of topics, the newest first, or null if none is saved. */
    fun topicList(channelId: Int): TopicList?

    /** Saves a channel's list of topics, replacing what was saved; null forgets it. */
    fun setTopicList(channelId: Int, list: TopicList?)

    /**
     * In a channel whose list is saved, sets the topic's newest message to [maxId], adding the
     * topic if it isn't listed. With [raiseOnly], only if that's newer than what's listed.
     * Does nothing for a channel without a saved list.
     */
    fun setTopicMax(channelId: Int, name: String, maxId: Long, raiseOnly: Boolean = true)

    /** Takes a topic out of a channel's saved list. */
    fun removeTopic(channelId: Int, name: String)

    /** The listed topics whose newest message is one of [ids], as channel and topic. */
    fun topicsWithMaxIn(ids: Collection<Long>): List<Pair<Int, ListedTopic>>

    /** Marks the saved lists of these channels as needing a fetch again, or every list if null. */
    fun markTopicListsStale(channelIds: Collection<Int>?)

    // endregion

    // region Spans

    /** Every narrow's spans, by [NarrowKey]. */
    fun spans(): Map<String, Spans>

    fun setSpans(narrow: String, spans: Spans)

    // endregion

    /** Forgets everything, meta and queues included. */
    fun clear()
}

/**
 * Gathers what a transaction changed, row by row, for [MessageDb.takeChanges]. For
 * implementations of [MessageDb].
 */
class ChangeCollector {
    private val existedBefore = HashMap<Long, Boolean>()
    private val exists = HashMap<Long, Boolean>()
    private val inserted = HashMap<Long, InsertedRow>()
    private val moved = HashMap<Long, Conversation>()
    private val conversations = HashSet<String>()
    private val left = HashMap<String, MutableSet<Conversation>>()

    private fun touch(id: Long, existed: Boolean) {
        existedBefore.putIfAbsent(id, existed)
    }

    fun inserted(id: Long, conversation: Conversation, flags: Int) {
        touch(id, false)
        exists[id] = true
        inserted[id] = InsertedRow(conversation, flags)
    }

    fun updated(id: Long) {
        touch(id, true)
        exists[id] = true
    }

    fun moved(id: Long, to: Conversation) {
        updated(id)
        moved[id] = to
        inserted[id]?.let { inserted[id] = it.copy(conversation = to) }
    }

    /** The same for a message that came again, which was in the conversation with the key [from]. */
    fun foundMoved(id: Long, from: String, to: Conversation) {
        moved(id, to)
        left.getOrPut(from, ::HashSet) += to
    }

    fun deleted(id: Long) {
        touch(id, true)
        exists[id] = false
    }

    fun conversationChanged(key: String) {
        conversations += key
    }

    fun take(): DbChanges {
        val insertedNow = HashMap<Long, InsertedRow>()
        val updated = HashSet<Long>()
        val deleted = HashSet<Long>()
        for ((id, before) in existedBefore) {
            val now = exists.getValue(id)
            when {
                !before && now -> insertedNow[id] = inserted.getValue(id)
                before && now -> updated += id
                before && !now -> deleted += id
            }
        }
        return DbChanges(insertedNow, updated, deleted, moved.filterKeys { it in updated }, conversations.toSet(), left.toMap())
            .also { clear() }
    }

    fun clear() {
        existedBefore.clear()
        exists.clear()
        inserted.clear()
        moved.clear()
        conversations.clear()
        left.clear()
    }
}
