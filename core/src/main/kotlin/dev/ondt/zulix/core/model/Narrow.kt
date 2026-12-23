package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray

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

    /** What only the server can find. The store keeps nothing about it. */
    @Serializable
    data class Search(val search: dev.ondt.zulix.core.model.Search) : Narrow

    /**
     * Whether it may have some messages of a conversation and leave out others between them
     * (filter.ts contains_no_partial_conversations).
     */
    val isPartial: Boolean
        get() = when (this) {
            is InConversation, is InChannel, CombinedFeed, AllDirect -> false
            Mentions, Reactions, Starred, is SentBy -> true
            is Search -> search.isPartial
        }

    /** Whether the feed shows a single conversation, so every message has the same recipient. */
    val isConversation get() = this is InConversation

    /**
     * Whether a message belongs here, as far as the message alone can tell. Muting and
     * who you are come in with [dev.ondt.zulix.core.session.RealmState.shows], and all a search asks for.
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
        is Search -> true
    }

    fun toApi(selfUserId: Int): JsonArray = toSearch(selfUserId).toApi()
}
