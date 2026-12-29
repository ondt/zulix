package dev.ondt.zulix.core.store

import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.LinkedText
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Reaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** Turns the parts of a [StoredMessage] into text columns and back, for a database. */
object MessageCodec {
    /** The same for two topics that differ only in case, like [Conversation.Topic.equals]. */
    fun key(conversation: Conversation): String = when (conversation) {
        is Conversation.Topic -> "t${conversation.channelId}:${conversation.topic.lowercase()}"
        is Conversation.Direct -> "d" + conversation.otherUserIds.joinToString(",")
    }

    /**
     * The conversation a [key] stands for, with a topic's name in lowercase, which equals the topic
     * itself. Null for something that isn't a key.
     */
    fun conversationOfKey(key: String, selfUserId: Int): Conversation? = when (key.firstOrNull()) {
        't' -> {
            val colon = key.indexOf(':')
            key.substring(1, colon.coerceAtLeast(1)).toIntOrNull()?.let { Conversation.Topic(it, key.substring(colon + 1)) }
        }

        'd' -> Conversation.Direct.of(key.substring(1).split(',').mapNotNull { it.toIntOrNull() }, selfUserId)

        else -> null
    }

    /** Whether [key] is a conversation's, and not another narrow's such as `direct`. */
    fun isConversation(key: String) = when (key.firstOrNull()) {
        't' -> ':' in key
        'd' -> key.drop(1).all { it.isDigit() || it == ',' }
        else -> false
    }

    /** The other people in a direct conversation, as text, or null for a topic. */
    fun directUsers(conversation: Conversation): String? = (conversation as? Conversation.Direct)?.otherUserIds?.joinToString(",")

    fun conversation(channelId: Int?, topic: String?, directUsers: String?, selfUserId: Int): Conversation = if (channelId != null) {
        Conversation.Topic(channelId, topic.orEmpty())
    } else {
        Conversation.Direct.of(directUsers.orEmpty().split(',').mapNotNull { it.toIntOrNull() }, selfUserId)
    }

    fun encodePreview(preview: List<Inline>): String = JsonArray(
        preview.mapNotNull { piece ->
            when (piece) {
                is Inline.Text -> JsonPrimitive(piece.text)
                is Inline.Emoji -> strings("e", piece.text, piece.name, piece.code)
                is Inline.CustomEmoji -> strings("c", piece.imageUrl, piece.name)
                else -> null // a preview holds nothing else
            }
        },
    ).toString()

    fun decodePreview(text: String): List<Inline> = runCatching {
        Json.parseToJsonElement(text).jsonArray.mapNotNull { piece ->
            if (piece is JsonPrimitive) return@mapNotNull Inline.Text(piece.content)
            val parts = piece.jsonArray.map { it.jsonPrimitive.content }
            when (parts.firstOrNull()) {
                "e" -> Inline.Emoji(parts[1], parts[2], parts[3])
                "c" -> Inline.CustomEmoji(parts[1], parts[2])
                else -> null
            }
        }
    }.getOrDefault(emptyList())

    /** Null when there are none, so a database can find the messages with reactions quickly. */
    fun encodeReactions(reactions: List<Reaction>): String? = if (reactions.isEmpty()) {
        null
    } else {
        JsonArray(
            reactions.map {
                JsonArray(
                    listOf(
                        JsonPrimitive(it.emoji.type),
                        JsonPrimitive(it.emoji.code),
                        JsonPrimitive(it.emoji.name),
                        JsonPrimitive(it.userId),
                    ),
                )
            },
        ).toString()
    }

    fun decodeReactions(text: String?): List<Reaction> = if (text == null) {
        emptyList()
    } else {
        runCatching {
            Json.parseToJsonElement(text).jsonArray.map { reaction ->
                val parts = reaction.jsonArray
                Reaction(
                    Emoji(parts[0].jsonPrimitive.content, parts[1].jsonPrimitive.content, parts[2].jsonPrimitive.content),
                    parts[3].jsonPrimitive.int,
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Raw JSON as the server sent it, or null for an empty list, which is most messages. */
    fun encodeRaw(array: JsonArray): String? = if (array.isEmpty()) null else array.toString()

    /** Of [StoredMessage.topicLinks]. */
    fun decodeTopicLinks(text: String?): List<LinkedText> =
        if (text == null) emptyList() else runCatching { lenient.decodeFromString<List<LinkedText>>(text) }.getOrDefault(emptyList())

    private val lenient = Json { ignoreUnknownKeys = true }

    private fun strings(vararg values: String) = JsonArray(values.map(::JsonPrimitive))
}
