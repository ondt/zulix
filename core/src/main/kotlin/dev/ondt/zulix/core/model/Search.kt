package dev.ondt.zulix.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import java.time.LocalDate

/** The values of `has:`. */
enum class HasKind(val operand: String) {
    IMAGE("image"),
    LINK("link"),
    ATTACHMENT("attachment"),
    REACTION("reaction"),
    ;

    companion object {
        /** The web app takes the plural too. */
        fun of(operand: String): HasKind? = entries.find { it.operand == operand.removeSuffix("s") }
    }
}

/** The values of `is:`. */
enum class IsKind(val operand: String) {
    DM("dm"),
    STARRED("starred"),
    MENTIONED("mentioned"),
    FOLLOWED("followed"),
    ALERTED("alerted"),
    UNREAD("unread"),
    MUTED("muted"),
    RESOLVED("resolved"),
    ;

    companion object {
        /** `is:private` is the old name of `is:dm`. */
        fun of(operand: String): IsKind? = if (operand == "private") DM else entries.find { it.operand == operand }
    }
}

/** The values of `channels:`. */
enum class ChannelsKind(val operand: String) {
    PUBLIC("public"),
    WEB_PUBLIC("web-public"),
    ARCHIVED("archived"),
    ;

    companion object {
        fun of(operand: String): ChannelsKind? = entries.find { it.operand == operand }
    }
}

/** The values of `in:`. */
enum class InKind(val operand: String) {
    HOME("home"),
    ALL("all"),
    ;

    companion object {
        fun of(operand: String): InKind? = entries.find { it.operand == operand }
    }
}

/**
 * One condition of a search: words, or an operator with its operand, as in the web app at 13.5
 * (narrow_term.ts). The ones that say where to look rather than what for can't be negated.
 */
@Serializable
sealed interface SearchTerm {
    val isNegated: Boolean get() = false

    /** The operator as the web app and the server call it. */
    val operator: String

    /** Words to look for, with phrases in quotes, as typed. */
    @Serializable
    data class Words(val text: String, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "search"
    }

    @Serializable
    data class InChannel(val channelId: Int, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "channel"
    }

    @Serializable
    data class Channels(val kind: ChannelsKind, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "channels"
    }

    @Serializable
    data class Topic(val topic: String, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "topic"
    }

    /** The direct conversation of exactly these people and you. */
    @Serializable
    data class Dm(val userIds: List<Int>, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "dm"
    }

    /** Direct conversations that these people are in, among others. */
    @Serializable
    data class DmIncluding(val userIds: List<Int>, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "dm-including"
    }

    @Serializable
    data class Sender(val userId: Int, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "sender"
    }

    /** Messages that mention someone else. For yourself it's [IsKind.MENTIONED]. */
    @Serializable
    data class Mentions(val userId: Int, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "mentions"
    }

    @Serializable
    data class Has(val kind: HasKind, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "has"
    }

    @Serializable
    data class Is(val kind: IsKind, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "is"
    }

    @Serializable
    data class In(val kind: InKind, override val isNegated: Boolean = false) : SearchTerm {
        override val operator get() = "in"
    }

    @Serializable
    data class Id(val messageId: Long) : SearchTerm {
        override val operator get() = "id"
    }

    /** Opens the results around this message. */
    @Serializable
    data class Near(val messageId: Long) : SearchTerm {
        override val operator get() = "near"
    }

    /** The conversation this message is in now. */
    @Serializable
    data class With(val messageId: Long) : SearchTerm {
        override val operator get() = "with"
    }

    /** Opens the results at this day. */
    @Serializable
    data class Date(@Serializable(with = DaySerializer::class) val day: LocalDate) : SearchTerm {
        override val operator get() = "date"
    }

    private object DaySerializer : KSerializer<LocalDate> {
        override val descriptor = PrimitiveSerialDescriptor("dev.ondt.zulix.Day", PrimitiveKind.STRING)
        override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
        override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
    }
}

/**
 * What the web app calls a term's type (filter.ts term_type): the operator, with the operand where
 * there are only a few to choose from.
 */
internal val SearchTerm.type: String
    get() {
        val name = when (this) {
            is SearchTerm.Has -> "has-${kind.operand}"
            is SearchTerm.Is -> "is-${kind.operand}"
            is SearchTerm.In -> "in-${kind.operand}"
            is SearchTerm.Channels -> "channels-${kind.operand}"
            else -> operator
        }
        return if (isNegated) "not-$name" else name
    }

/**
 * A search: the messages that every one of [terms] fits. Typed text is read and written in
 * [dev.ondt.zulix.core.search], as are links.
 */
@Serializable
data class Search(val terms: List<SearchTerm>) {
    private val types get() = terms.mapTo(HashSet()) { it.type }

    /** Whether it looks for words, which only the server can do. */
    val hasWords get() = terms.any { it is SearchTerm.Words }

    /** Whether the phone can tell on its own if a message fits (filter.ts can_apply_locally). */
    val isLocal get() = terms.none { it is SearchTerm.Words || it is SearchTerm.Mentions }

    /** The day to open at. */
    val day: LocalDate? get() = terms.firstNotNullOfOrNull { (it as? SearchTerm.Date)?.day }

    /** The message to open at. */
    val near: Long? get() = terms.firstNotNullOfOrNull { (it as? SearchTerm.Near)?.messageId }

    /**
     * Whether it may find some messages of a conversation and leave out others between them, so
     * that every result says where it's from (filter.ts contains_no_partial_conversations).
     */
    val isPartial get() = types.any { it !in WHOLE_CONVERSATIONS }

    /** Whether looking at the results may mark them read (filter.ts can_mark_messages_read). */
    val marksRead: Boolean
        get() {
            val sorted = terms.map { it.type }.sorted()
            return sorted in MARKS_READ || ((sorted - "near") in CONVERSATIONS && "near" in sorted)
        }

    /** Whether it opens at the first unread message (filter.ts allow_use_first_unread_when_narrowing). */
    val opensAtUnread: Boolean
        get() {
            val kinds = terms.filterIsInstance<SearchTerm.Is>().map { it.kind }
            return near == null && (marksRead || (kinds.isNotEmpty() && IsKind.STARRED !in kinds))
        }

    /**
     * Whether it may leave out messages of public channels that never reached you, which
     * [inPublicChannels] finds (filter.ts may_have_incomplete_message_history).
     */
    fun mayMissHistory(selfUserId: Int): Boolean {
        val wanted = terms.filter { !it.isNegated }
        return when {
            wanted.any { it is SearchTerm.InChannel || it is SearchTerm.Channels } -> false
            wanted.any { it is SearchTerm.Dm || it is SearchTerm.DmIncluding } -> false
            wanted.any { it is SearchTerm.Is && it.kind != IsKind.RESOLVED } -> false
            else -> toNarrow(selfUserId).let { it != Narrow.CombinedFeed && it != Narrow.Reactions }
        }
    }

    /** The web app's "Search all public channels". */
    fun inPublicChannels(): Search = Search(listOf(SearchTerm.Channels(ChannelsKind.PUBLIC)) + terms)

    /**
     * The view that shows the same, which has what's saved on the phone, or [Narrow.Search] for
     * what only the server can find.
     */
    fun toNarrow(selfUserId: Int): Narrow {
        val single = terms.singleOrNull()
        if (single is SearchTerm.In && single.kind == InKind.HOME && !single.isNegated) return Narrow.CombinedFeed
        if (single is SearchTerm.Is && single.kind == IsKind.MUTED && single.isNegated) return Narrow.CombinedFeed
        if (terms.none { it.isNegated }) {
            when (single) {
                is SearchTerm.InChannel -> return Narrow.InChannel(single.channelId)

                is SearchTerm.Dm -> return Narrow.InConversation(Conversation.Direct.of(single.userIds, selfUserId))

                is SearchTerm.Sender -> return Narrow.SentBy(single.userId)

                is SearchTerm.Is -> when (single.kind) {
                    IsKind.DM -> return Narrow.AllDirect
                    IsKind.STARRED -> return Narrow.Starred
                    IsKind.MENTIONED -> return Narrow.Mentions
                    else -> Unit
                }

                else -> Unit
            }
            if (terms.size == 2) {
                val channel = terms.firstNotNullOfOrNull { it as? SearchTerm.InChannel }
                val topic = terms.firstNotNullOfOrNull { it as? SearchTerm.Topic }
                if (channel != null && topic != null) {
                    return Narrow.InConversation(Conversation.Topic(channel.channelId, topic.topic))
                }
                if (SearchTerm.Has(HasKind.REACTION) in terms && SearchTerm.Sender(selfUserId) in terms) return Narrow.Reactions
            }
        }
        return Narrow.Search(this)
    }

    /** What was searched for stays out of logs and crash reports. */
    override fun toString() = "Search(${terms.size} terms)"

    companion object {
        /** Without what says the same twice: every direct message is one, and so on (filter.ts _fix_redundant_is_private). */
        fun of(terms: List<SearchTerm>): Search {
            val hasDm = terms.any { it is SearchTerm.Dm && !it.isNegated }
            return Search(terms.distinct().filterNot { hasDm && it == SearchTerm.Is(IsKind.DM) })
        }

        private val WHOLE_CONVERSATIONS = setOf(
            "channel", "not-channel", "topic", "not-topic", "dm", "dm-including", "not-dm-including",
            "is-dm", "not-is-dm", "is-resolved", "not-is-resolved", "is-followed", "not-is-followed", "is-muted", "not-is-muted",
            "in-home", "in-all", "channels-public", "not-channels-public", "channels-archived", "not-channels-archived",
            "channels-web-public", "not-channels-web-public", "near", "with", "date",
        )

        private val CONVERSATIONS = setOf(listOf("channel", "topic"), listOf("dm"))

        /** Sorted by name each. */
        private val MARKS_READ = setOf(
            emptyList(), listOf("channel", "topic", "with"), listOf("channel", "topic"), listOf("dm", "with"), listOf("dm"),
            listOf("channel"), listOf("is-dm"), listOf("not-is-dm"), listOf("is-resolved"), listOf("in-home"),
            listOf("not-is-muted"), listOf("in-all"), listOf("not-channels-archived"),
        )
    }
}

/** The search that finds the same messages, for searching within a view. */
fun Narrow.toSearch(selfUserId: Int): Search = when (this) {
    is Narrow.InConversation -> when (conversation) {
        is Conversation.Topic -> Search(listOf(SearchTerm.InChannel(conversation.channelId), SearchTerm.Topic(conversation.topic)))
        is Conversation.Direct -> Search(listOf(SearchTerm.Dm(conversation.recipientIds(selfUserId))))
    }

    is Narrow.InChannel -> Search(listOf(SearchTerm.InChannel(channelId)))

    // leaves out muted conversations
    Narrow.CombinedFeed -> Search(listOf(SearchTerm.In(InKind.HOME)))

    Narrow.Mentions -> Search(listOf(SearchTerm.Is(IsKind.MENTIONED)))

    Narrow.Reactions -> Search(listOf(SearchTerm.Has(HasKind.REACTION), SearchTerm.Sender(selfUserId)))

    Narrow.Starred -> Search(listOf(SearchTerm.Is(IsKind.STARRED)))

    Narrow.AllDirect -> Search(listOf(SearchTerm.Is(IsKind.DM)))

    is Narrow.SentBy -> Search(listOf(SearchTerm.Sender(userId)))

    is Narrow.Search -> search
}

/** The `narrow` parameter of the API (message_fetch.ts get_narrow_for_message_fetch). The day goes as the anchor instead. */
fun Search.toApi(): JsonArray = buildJsonArray {
    for (term in terms) {
        when (term) {
            is SearchTerm.Words -> add(term, JsonPrimitive(term.text))

            is SearchTerm.InChannel -> add(term, JsonPrimitive(term.channelId))

            is SearchTerm.Channels -> add(term, JsonPrimitive(term.kind.operand))

            is SearchTerm.Topic -> add(term, JsonPrimitive(term.topic))

            is SearchTerm.Dm -> add(term, JsonArray(term.userIds.map(::JsonPrimitive)))

            // The server takes one person at a time.
            is SearchTerm.DmIncluding -> term.userIds.forEach { add(term, JsonPrimitive(it)) }

            is SearchTerm.Sender -> add(term, JsonPrimitive(term.userId))

            is SearchTerm.Mentions -> add(term, JsonPrimitive(term.userId))

            is SearchTerm.Has -> add(term, JsonPrimitive(term.kind.operand))

            is SearchTerm.Is -> add(term, JsonPrimitive(term.kind.operand))

            is SearchTerm.In -> add(term, JsonPrimitive(term.kind.operand))

            is SearchTerm.Id -> add(term, JsonPrimitive(term.messageId.toString()))

            is SearchTerm.Near -> add(term, JsonPrimitive(term.messageId.toString()))

            is SearchTerm.With -> add(term, JsonPrimitive(term.messageId.toString()))

            is SearchTerm.Date -> Unit
        }
    }
}

private fun JsonArrayBuilder.add(term: SearchTerm, operand: JsonElement) = addJsonObject {
    put("operator", term.operator)
    put("operand", operand)
    if (term.isNegated) put("negated", true)
}
