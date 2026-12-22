package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/** Which messages a feed shows. "Narrow" is Zulip's own word for this. */
@Serializable
sealed interface Narrow {
    @Serializable
    data class InConversation(val conversation: Conversation) : Narrow

    @Serializable
    data class InChannel(val channelId: Int) : Narrow

    @Serializable
    data object CombinedFeed : Narrow

    @Serializable
    data object Mentions : Narrow

    /** Your messages that people reacted to. */
    @Serializable
    data object Reactions : Narrow

    @Serializable
    data object Starred : Narrow

    /** Every direct message, of all conversations. */
    @Serializable
    data object AllDirect : Narrow

    /** Everything [userId] wrote that reached you. */
    @Serializable
    data class SentBy(val userId: Int) : Narrow

    /** Whether the feed shows a single conversation, so every message has the same recipient. */
    val isConversation get() = this is InConversation

    /**
     * Whether a message belongs here, as far as the message alone can tell. Muting and
     * who you are come in with [dev.ondt.zulix.core.session.RealmState.shows].
     */
    fun contains(message: Message): Boolean = when (this) {
        is InConversation -> message.conversation == conversation
        is InChannel -> (message.conversation as? Conversation.Topic)?.channelId == channelId
        CombinedFeed -> true
        Mentions -> message.isMentioned
        Reactions -> message.reactions.isNotEmpty()
        Starred -> MessageFlag.STARRED in message.flags
        AllDirect -> message.conversation is Conversation.Direct
        is SentBy -> message.senderId == userId
    }

    fun toApi(selfUserId: Int): JsonArray = buildJsonArray {
        fun term(operator: String, operand: JsonElement) = addJsonObject {
            put("operator", operator)
            put("operand", operand)
        }
        when (val narrow = this@Narrow) {
            is InConversation -> when (val conversation = narrow.conversation) {
                is Conversation.Topic -> {
                    term("channel", JsonPrimitive(conversation.channelId))
                    term("topic", JsonPrimitive(conversation.topic))
                }

                is Conversation.Direct -> term(
                    "dm",
                    JsonArray(conversation.recipientIds(selfUserId).map(::JsonPrimitive)),
                )
            }

            is InChannel -> term("channel", JsonPrimitive(narrow.channelId))

            // leaves out muted conversations
            CombinedFeed -> term("in", JsonPrimitive("home"))

            Mentions -> term("is", JsonPrimitive("mentioned"))

            Reactions -> {
                term("has", JsonPrimitive("reaction"))
                term("sender", JsonPrimitive(selfUserId))
            }

            Starred -> term("is", JsonPrimitive("starred"))

            AllDirect -> term("is", JsonPrimitive("dm"))

            is SentBy -> term("sender", JsonPrimitive(narrow.userId))
        }
    }
}
