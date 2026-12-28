package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.withReaction
import dev.ondt.zulix.core.model.withoutReaction
import dev.ondt.zulix.core.store.MessageFlags
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.core.widget.Submessage
import java.time.Instant

/**
 * Parsed messages, for what feeds show: the store has them as rows, and parsing their HTML
 * takes a while. Events change what it holds at once, with the same rules the store
 * applies a moment later, so a reaction or a mark as read shows without waiting for the
 * store. Every entry knows the store op its state is as of ([seq]), so a row read from the
 * store before an event that already changed the entry doesn't undo it.
 *
 * Holds about [maxSize] messages, the least recently used going first, but never one a feed
 * shows ([pin]). Only touched on the session's confined dispatcher.
 */
internal class MessageCache(private val maxSize: Int = 1500) {
    private class Entry(var message: Message, var seq: Long)

    private val entries = LinkedHashMap<Long, Entry>(64, 0.75f, true)
    private val pins = HashMap<Long, Int>()

    /** Messages events changed while not held here, with the op that changes them in the store. */
    private val changedElsewhere = HashMap<Long, Long>()

    operator fun get(id: Long): Message? = entries[id]?.message

    operator fun contains(id: Long) = id in entries

    /** As of which store op a held message is. */
    fun seq(id: Long): Long? = entries[id]?.seq

    /**
     * Applies [event], which the store applies in op [seq]. Returns the IDs it changed or
     * removed among those held.
     */
    fun apply(event: Event, selfUserId: Int, seq: Long): Collection<Long> {
        val ids: Collection<Long> = when (event) {
            is Event.NewMessage -> {
                val message = event.message.toMessage(selfUserId, event.flags)
                // Before it's added: no feed shows it yet, so it would be the first to go.
                trim()
                entries[message.id] = Entry(message, seq)
                return listOf(message.id)
            }

            is Event.UpdateMessage -> event.messageIds + event.messageId

            is Event.UpdateFlags -> if (event.all) entries.keys.toList() else event.messages

            is Event.Reaction -> listOf(event.messageId)

            is Event.Submessage -> listOf(event.messageId)

            is Event.DeleteMessages -> event.messageIds + listOfNotNull(event.messageId)

            else -> return emptyList()
        }
        val changed = ArrayList<Long>()
        for (id in ids.toSet()) {
            val entry = entries[id]
            if (entry == null) {
                changedElsewhere[id] = seq
                continue
            }
            val next = entry.message.reduce(event)
            if (next == null) {
                entries.remove(id)
            } else {
                entry.message = next
                entry.seq = seq
            }
            changed += id
        }
        return changed
    }

    /**
     * Takes rows read from the store as of op [seq]. A held message an event changed since
     * stays as it is; one that an event changed while it wasn't held is taken, but returned
     * as stale, to be read again once the store has that event.
     */
    fun put(rows: Collection<Parsed>, seq: Long): List<Long> {
        val stale = ArrayList<Long>()
        for (row in rows) {
            val held = entries[row.row.id]
            if (held != null && held.seq > seq) continue
            if ((changedElsewhere[row.row.id] ?: 0) > seq) stale += row.row.id
            entries[row.row.id] = Entry(row.toMessage(held?.message), seq)
        }
        trim()
        return stale
    }

    /**
     * Takes messages just fetched, which the store may not have, with what events did meanwhile
     * already in them. What the store has of them later counts as newer.
     */
    fun putFetched(messages: Collection<Message>) {
        for (message in messages) entries[message.id] = Entry(message, entries[message.id]?.seq ?: 0)
        trim()
    }

    /** Whether a held message is older than what the store has as of op [seq], or not held. */
    fun isOlderThan(id: Long, seq: Long): Boolean = (entries[id]?.seq ?: -1) < seq

    /** The store committed every op up to [seq]. */
    fun committed(seq: Long) {
        changedElsewhere.values.removeAll { it <= seq }
    }

    fun remove(ids: Collection<Long>) {
        for (id in ids) if (id !in pins) entries.remove(id)
    }

    fun pin(ids: Collection<Long>) {
        for (id in ids) pins[id] = (pins[id] ?: 0) + 1
    }

    fun unpin(ids: Collection<Long>) {
        for (id in ids) {
            val left = (pins[id] ?: continue) - 1
            if (left <= 0) pins.remove(id) else pins[id] = left
        }
        trim()
    }

    private fun trim() {
        if (entries.size <= maxSize) return
        val iterator = entries.keys.iterator()
        while (entries.size > maxSize && iterator.hasNext()) {
            if (iterator.next() !in pins) iterator.remove()
        }
    }

    /** A stored row with its content parsed, which takes a while, so it's done off the session's dispatcher. */
    class Parsed(val row: StoredMessage, val content: MessageContent?) {
        fun toMessage(before: Message?): Message = Message(
            id = row.id,
            conversation = row.conversation,
            senderId = row.senderId,
            senderName = row.senderName,
            senderAvatarUrl = row.avatarUrl,
            html = row.content,
            content = content ?: before?.takeIf { it.html == row.content }?.content ?: parseMessageContent(row.content),
            sentAt = Instant.ofEpochSecond(row.timestamp),
            flags = MessageFlags.names(row.flags),
            isMeMessage = row.isMeMessage,
            isEdited = row.editedAt != null,
            reactions = row.reactions,
            submessages = Submessage.decode(row.submessages),
            isMoved = row.movedAt != null,
        )

        companion object {
            /** Parses unless [held] already has this content parsed. */
            fun of(row: StoredMessage, held: Message?): Parsed =
                Parsed(row, if (held?.html == row.content) held.content else parseMessageContent(row.content))
        }
    }
}

/** What [event] does to one message: the next state, or null if it's deleted. */
internal fun Message.reduce(event: Event): Message? = when (event) {
    is Event.UpdateMessage -> {
        var updated = this
        val destination = event.movedTo()
        if (destination != null && id in event.messageIds) {
            updated = updated.copy(conversation = destination, isMoved = isMoved || !event.isResolvingOnly(destination))
        }
        if (id == event.messageId) {
            val html = event.renderedContent
            if (html != null) {
                updated = updated.copy(
                    html = html,
                    content = parseMessageContent(html),
                    isMeMessage = event.isMeMessage ?: isMeMessage,
                    isEdited = isEdited || !event.renderingOnly,
                )
            }
            if (!event.renderingOnly && html != null) {
                // An edit changes the mentions; read and starred stay as they are.
                val kept = flags.filter { MessageFlags.bit(it)?.let { bit -> bit and MessageFlags.FROM_CONTENT == 0 } ?: true }
                updated = updated.copy(
                    timesEdited = timesEdited + 1,
                    flags = kept.toSet() + event.flags.filter {
                        MessageFlags.bit(it)?.let { bit -> bit and MessageFlags.FROM_CONTENT != 0 } == true
                    },
                )
            }
        }
        updated
    }

    is Event.UpdateFlags -> copy(flags = if (event.op == "add") flags + event.flag else flags - event.flag)

    is Event.Reaction -> {
        val reaction = Reaction(Emoji(event.type, event.code, event.name), event.userId)
        // An add that's there already is yours, shown before the server confirmed it.
        val changed = if (event.op == "remove") reactions.withoutReaction(reaction) else reactions.withReaction(reaction)
        if (changed === reactions) this else copy(reactions = changed)
    }

    is Event.Submessage -> if (submessages.any { it.id == event.submessageId }) {
        this
    } else {
        copy(submessages = submessages + event.submessage)
    }

    is Event.DeleteMessages -> null

    else -> this
}
