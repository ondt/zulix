package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import java.time.Instant

/**
 * The flags of a message as bits, so a database can index them. Flags the server may add
 * later are left out.
 */
object MessageFlags {
    const val READ = 1
    const val STARRED = 2
    const val MENTIONED = 4
    const val STREAM_WILDCARD_MENTIONED = 8
    const val TOPIC_WILDCARD_MENTIONED = 16

    /** Sent together with one of the two above, for older clients. */
    const val WILDCARD_MENTIONED = 32

    /**
     * Kept, but not counted as a mention, like the web app (message_store.ts): the server marks
     * a mention of one of your groups with [MENTIONED], and up to 13.5 never sets this one.
     */
    const val GROUP_MENTIONED = 64
    const val HAS_ALERT_WORD = 128

    /** A message you didn't receive when it was sent, such as one fetched from a channel's earlier history. */
    const val HISTORICAL = 256
    const val COLLAPSED = 512
    const val HIDE_LINK_PREVIEWS = 1024

    /** What makes a message count as mentioning you: the web app's message.mentioned. */
    const val MENTIONS = MENTIONED or STREAM_WILDCARD_MENTIONED or TOPIC_WILDCARD_MENTIONED or WILDCARD_MENTIONED

    /** The flags that come from a message's content, so an edit can change them. */
    const val FROM_CONTENT = MENTIONS or GROUP_MENTIONED or HAS_ALERT_WORD

    private val byName = mapOf(
        "read" to READ, "starred" to STARRED, "mentioned" to MENTIONED,
        "stream_wildcard_mentioned" to STREAM_WILDCARD_MENTIONED, "topic_wildcard_mentioned" to TOPIC_WILDCARD_MENTIONED,
        "wildcard_mentioned" to WILDCARD_MENTIONED, "group_mentioned" to GROUP_MENTIONED,
        "has_alert_word" to HAS_ALERT_WORD, "historical" to HISTORICAL,
        "collapsed" to COLLAPSED, "hide_link_previews" to HIDE_LINK_PREVIEWS,
    )

    fun bit(name: String): Int? = byName[name]

    fun of(names: Collection<String>): Int = names.fold(0) { bits, name -> bits or (byName[name] ?: 0) }

    fun names(bits: Int): Set<String> = byName.filterValues { bits and it != 0 }.keys
}

/**
 * A conversation as the lists show it: its newest saved message and who wrote in it. Kept with
 * the conversation, so that a start reads neither the messages nor their HTML.
 */
data class ListedConversation(
    val conversation: Conversation,
    /** The newest saved message's, as the rest here. */
    val id: Long,
    val timestamp: Long,
    val senderId: Int,
    val senderName: String,
    val preview: List<Inline>,
    /** Everyone who wrote in it, most recent first, as far as the saved messages go. */
    val senders: List<Int>,
    /** The server's JSON, null when there are none. */
    val topicLinks: String?,
) {
    /**
     * The newest message as a [Message] for the lists. It has no avatar, which the lists take
     * from the sender's current one, no reactions, and no flags, because unread counts come
     * from the server's.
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
        reactions = emptyList(),
        topicLinks = MessageCodec.decodeTopicLinks(topicLinks),
    )
}

/** A message as the store keeps it, whole. */
data class StoredMessage(
    val id: Long,
    val conversation: Conversation,
    val senderId: Int,
    val senderName: String,
    /** Seconds since 1970, as the server gives it. */
    val timestamp: Long,
    val reactions: List<Reaction>,
    /** The HTML. */
    val content: String = "",
    /** [MessageFlags] bits. */
    val flags: Int = 0,
    val isMeMessage: Boolean = false,
    /** When its content was last edited, in seconds, or null if never. */
    val editedAt: Long? = null,
    /** When it was last moved to another topic or channel, in seconds, or null if never. */
    val movedAt: Long? = null,
    /** Only for when the sender is gone from the user list: screens take the sender's current one. */
    val avatarUrl: String? = null,
    /** The server's JSON, null when there are none. */
    val submessages: String? = null,
    /** The server's JSON, null when there are none. */
    val topicLinks: String? = null,
) {
    companion object {
        /** A full row. */
        fun from(message: ApiMessage, selfUserId: Int, flags: Collection<String> = message.flags) = StoredMessage(
            id = message.id,
            conversation = message.conversation(selfUserId),
            senderId = message.senderId,
            senderName = message.senderFullName,
            timestamp = message.timestamp,
            reactions = message.reactions.map { it.toReaction() },
            content = message.content,
            flags = MessageFlags.of(flags),
            isMeMessage = message.isMeMessage,
            editedAt = message.lastEditTimestamp,
            movedAt = message.lastMovedTimestamp,
            avatarUrl = message.avatarUrl,
            submessages = MessageCodec.encodeRaw(message.submessages),
            topicLinks = MessageCodec.encodeRaw(message.topicLinks),
        )

        /** Longer than any phone shows on one line. */
        private const val PREVIEW_LENGTH = 200

        /** One line of text and emoji for the lists, see [MessageContent.preview]. */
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
