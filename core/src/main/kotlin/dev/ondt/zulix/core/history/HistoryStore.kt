package dev.ondt.zulix.core.history

import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.TreeMap

/**
 * A message as the saved history keeps it: what the lists of conversations show
 * and what counting emoji needs. No HTML, only a short preview.
 */
data class SavedMessage(
    val id: Long,
    val conversation: Conversation,
    val senderId: Int,
    val senderName: String,
    /** Seconds since 1970, as the server gives it. */
    val timestamp: Long,
    /** One line of text and emoji, see [MessageContent.preview]. */
    val preview: List<Inline>,
    val reactions: List<Reaction>,
) {
    /**
     * As a [Message] for the lists. It has no avatar, which the lists take from the
     * sender's current one, and no flags, because unread counts come from the server's.
     */
    fun toMessage() = Message(
        id = id,
        conversation = conversation,
        senderId = senderId,
        senderName = senderName,
        senderAvatarUrl = null,
        html = "",
        content = MessageContent(listOf(Block.Paragraph(preview))),
        sentAt = Instant.ofEpochSecond(timestamp),
        flags = emptySet(),
        isMeMessage = false,
        isEdited = false,
        reactions = reactions,
    )

    companion object {
        fun from(message: ApiMessage, selfUserId: Int) = SavedMessage(
            id = message.id,
            conversation = message.conversation(selfUserId),
            senderId = message.senderId,
            senderName = message.senderFullName,
            timestamp = message.timestamp,
            preview = previewOf(message.content),
            reactions = message.reactions.map { it.toReaction() },
        )

        /** Longer than any phone shows on one line. */
        private const val PREVIEW_LENGTH = 200

        fun previewOf(html: String): List<Inline> {
            var left = PREVIEW_LENGTH
            val kept = ArrayList<Inline>()
            for (piece in parseMessageContent(html).preview) {
                if (left <= 0) break
                kept += if (piece is Inline.Text && piece.text.length > left) Inline.Text(piece.text.take(left)) else piece
                left -= (piece as? Inline.Text)?.text?.length ?: 1
            }
            return kept
        }
    }
}

/** Someone who wrote in a conversation, with the ID of their newest saved message there. */
data class ConversationSender(val conversation: Conversation, val senderId: Int, val newestId: Long)

/** A message with its reactions, for counting the emoji you use. */
data class ReactedMessage(val id: Long, val conversation: Conversation, val reactions: List<Reaction>)

/**
 * What the saved history covers. IDs are the server's message IDs, which grow with time.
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
)

/**
 * Where the history is kept: a database on the phone, or memory in tests.
 * Calls block, so make them off the main thread, one at a time.
 */
interface HistoryStore {
    fun meta(): HistoryMeta?

    fun queues(): SavedQueues?
    fun setQueues(queues: SavedQueues?)

    /** In one transaction: drops the saved messages with IDs in [range], saves [messages] and sets [meta]. */
    fun replace(range: LongRange, messages: List<SavedMessage>, meta: HistoryMeta)

    fun save(message: SavedMessage)
    fun delete(ids: Collection<Long>)
    fun move(ids: Collection<Long>, to: Conversation.Topic)
    fun setPreview(id: Long, preview: List<Inline>)
    fun setReactions(id: Long, reactions: List<Reaction>)

    /** The saved ones among [ids]. */
    fun get(ids: Collection<Long>): List<SavedMessage>

    /** How many messages are saved with an ID of at least [from]. */
    fun count(from: Long): Int

    /** The newest saved message, or null if there's none. */
    fun newestId(): Long?

    /** The oldest message with an ID of at least [from]. */
    fun oldest(from: Long): SavedMessage?

    /** The ID of the [n]th newest message, counting from 0, or null if there are fewer. */
    fun nthNewestId(n: Int): Long?

    /** The smallest ID, of at least [from], of a message sent at or after [timestamp], in seconds. */
    fun firstIdSince(from: Long, timestamp: Long): Long?

    /** The newest message of every conversation, newest first. */
    fun newestByConversation(): List<SavedMessage>

    /** Every saved message with reactions, from this ID on. */
    fun reacted(from: Long): List<ReactedMessage>

    /** Everyone who wrote in each conversation, as far as the saved messages go. */
    fun senders(): List<ConversationSender>

    /** Forgets everything, meta and queues included. */
    fun clear()
}

/** Keeps the history in memory, for tests and for when the phone's database can't be opened. */
class InMemoryHistoryStore : HistoryStore {
    private val messages = TreeMap<Long, SavedMessage>()
    private var meta: HistoryMeta? = null
    private var queues: SavedQueues? = null

    @Synchronized override fun meta() = meta
    @Synchronized override fun queues() = queues
    @Synchronized override fun setQueues(queues: SavedQueues?) { this.queues = queues }

    @Synchronized override fun replace(range: LongRange, messages: List<SavedMessage>, meta: HistoryMeta) {
        if (!range.isEmpty()) this.messages.subMap(range.first, true, range.last, true).clear()
        for (message in messages) this.messages[message.id] = message
        this.meta = meta
    }

    @Synchronized override fun save(message: SavedMessage) { messages[message.id] = message }
    @Synchronized override fun delete(ids: Collection<Long>) { ids.forEach(messages::remove) }

    @Synchronized override fun move(ids: Collection<Long>, to: Conversation.Topic) {
        for (id in ids) messages[id]?.let { messages[id] = it.copy(conversation = to) }
    }

    @Synchronized override fun setPreview(id: Long, preview: List<Inline>) {
        messages[id]?.let { messages[id] = it.copy(preview = preview) }
    }

    @Synchronized override fun setReactions(id: Long, reactions: List<Reaction>) {
        messages[id]?.let { messages[id] = it.copy(reactions = reactions) }
    }

    @Synchronized override fun get(ids: Collection<Long>) = ids.toSortedSet().mapNotNull(messages::get)
    @Synchronized override fun count(from: Long) = messages.tailMap(from, true).size
    @Synchronized override fun newestId(): Long? = messages.lastEntry()?.key
    @Synchronized override fun oldest(from: Long): SavedMessage? = messages.ceilingEntry(from)?.value

    @Synchronized override fun nthNewestId(n: Int): Long? =
        messages.descendingKeySet().asSequence().drop(n).firstOrNull()

    @Synchronized override fun firstIdSince(from: Long, timestamp: Long): Long? =
        messages.tailMap(from, true).values.firstOrNull { it.timestamp >= timestamp }?.id

    @Synchronized override fun newestByConversation(): List<SavedMessage> =
        messages.values.groupBy { it.conversation }.values.map { it.last() }.sortedByDescending { it.id }

    @Synchronized override fun reacted(from: Long) =
        messages.tailMap(from, true).values.filter { it.reactions.isNotEmpty() }.map { ReactedMessage(it.id, it.conversation, it.reactions) }

    @Synchronized override fun senders(): List<ConversationSender> =
        messages.values.groupBy { it.conversation to it.senderId }
            .map { (key, list) -> ConversationSender(key.first, key.second, list.last().id) }

    /** For tests. */
    @Synchronized fun ids(): List<Long> = messages.keys.toList()

    @Synchronized override fun clear() {
        messages.clear()
        meta = null
        queues = null
    }
}
