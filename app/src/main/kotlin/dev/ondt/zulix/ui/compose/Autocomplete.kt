package dev.ondt.zulix.ui.compose

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import java.text.Normalizer

sealed interface Suggestion {
    data class Person(val user: User, override val insertion: String) : Suggestion
    data class InChannel(val channel: Channel, override val insertion: String) : Suggestion

    val insertion: String
}

/** A name being typed, such as "@aar", from its sigil to the cursor. */
data class Query(val start: Int, val end: Int, val sigil: Char, val text: String)

private const val MAX_QUERY = 30
private const val MAX_SUGGESTIONS = 8

/** Finds an unfinished @mention or #channel right before the cursor. */
fun findQuery(text: CharSequence, cursor: Int): Query? {
    for (index in cursor - 1 downTo (cursor - MAX_QUERY).coerceAtLeast(0)) {
        when (val char = text[index]) {
            '\n', '*' -> return null

            '@', '#' -> {
                // "me@example.com" isn't a mention.
                if (index > 0 && (text[index - 1].isLetterOrDigit() || text[index - 1] == char)) return null
                val query = text.substring(index + 1, cursor)
                return if (query.startsWith(' ')) null else Query(index, cursor, char, query)
            }
        }
    }
    return null
}

/** Best matches first: start of the name, then start of another word. */
fun RealmState.suggest(query: Query): List<Suggestion> {
    val wanted = query.text.folded()
    fun rank(name: String): Int? = name.folded().let {
        when {
            it.startsWith(wanted) -> 0
            it.split(' ', '-', '_', '.').any { word -> word.startsWith(wanted) } -> 1
            else -> null
        }
    }
    return if (query.sigil == '#') {
        channels.values.filterNot { it.isArchived }
            .mapNotNull { channel -> rank(channel.name)?.let { it to channel } }
            .sortedWith(compareBy({ it.first }, { it.second.name.lowercase() }))
            .take(MAX_SUGGESTIONS)
            .map { (_, channel) -> Suggestion.InChannel(channel, "#**${channel.name}** ") }
    } else {
        val active = users.values.filter { it.isActive }
        active.mapNotNull { user -> rank(user.name)?.let { it to user } }
            .sortedWith(compareBy({ it.first }, { it.second.isBot }, { it.second.name.lowercase() }))
            .take(MAX_SUGGESTIONS)
            .map { (_, user) ->
                // Two people can share a name. The ID says which one is meant.
                val isAmbiguous = active.count { it.name == user.name } > 1
                Suggestion.Person(user, if (isAmbiguous) "@**${user.name}|${user.id}** " else "@**${user.name}** ")
            }
    }
}

/**
 * The topics among [topics] that fit what's typed for one's name, as the web app's composebox_typeahead.ts
 * initialize_topic_edit_typeahead: best matches first, and otherwise in the order they come. Not
 * the topic that's typed in full already.
 */
fun RealmState.suggestTopics(topics: List<String>, typed: String): List<String> {
    val wanted = typed.trim().folded()
    fun rank(name: String): Int? = name.folded().let {
        when {
            it == wanted -> null
            it.startsWith(wanted) -> 0
            " $wanted" in it -> 1
            else -> null
        }
    }
    return topics.mapNotNull { topic -> rank(topicName(topic))?.let { it to topic } }
        .sortedBy { it.first }
        .take(MAX_SUGGESTIONS)
        .map { it.second }
}

private val ACCENTS = Regex("\\p{M}+")

/** Lowercase without accents, so "zofie" finds "Žofie". */
internal fun String.folded() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** The same quote-and-reply text the web app writes. */
fun quote(message: Message, source: String, link: String): String {
    val longestFence = Regex("`{3,}").findAll(source).maxOfOrNull { it.value.length } ?: 2
    val fence = "`".repeat(maxOf(3, longestFence + 1))
    return "@_**${message.senderName}|${message.senderId}** [said]($link):\n${fence}quote\n${source.trim()}\n$fence\n"
}

fun composeTarget(conversation: Conversation, realm: RealmState): String = when (conversation) {
    is Conversation.Topic -> "#${realm.channel(conversation.channelId)?.name ?: "?"} > ${realm.topicName(conversation.topic)}"
    is Conversation.Direct -> realm.directName(conversation)
}
