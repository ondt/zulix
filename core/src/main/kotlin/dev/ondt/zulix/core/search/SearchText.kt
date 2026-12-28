package dev.ondt.zulix.core.search

import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.InKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import java.net.URLDecoder
import java.time.DateTimeException
import java.time.LocalDate

/** A piece of a typed search: an operator with its operand, or the words between two of them. */
class TypedTerm internal constructor(
    /** By its current name, whatever older name was typed. [WORDS] for words. */
    val operator: String,
    /** Without quotes, as typed otherwise: a name stays a name. */
    val operand: String,
    val isNegated: Boolean,
    /** Exactly as typed. */
    val text: String,
    /** What it means, or null if it means nothing: there's no such channel, for example. */
    val term: SearchTerm?,
) {
    /** An operator whose operand is yet to be typed. */
    val isHalfTyped get() = operator != WORDS && text.endsWith(":")

    /** What was searched for stays out of logs and crash reports. */
    override fun toString() = "TypedTerm"

    companion object {
        const val WORDS = "search"
    }
}

/** Typed text, taken apart. */
class TypedSearch internal constructor(val terms: List<TypedTerm>) {
    /** The first piece that means nothing. An operator you're still typing the operand of isn't one. */
    val invalid: TypedTerm? get() = finished.find { it.term == null }

    private val finished get() = if (terms.lastOrNull()?.isHalfTyped == true) terms.dropLast(1) else terms

    /** What to search for, or null if nothing is typed yet or something typed is [invalid]. */
    val search: Search?
        get() {
            val terms = finished.map { it.term ?: return null }
            return if (terms.isEmpty()) null else Search.of(terms)
        }

    override fun toString() = "TypedSearch(${terms.size} terms)"
}

/** The names of today for the operators that had others (filter_util.ts canonicalize_operator). */
private val OLD_NAMES = mapOf(
    "stream" to "channel",
    "streams" to "channels",
    "subject" to "topic",
    "from" to "sender",
    "pm-with" to "dm",
    "group-pm-with" to "dm-including",
)

private val OPERATORS = setOf(
    "channel", "channels", "topic", "dm", "dm-including", "sender", "mentions", "has", "is", "in", "id", "near", "with",
    "date", TypedTerm.WORDS,
)

internal fun currentOperator(operator: String): String = OLD_NAMES[operator] ?: operator

private val PERSON_OPERATORS = setOf("dm", "dm-including", "sender", "mentions")

/** A word or a phrase in quotes, after an operator or not (filter.ts parse). */
private val TOKEN = Regex("""([^\s:]+:)?("[^"]+"?|\S+)""")

private val CURLY_QUOTES = Regex("[\u201C\u201D]")

/** Takes typed [text] apart the way the web app does (filter.ts parse and convert_suggestion_to_term). */
fun parseSearch(text: String, realm: RealmState): TypedSearch {
    val terms = ArrayList<TypedTerm>()
    val words = ArrayList<String>()
    fun endWords() {
        if (words.isEmpty()) return
        val typed = words.joinToString(" ")
        terms += TypedTerm(TypedTerm.WORDS, typed, false, typed, SearchTerm.Words(typed.replace(CURLY_QUOTES, "\"")))
        words.clear()
    }
    for (match in TOKEN.findAll(text)) {
        val token = match.value
        val name = token.substringBefore(':', missingDelimiterValue = "").lowercase()
        val isNegated = name.startsWith("-")
        val operator = currentOperator(name.removePrefix("-"))
        // Something else with a colon in it, such as a link, is words.
        if (token.startsWith('"') || operator !in OPERATORS) {
            words += token
            continue
        }
        val operand = decodeTyped(token.substringAfter(':'), isPerson = operator in PERSON_OPERATORS)
        // As the server refuses an empty one.
        if (operator == TypedTerm.WORDS) {
            if (operand.isBlank()) continue
            endWords()
            terms += TypedTerm(operator, operand, isNegated, token, SearchTerm.Words(operand, isNegated))
            continue
        }
        endWords()
        terms += TypedTerm(operator, operand, isNegated, token, realm.term(operator, operand, isNegated))
    }
    endWords()
    return TypedSearch(terms)
}

/** The terms that are finished in some typed text, and the [text] without them. */
class FinishedTerms internal constructor(val terms: List<SearchTerm>, val text: String, val cursor: Int) {
    /** What was searched for stays out of logs and crash reports. */
    override fun toString() = "FinishedTerms"
}

/**
 * Takes out of [text] the operators with an operand that can't go on: a space or another operator follows it, or a
 * closing quote ends it. With [isDone] nothing more is typed, so all that mean something are. Words and what means
 * nothing stay. The [cursor] stays where it was among the rest.
 */
fun takeFinished(text: String, cursor: Int, realm: RealmState, isDone: Boolean = false): FinishedTerms {
    val tokens = TOKEN.findAll(text).toList()
    val pieces = tokens.map { token ->
        val typed = parseSearch(token.value, realm).terms.singleOrNull()
        typed?.takeIf { it.operator != TypedTerm.WORDS || it.isNegated }
    }
    val terms = ArrayList<SearchTerm>()
    val rest = StringBuilder(text)
    var newCursor = cursor
    for (index in tokens.indices.reversed()) {
        val typed = pieces[index] ?: continue
        val term = typed.term ?: continue
        val range = tokens[index].range
        val isEnded = typed.text.length > typed.text.indexOf(':') + 2 && typed.text.endsWith('"')
        val isFollowed = range.last < text.lastIndex
        val isBeforeOperator = pieces.getOrNull(index + 1) != null
        if (!isDone && !isEnded && !(isFollowed && (isBeforeOperator || !realm.mayGoOn(typed)))) continue
        terms += term
        // With the space after it.
        val end = if (isFollowed) range.last + 2 else range.last + 1
        rest.delete(range.first, end)
        newCursor = if (newCursor >= end) newCursor - (end - range.first) else minOf(newCursor, range.first)
    }
    return FinishedTerms(terms.asReversed(), rest.toString(), newCursor)
}

/** Whether a space may be inside the operand: `sender:Ann` may become `sender:Ann Lee`. */
private fun RealmState.mayGoOn(typed: TypedTerm): Boolean {
    val start = typed.operand.substringAfterLast(',').trim() + " "
    return when (typed.operator) {
        "channel" -> (channels.values + otherChannels.values).any { it.name.startsWith(start, ignoreCase = true) }
        in PERSON_OPERATORS -> users.values.any { it.name.startsWith(start, ignoreCase = true) }
        "topic", TypedTerm.WORDS -> !typed.text.endsWith('"')
        else -> false
    }
}

/** filter.ts decodeOperand. A + is a space, except in a name of a person. */
private fun decodeTyped(typed: String, isPerson: Boolean): String {
    val text = typed.trim().replace("\"", "").replace(CURLY_QUOTES, "")
    val spaced = if (isPerson) text else text.replace('+', ' ')
    return runCatching { URLDecoder.decode(spaced.replace("+", "%2B"), "UTF-8") }.getOrDefault(spaced)
}

private fun RealmState.term(operator: String, operand: String, isNegated: Boolean): SearchTerm? = when (operator) {
    "channel" -> channelNamed(operand)?.let { SearchTerm.InChannel(it, isNegated) }
    "channels" -> ChannelsKind.of(operand.lowercase())?.let { SearchTerm.Channels(it, isNegated) }
    "topic" -> SearchTerm.Topic(operand, isNegated)
    "dm" -> peopleNamed(operand)?.let { SearchTerm.Dm(it, isNegated) }
    "dm-including" -> peopleNamed(operand)?.let { SearchTerm.DmIncluding(it, isNegated) }
    "sender" -> personNamed(operand)?.let { SearchTerm.Sender(it, isNegated) }
    "mentions" -> personNamed(operand)?.let { mentions(it, isNegated) }
    else -> plainTerm(operator, operand, isNegated)
}

/** Mentions of yourself are kept as a flag, which knows of groups and everyone too. */
internal fun RealmState.mentions(userId: Int, isNegated: Boolean): SearchTerm =
    if (userId == selfUserId) SearchTerm.Is(IsKind.MENTIONED, isNegated) else SearchTerm.Mentions(userId, isNegated)

/** A term whose operand is neither a channel, a topic nor a person: it's written the same in text and in links. */
internal fun plainTerm(operator: String, operand: String, isNegated: Boolean): SearchTerm? = when (operator) {
    "has" -> HasKind.of(operand.lowercase())?.let { SearchTerm.Has(it, isNegated) }
    "is" -> IsKind.of(operand.lowercase())?.let { SearchTerm.Is(it, isNegated) }
    "in" -> InKind.of(operand.lowercase())?.let { SearchTerm.In(it, isNegated) }
    "id" -> messageId(operand, isNegated)?.let(SearchTerm::Id)
    "near" -> messageId(operand, isNegated)?.let(SearchTerm::Near)
    "with" -> messageId(operand, isNegated)?.let(SearchTerm::With)
    "date" -> dayNamed(operand)?.takeIf { !isNegated }?.let(SearchTerm::Date)
    else -> null
}

/** The server refuses larger ones than a browser can write exactly. */
private const val MAX_ID = (1L shl 53) - 1

private fun messageId(operand: String, isNegated: Boolean) = operand.toLongOrNull()?.takeIf { !isNegated && it in 0..MAX_ID }

private val DAY = Regex("""\d{4}-\d\d-\d\d""")

/** As the field's pills show it too. */
private fun dayNamed(operand: String): LocalDate? = when (operand.lowercase()) {
    "today" -> LocalDate.now()
    "yesterday" -> LocalDate.now().minusDays(1)
    else -> parseDay(operand)
}

/** A day as the web app takes it (date_util.ts is_date_valid): not before 1970 nor after this year. */
internal fun parseDay(operand: String): LocalDate? = try {
    operand.takeIf(DAY::matches)?.let(LocalDate::parse)?.takeIf { it.year in 1970..LocalDate.now().year }
} catch (_: DateTimeException) {
    null
}

private fun RealmState.channelNamed(operand: String): Int? {
    if (operand.isNotEmpty() && operand.all { it in '0'..'9' }) return operand.toIntOrNull()?.takeIf { channel(it) != null }
    return (
        channels.values.find { it.name.equals(operand, ignoreCase = true) }
            ?: otherChannels.values.find { it.name.equals(operand, ignoreCase = true) }
        )
        ?.id
}

private fun RealmState.peopleNamed(operand: String): List<Int>? =
    operand.split(',').map { personNamed(it) ?: return null }.distinct().sorted()

/** An ID, "me", a name that only one person has, or `Name|id` for one of several. */
private fun RealmState.personNamed(operand: String): Int? {
    val name = operand.trim()
    if (name.equals("me", ignoreCase = true)) return selfUserId
    name.toIntOrNull()?.let { id -> return id.takeIf { it in users } }
    users.values.filter { it.name.equals(name, ignoreCase = true) }.singleOrNull()?.let { return it.id }
    val id = name.substringAfterLast('|', "").toIntOrNull() ?: return null
    return id.takeIf { users[it]?.name.equals(name.substringBeforeLast('|').trim(), ignoreCase = true) }
}

/** As you'd type it, with names, for the search field and the list of recent searches. */
fun Search.toText(realm: RealmState): String = terms.joinToString(" ") { it.toText(realm) }

fun SearchTerm.toText(realm: RealmState): String {
    if (this is SearchTerm.Words && !isNegated) return text
    return "${if (isNegated) "-" else ""}$operator:${operand(realm)}"
}

private fun SearchTerm.operand(realm: RealmState): String = when (this) {
    is SearchTerm.Words -> encodeTyped(text)
    is SearchTerm.InChannel -> channelText(realm)
    is SearchTerm.Channels -> kind.operand
    is SearchTerm.Topic -> encodeTyped(topic)
    is SearchTerm.Dm -> realm.peopleText(userIds)
    is SearchTerm.DmIncluding -> realm.peopleText(userIds)
    is SearchTerm.Sender -> realm.peopleText(listOf(userId))
    is SearchTerm.Mentions -> realm.peopleText(listOf(userId))
    is SearchTerm.Has -> kind.operand
    is SearchTerm.Is -> kind.operand
    is SearchTerm.In -> kind.operand
    is SearchTerm.Id -> "$messageId"
    is SearchTerm.Near -> "$messageId"
    is SearchTerm.With -> "$messageId"
    is SearchTerm.Date -> "$day"
}

/** Its name, or its ID where the name wouldn't be read back as this channel. */
private fun SearchTerm.InChannel.channelText(realm: RealmState): String {
    val name = realm.channel(channelId)?.name
    return if (name != null && realm.channelNamed(name) == channelId) encodeTyped(name) else "$channelId"
}

private fun RealmState.peopleText(ids: List<Int>): String {
    val names = ids.map { id ->
        val name = users[id]?.name.orEmpty()
        when {
            // A comma is between two people, and the rest wouldn't be read back as this person.
            ',' in name || name.isEmpty() -> "$id"

            personNamed(name) == id -> name

            personNamed("$name|$id") == id -> "$name|$id"

            else -> "$id"
        }
    }
    return encodeTyped(names.joinToString(","), isPerson = true)
}

/** In quotes where there's a space, and with what [decodeTyped] would take as something else written so that it won't. */
private fun encodeTyped(text: String, isPerson: Boolean = false): String {
    val encoded = text.replace("%", "%25").replace("\"", "%22").let { if (isPerson) it else it.replace("+", "%2B") }
    return if (encoded.isEmpty() || encoded.any { it.isWhitespace() }) "\"$encoded\"" else encoded
}

/** What it finds, in words (filter.ts parts_for_describe). */
fun Search.describe(realm: RealmState): String {
    if (terms.isEmpty()) return "combined feed"
    val (channel, topic) = terms.first() to terms.getOrNull(1)
    if (channel is SearchTerm.InChannel && !channel.isNegated && topic is SearchTerm.Topic && !topic.isNegated) {
        val place = "messages in #${realm.channel(channel.channelId)?.name.orEmpty()} > ${realm.topicName(topic.topic)}"
        return (listOf(place) + terms.drop(2).map { it.describe(realm) }).joinToString(", ")
    }
    return terms.joinToString(", ") { it.describe(realm) }
}

private fun SearchTerm.describe(realm: RealmState): String {
    fun names(ids: List<Int>) = ids.joinToString(", ", transform = realm::userName)
    if (this is SearchTerm.Words) return if (isNegated) "exclude $text" else "search for $text"
    if (this is SearchTerm.Is && kind == IsKind.RESOLVED && isNegated) return "unresolved topics"
    val what = when (this) {
        is SearchTerm.Words -> text

        is SearchTerm.InChannel -> "messages in #${realm.channel(channelId)?.name.orEmpty()}"

        is SearchTerm.Channels -> when (kind) {
            ChannelsKind.PUBLIC -> "all public channels"
            ChannelsKind.WEB_PUBLIC -> "all web-public channels"
            ChannelsKind.ARCHIVED -> "archived channels"
        }

        is SearchTerm.Topic -> "topic ${realm.topicName(topic)}"

        is SearchTerm.Dm -> "direct messages with ${names(userIds)}"

        is SearchTerm.DmIncluding -> "direct messages including ${names(userIds)}"

        is SearchTerm.Sender -> "sent by ${realm.userName(userId)}"

        is SearchTerm.Mentions -> "messages mentioning ${realm.userName(userId)}"

        is SearchTerm.Has -> when (kind) {
            HasKind.IMAGE -> "messages with images"
            HasKind.LINK -> "messages with links"
            HasKind.ATTACHMENT -> "messages with attachments"
            HasKind.REACTION -> "messages with reactions"
        }

        is SearchTerm.Is -> kind.description

        is SearchTerm.In -> "messages in ${kind.operand}"

        is SearchTerm.Id -> "message ID $messageId"

        is SearchTerm.Near -> "messages around $messageId"

        is SearchTerm.With -> "the conversation of message $messageId"

        is SearchTerm.Date -> "messages sent around $day"
    }
    return if (isNegated) "exclude $what" else what
}

/** search_suggestion.ts descriptions. */
internal val IsKind.description: String
    get() = when (this) {
        IsKind.DM -> "direct messages"
        IsKind.STARRED -> "starred messages"
        IsKind.MENTIONED -> "messages that mention you"
        IsKind.FOLLOWED -> "followed topics"
        IsKind.ALERTED -> "alerted messages"
        IsKind.UNREAD -> "unread messages"
        IsKind.MUTED -> "muted messages"
        IsKind.RESOLVED -> "resolved topics"
    }

/** Someone you can't see has no name to search by. */
internal val User.isSearchable get() = !isInaccessible && !isDeleted
