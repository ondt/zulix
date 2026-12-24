package dev.ondt.zulix.data

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.TopicMove
import java.time.Instant

/** A message you started writing, for a [conversation] or one still to be chosen. A conversation can have several. */
data class Draft(val id: String, val conversation: Conversation?, val text: String, val updatedAt: Instant) {
    /** Keeps the text out of logs and crash reports. */
    override fun toString() = "Draft($id)"
}

/** All drafts of one account, as they are at one moment. Every change makes a new one. */
data class Drafts(
    /** The account's key, or null while nobody is logged in. */
    val account: String? = null,
    val all: List<Draft> = emptyList(),
    /** The messages that drafts are on their way as, by the draft's ID. */
    private val sending: Map<String, Sending> = emptyMap(),
    /** The ones whose topic someone else moved, which hasn't been told yet. */
    val moved: Set<String> = emptySet(),
    /** Whether the saved ones are among them. */
    val isLoaded: Boolean = false,
) {
    data class Sending(val localId: String, val hasFailed: Boolean = false)

    override fun toString() = "Drafts(${all.size})"

    /** The ones to show, newest first: a draft on its way as a message is none, unless that fails. */
    val listed: List<Draft> by lazy { all.filter(::isListed).sortedByDescending { it.updatedAt } }

    private fun isListed(draft: Draft) = sending[draft.id].let { it == null || it.hasFailed }

    fun count(conversation: Conversation): Int = all.count { it.conversation == conversation && isListed(it) }

    fun find(id: String): Draft? = all.find { it.id == id }

    /**
     * The draft to go on with when [conversation] opens: the newest, as in the web app (drafts.ts
     * get_last_restorable_draft_based_on_compose_state). One that couldn't be sent waits in the
     * feed, with a button to try again.
     */
    fun restorable(conversation: Conversation): Draft? =
        all.filter { it.conversation == conversation && it.id !in sending }.maxByOrNull { it.updatedAt }

    /** The local ID of the message that [id] couldn't be sent as. */
    fun failedMessage(id: String): String? = sending[id]?.takeIf { it.hasFailed }?.localId

    /** Whether a draft keeps the text of the message [localId]. */
    fun keeps(localId: String): Boolean = sending.values.any { it.localId == localId }

    fun with(draft: Draft): Drafts =
        copy(all = if (find(draft.id) == null) all + draft else all.map { if (it.id == draft.id) draft else it })

    fun without(ids: Set<String>): Drafts = copy(all = all.filter { it.id !in ids }, sending = sending - ids, moved = moved - ids)

    fun sendingAs(id: String, localId: String): Drafts = copy(sending = sending + (id to Sending(localId)))

    fun sent(localId: String): Drafts = without(sending.filterValues { it.localId == localId }.keys)

    /** Follows the messages being sent. One that failed and then left was discarded, and its draft stays. */
    fun following(outgoing: List<OutgoingMessage>): Drafts {
        if (sending.isEmpty()) return this
        val messages = outgoing.associateBy { it.localId }
        val next = sending.mapNotNull { (id, message) ->
            val now = messages[message.localId]
            when {
                now != null -> id to message.copy(hasFailed = now.error != null)
                message.hasFailed -> null
                else -> id to message
            }
        }.toMap()
        return copy(sending = next)
    }

    /** Drafts go where their topic goes, as in the web app (drafts.ts rename_stream_recipient). */
    fun moved(move: TopicMove): Drafts {
        val ids = all.filter { it.conversation == move.from }.mapTo(HashSet()) { it.id }
        if (ids.isEmpty()) return this
        return copy(
            all = all.map { if (it.id in ids) it.copy(conversation = move.to) else it },
            moved = if (move.isYours || move.isResolving) moved - ids else moved + ids,
        )
    }
}
