package dev.ondt.zulix.core.search

import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.type
import dev.ondt.zulix.core.session.RealmState
import java.text.Normalizer
import java.time.LocalDate

/** An operator without its operand, for you to go on typing. */
data class OpenOperator(val operator: String, val isNegated: Boolean)

/** What you may be typing: a whole search, which can be run, or one that ends with an operator to complete. */
data class SearchSuggestion(val terms: List<SearchTerm>, val open: OpenOperator? = null) {
    /** For the search field. */
    fun toText(realm: RealmState): String =
        (terms.map { it.toText(realm) } + listOfNotNull(open?.let { "${if (it.isNegated) "-" else ""}${it.operator}:" })).joinToString(" ")

    /** What it finds, in words (filter.ts operator_to_prefix for the operator to complete). */
    fun describe(realm: RealmState): String {
        val whole = if (terms.isEmpty()) null else Search(terms).describe(realm)
        val open = open?.let {
            val what = when (it.operator) {
                "channel" -> "messages in a specific channel"
                "channels" -> "channel type"
                "date" -> return@let "messages sent around a specific date"
                "near" -> "messages around"
                "topic" -> "topic"
                "sender" -> "sent by"
                "dm" -> "direct messages with"
                "dm-including" -> "direct messages including"
                "mentions" -> "messages mentioning"
                else -> it.operator
            }
            if (it.isNegated) "exclude $what" else what
        }
        return listOfNotNull(whole, open).joinToString(", ")
    }

    /** What was searched for stays out of logs and crash reports. */
    override fun toString() = "SearchSuggestion"
}

/** The web app's MAX_ITEMS (bootstrap_typeahead.ts). */
private const val MOST = 50

/**
 * What to offer while [typed] is being typed, best first, as the web app does
 * (search_suggestion.ts get_suggestions). [within] is what the search is limited to besides the
 * text, which every suggestion starts with. [topics] are those known of each channel you're in,
 * newest first.
 */
fun searchSuggestions(
    typed: TypedSearch,
    /** Whether a space follows the text, so that its last term is complete. */
    isLastComplete: Boolean,
    within: Search?,
    realm: RealmState,
    topics: Map<Int, List<String>>,
    /** How many of each kind to offer for words, where every kind may fit, so that none leaves no room for the others. */
    mostOfKind: Int = MOST,
    /** Those who wrote the messages you have, whom you more likely mean than others with a similar name. */
    writers: Set<Int> = emptySet(),
): List<SearchSuggestion> = Suggester(realm, topics, mostOfKind, writers).suggest(typed, isLastComplete, within?.terms.orEmpty())

/** What's being typed now: the last piece of the text, or [NONE] before one is begun. */
private class Last(
    val operator: String,
    /** As typed. */
    val operand: String,
    val isNegated: Boolean,
    val term: SearchTerm?,
) {
    val isWords get() = operator == TypedTerm.WORDS

    /** Whether it's a word that starts as something negated does. */
    val isNegating get() = isNegated || (isWords && operand.startsWith("-"))

    /** The way it's compared with suggestions written the same way. */
    val text = when {
        isWords -> operand
        operator.isEmpty() -> ""
        else -> "${if (isNegated) "-" else ""}$operator:$operand"
    }.lowercase()

    companion object {
        val NONE = Last("", "", false, null)
    }
}

/**
 * What makes no sense together (search_suggestion.ts incompatible_patterns): terms by operator, or
 * by operator and operand. A negated term is no obstacle.
 */
private val INCOMPATIBLE: Map<String, List<String>> = run {
    val common = listOf("is-dm", "channel", "dm-including", "dm", "in")
    val notDirect = listOf("is-dm", "dm", "dm-including")
    mapOf(
        "channel" to common + "channels",
        "channels" to common + "channels",
        "channels-public" to common + listOf("channels-public", "channels-web-public"),
        "channels-web-public" to common + listOf("channels-public", "channels-web-public"),
        "channels-archived" to common + "channels-archived",
        "topic" to notDirect + "topic",
        "dm" to listOf("dm", "channel", "channels", "is-resolved"),
        "dm-including" to listOf("channel", "channels"),
        "is-resolved" to notDirect + "is-resolved",
        "is-dm" to listOf("is-dm", "is-resolved", "channel", "dm", "in", "topic", "channels"),
        "mentions" to listOf("mentions"),
        "sender" to listOf("sender"),
        "is-followed" to notDirect + "is-followed",
        "is-muted" to listOf("is-muted", "in-home"),
        // Only the day would count.
        "date" to listOf("date", "near"),
        "near" to listOf("date"),
    )
}

private fun List<SearchTerm>.allow(what: String): Boolean {
    val patterns = INCOMPATIBLE[what] ?: listOf(what)
    return none { !it.isNegated && (it.operator in patterns || it.type in patterns) }
}

private class Suggester(
    private val realm: RealmState,
    private val topics: Map<Int, List<String>>,
    private val mostOfKind: Int,
    private val writers: Set<Int>,
) {
    /** Terms to add to those before, or an operator to complete. */
    private class Addition(val terms: List<SearchTerm>, val open: OpenOperator? = null)

    private val found = LinkedHashSet<SearchSuggestion>()

    fun suggest(typed: TypedSearch, isLastComplete: Boolean, within: List<SearchTerm>): List<SearchSuggestion> {
        val pieces = typed.terms
        val isComplete = isLastComplete && pieces.lastOrNull()?.let { it.operator != TypedTerm.WORDS && it.term != null } == true
        if (pieces.isEmpty() || isComplete) {
            val base = within + pieces.mapNotNull { it.term }
            if (pieces.isNotEmpty()) push(base)
            run(Last.NONE, base)
            return found.take(MOST)
        }
        var last = pieces.last().let { Last(it.operator, it.operand, it.isNegated, it.term) }
        var before = pieces.dropLast(1)
        val previous = before.lastOrNull()
        if (last.isWords && previous != null) {
            if (previous.operator == "channel" || previous.operator == "topic") {
                suggestLongName(last, previous, within + before.dropLast(1).mapNotNull { it.term })
                return found.take(MOST)
            }
            // "sender:Ted sm" is for Ted Smith.
            if (previous.operator in PEOPLE) {
                val longer = Last(previous.operator, "${previous.operand} ${last.operand}", previous.isNegated, null)
                // After a whole name, it's likely something else.
                if (previous.term == null || peopleFor(longer).isNotEmpty()) {
                    last = longer
                    before = before.dropLast(1)
                }
            }
        }
        val base = within + before.mapNotNull { it.term }
        // First the search as it stands, if it's one.
        val whole = if (last.isWords) SearchTerm.Words(last.operand) else last.term?.takeIf { before.all { it.term != null } }
        if (whole != null) push(base + whole)
        run(last, base)
        return found.take(MOST)
    }

    private fun push(terms: List<SearchTerm>, open: OpenOperator? = null) {
        found += SearchSuggestion(terms.distinct(), open)
    }

    private fun attach(base: List<SearchTerm>, additions: List<Addition>) {
        for (addition in additions) {
            val group = addition.terms.singleOrNull()
            // Another person in a group takes the place of the group so far.
            val isLarger = when (val last = base.lastOrNull()) {
                is SearchTerm.Dm -> group is SearchTerm.Dm && group.userIds.containsAll(last.userIds)
                is SearchTerm.DmIncluding -> group is SearchTerm.DmIncluding && group.userIds.containsAll(last.userIds)
                else -> false
            }
            push((if (isLarger) base.dropLast(1) else base) + addition.terms, addition.open)
        }
    }

    /** Every kind of suggestion, in the web app's order (build_filterer_list). */
    private fun run(last: Last, base: List<SearchTerm>) {
        val people by lazy(LazyThreadSafetyMode.NONE) { peopleFor(last) }
        val kinds: List<() -> List<Addition>> = listOf(
            { largerGroups(last, base, isIncluding = false) },
            { largerGroups(last, base, isIncluding = true) },
            { channelKinds(last, base) },
            { operators(last, base) },
            { isFilters(last, base) },
            { sentByMe(last, base) },
            { channels(last, base) },
            { people("dm", last, base) { people } },
            { people("sender", last, base) { people } },
            { people("dm-including", last, base) { people } },
            { people("mentions", last, base) { people } },
            { topics(last, base) },
            { hasFilters(last, base) },
            { dates(last, base) },
        )
        val most = if (last.isWords) mostOfKind else MOST
        for (kind in kinds) if (found.size < MOST) attach(base, kind().take(most))
    }

    /**
     * For a space inside the name of a channel or a topic, as in `channel:core te`: both the longer
     * name and the short one followed by words (get_suggestions_for_multi_word_channel_or_topic).
     */
    private fun suggestLongName(last: Last, previous: TypedTerm, base: List<SearchTerm>) {
        val query = "${previous.operand} ${last.operand}"
        val longer: List<Pair<String, List<SearchTerm>>> = when {
            !base.allow(previous.operator) -> emptyList()

            previous.operator == "channel" ->
                channelsNamed(query).map { (id, name) -> name to listOf(SearchTerm.InChannel(id, previous.isNegated)) }

            else -> topicsNamed(query, base, base.channelId()).map { it.name.withoutCheck() to it.terms(base, previous.isNegated) }
        }
        val (strong, weak) = longer.partition { it.first.startsWith(query, ignoreCase = true) }
        strong.take(STRONG_ABOVE).forEach { push(base + it.second) }
        val withPrevious = base + listOfNotNull(previous.term)
        if (previous.term != null) {
            attach(withPrevious, operators(last, withPrevious))
            attach(withPrevious, isFilters(last, withPrevious))
            attach(withPrevious, sentByMe(last, withPrevious))
            attach(withPrevious, hasFilters(last, withPrevious))
        }
        push(withPrevious + SearchTerm.Words(last.operand))
        strong.drop(STRONG_ABOVE).forEach { push(base + it.second) }
        weak.forEach { push(base + it.second) }
        run(last, withPrevious)
    }

    // region People

    private fun largerGroups(last: Last, base: List<SearchTerm>, isIncluding: Boolean): List<Addition> {
        if (!last.isWords && last.operator.isNotEmpty()) return emptyList()
        val group = base.lastOrNull()
        val ids = when {
            isIncluding && group is SearchTerm.DmIncluding -> group.userIds
            !isIncluding && group is SearchTerm.Dm -> group.userIds
            else -> return emptyList()
        }
        val fits = matcher(last.operand)
        val newestWith = { user: User -> realm.recentDirect[Conversation.Direct.of(ids + user.id, realm.selfUserId)] ?: 0L }
        return realm.users.values.asSequence()
            .filter { it.isSearchable && it.id != realm.selfUserId && it.id !in ids && (last.operand.isEmpty() || fits(it)) }
            .sortedWith(compareByDescending(newestWith).then(byDirectMessages))
            .take(LARGER_GROUPS)
            .map { person ->
                val people = (ids + person.id).sorted()
                val isNegated = group.isNegated
                val term = if (isIncluding) SearchTerm.DmIncluding(people, isNegated) else SearchTerm.Dm(people, isNegated)
                Addition(if (isNegated && !isIncluding) listOf(SearchTerm.Is(IsKind.DM), term) else listOf(term))
            }.toList()
    }

    /** The newest message in any direct conversation with each person, for those you wrote with last to come first. */
    private val newestDirect: Map<Int, Long> by lazy(LazyThreadSafetyMode.NONE) {
        val newest = HashMap<Int, Long>()
        for ((conversation, id) in realm.recentDirect) for (user in conversation.otherUserIds) newest.merge(user, id, ::maxOf)
        newest
    }

    private val byDirectMessages: Comparator<User>
        get() = compareByDescending<User> { newestDirect[it.id] ?: 0L }.thenBy { !it.isActive }.thenBy { it.name.folded() }

    /** Every word starts a part of the name; or it's how the address starts, or the ID (people.ts build_person_matcher). */
    private fun matcher(query: String): (User) -> Boolean {
        val typed = query.trim().lowercase()
        val words = typed.folded().split(' ').filter { it.isNotEmpty() }
        return { user ->
            val names = user.name.folded().split(' ')
            "${user.id}" == typed || (typed.isNotEmpty() && (user.deliveryEmail ?: "").lowercase().startsWith(typed)) ||
                words.all { word -> names.any { it.startsWith(word) } }
        }
    }

    private fun peopleFor(last: Last): List<User> {
        val fits = matcher(if (last.isDirect) "" else last.operand)
        val all = realm.users.values.filter { it.isSearchable && fits(it) }
        // The web app leaves out the others then (people.ts get_people_for_search_bar), here they only come later.
        val (writing, silent) = all.partition { it.id in writers }
        val groups = if (writing.size >= ENOUGH_WRITERS) listOf(writing, silent) else listOf(all)
        return groups.flatMap { it.sortedWith(byDirectMessages) }.take(MOST)
    }

    private val Last.isDirect get() = operator == "is" && operand.lowercase() == "dm"

    private fun people(operator: String, last: Last, base: List<SearchTerm>, people: () -> List<User>): List<Addition> {
        // After "is:dm", with whom.
        val isWanted = last.isWords || last.operator == operator || (operator == "dm" && last.isDirect)
        if (!isWanted || !base.allow(operator)) return emptyList()
        val isNegated = last.isNegated && !last.isDirect
        return people().map { person ->
            when (operator) {
                "dm" -> Addition(listOfNotNull(SearchTerm.Is(IsKind.DM).takeIf { isNegated }, SearchTerm.Dm(listOf(person.id), isNegated)))
                "dm-including" -> Addition(listOf(SearchTerm.DmIncluding(listOf(person.id), isNegated)))
                "sender" -> Addition(listOf(SearchTerm.Sender(person.id, isNegated)))
                else -> Addition(listOf(realm.mentions(person.id, isNegated)))
            }
        }
    }

    private fun sentByMe(last: Last, base: List<SearchTerm>): List<Addition> {
        if (!base.allow("sender")) return emptyList()
        val sign = if (last.isNegating) "-" else ""
        val names =
            listOfNotNull("${realm.selfUserId}", realm.users[realm.selfUserId]?.email?.lowercase(), "me").map { "${sign}sender:$it" }
        val fits = last.text.isEmpty() || names.any { it.startsWith(last.text) } || "${sign}from".startsWith(last.text) ||
            last.text == "${sign}sent"
        return if (fits) listOf(Addition(listOf(SearchTerm.Sender(realm.selfUserId, last.isNegating)))) else emptyList()
    }

    // endregion

    // region Channels and topics

    /** The channels you're in with a word of the name starting with [query], by how well they match. */
    private fun channelsNamed(query: String): List<Pair<Int, String>> =
        realm.channels.values.filter { startsWord(query, it.name) }.sortedBy { it.name.lowercase() }
            .bestFirst(query) { it.name }.map { it.id to it.name }

    private fun channels(last: Last, base: List<SearchTerm>): List<Addition> {
        if (last.operator !in setOf("channel", TypedTerm.WORDS, "") || !base.allow("channel")) return emptyList()
        // "channel:7" is the channel with that ID, but may become "7th floor".
        val named = (last.term as? SearchTerm.InChannel)?.let { realm.channel(it.channelId)?.name }
        return listOfNotNull(named, last.operand).flatMap(::channelsNamed).distinct()
            .map { (id, _) -> Addition(listOf(SearchTerm.InChannel(id, last.isNegated))) }
    }

    private fun channelKinds(last: Last, base: List<SearchTerm>): List<Addition> {
        if (last.operator != "channels") return emptyList()
        val kinds = ChannelsKind.entries.filter { kind ->
            kind != ChannelsKind.WEB_PUBLIC || (realm.channels.values + realm.otherChannels.values).any { it.isWebPublic }
        }
        return filters(last, base, kinds.map { SearchTerm.Channels(it) to null })
    }

    private class KnownTopic(val channelId: Int, val name: String) {
        /** With its channel, unless the search is in one already. */
        fun terms(base: List<SearchTerm>, isNegated: Boolean): List<SearchTerm> =
            listOfNotNull(SearchTerm.InChannel(channelId).takeIf { base.channelId() == null }, SearchTerm.Topic(name, isNegated))
    }

    /** Of the channel [inChannel], or of all but those the search leaves out. */
    private fun topicsNamed(query: String, base: List<SearchTerm>, inChannel: Int?): List<KnownTopic> {
        val leftOut = base.mapNotNull { term -> (term as? SearchTerm.InChannel)?.takeIf { it.isNegated }?.channelId }
        val searched = if (inChannel != null) listOf(inChannel) else topics.keys.toList()
        val matching = searched.asSequence().filter { it !in leftOut }
            .flatMap { id -> topics[id].orEmpty().asSequence().map { KnownTopic(id, it) } }
            .filter { query.isEmpty() || startsWord(query, realm.topicName(it.name)) }
            .take(MOST_TOPICS).toList()
        if (query.isEmpty()) return matching.sortedBy { it.name.withoutCheck().lowercase() }
        return matching.bestFirst(query) { it.name.withoutCheck() }
    }

    private fun topics(last: Last, base: List<SearchTerm>): List<Addition> {
        val found = when {
            !base.allow("topic") -> return emptyList()

            // After a channel, its topics.
            last.operator == "channel" -> {
                val channel = last.term as? SearchTerm.InChannel ?: return emptyList()
                if (channel.isNegated) return emptyList()
                return topicsNamed("", base, channel.channelId).map { Addition(it.terms(base, isNegated = false)) }
            }

            last.operator == "topic" || last.isWords -> topicsNamed(last.operand, base, base.channelId())

            else -> return emptyList()
        }
        return found.map { Addition(it.terms(base, isNegated = last.operator == "topic" && last.isNegated)) }
    }

    // endregion

    // region Filters and operators

    private fun operators(last: Last, base: List<SearchTerm>): List<Addition> {
        if (!last.isWords && last.operator.isNotEmpty()) return emptyList()
        val isNegated = last.operand.startsWith("-")
        val choices = if (last.operator.isEmpty()) {
            listOf("channels", "channel", "date")
        } else {
            listOfNotNull(
                "channels", "channel", "topic", "dm", "dm-including", "sender", "near", "mentions", "date".takeIf { !isNegated },
                // For those who know the older names.
                "from", "pm-with", "streams", "stream",
            )
        }
        val typed = last.operand.removePrefix("-")
        return choices.filter { startsWord(typed, it) && base.allow(currentOperator(it)) }.map(::currentOperator).distinct()
            .map { Addition(emptyList(), OpenOperator(it, isNegated && it != "near")) }
    }

    private fun isFilters(last: Last, base: List<SearchTerm>): List<Addition> {
        val kinds = listOf(
            IsKind.DM,
            IsKind.STARRED,
            IsKind.MENTIONED,
            IsKind.FOLLOWED,
            IsKind.ALERTED,
            IsKind.UNREAD,
            IsKind.MUTED,
            IsKind.RESOLVED,
        )
        val all =
            kinds.map { SearchTerm.Is(it) to it.description } + (SearchTerm.Is(IsKind.RESOLVED, isNegated = true) to "unresolved topics")
        val isOldName = last.operator == "is" && "private".startsWith(last.operand.lowercase()) && base.allow("is-dm")
        return filters(last, base, all) +
            listOfNotNull(Addition(listOf(SearchTerm.Is(IsKind.DM, last.isNegated))).takeIf { isOldName })
    }

    private fun hasFilters(last: Last, base: List<SearchTerm>): List<Addition> = filters(
        last,
        base,
        listOf(
            SearchTerm.Has(HasKind.LINK) to "messages with links",
            SearchTerm.Has(HasKind.IMAGE) to "messages with images",
            SearchTerm.Has(HasKind.ATTACHMENT) to "messages with attachments",
            SearchTerm.Has(HasKind.REACTION) to "messages with reactions",
        ),
    )

    /**
     * Those of [all] that start as typed: the whole of it, only the operand, or the description
     * (get_special_filter_suggestions).
     */
    private fun filters(last: Last, base: List<SearchTerm>, all: List<Pair<SearchTerm, String?>>): List<Addition> =
        all.filter { (term, _) -> base.allow(term.type.removePrefix("not-")) && !(last.isNegating && term.isNegated) }
            .map { (term, description) -> (if (last.isNegating) term.negated() else term) to description }
            .filter { (term, description) ->
                val text = term.toText(realm)
                last.text.isEmpty() || text.startsWith(last.text) ||
                    (last.isWords && text.substringAfter(':').startsWith(last.text)) || description?.startsWith(last.text) == true
            }
            .map { (term, _) -> Addition(listOf(term)) }

    private fun SearchTerm.negated(): SearchTerm = when (this) {
        is SearchTerm.Is -> copy(isNegated = true)
        is SearchTerm.Has -> copy(isNegated = true)
        is SearchTerm.Channels -> copy(isNegated = true)
        else -> this
    }

    private fun dates(last: Last, base: List<SearchTerm>): List<Addition> {
        if ((!last.isWords && last.operator != "date") || last.isNegated || !base.allow("date")) return emptyList()
        return suggestedDates(last.operand, LocalDate.now()).map { Addition(listOf(SearchTerm.Date(it))) }
    }

    // endregion

    private companion object {
        val PEOPLE = setOf("dm", "dm-including", "sender", "mentions")

        /** How many longer names come before the short one followed by words. */
        const val STRONG_ABOVE = 2
        const val LARGER_GROUPS = 15
        const val ENOUGH_WRITERS = 5
        const val MOST_TOPICS = 10
    }
}

private fun List<SearchTerm>.channelId(): Int? =
    firstNotNullOfOrNull { term -> (term as? SearchTerm.InChannel)?.takeIf { !it.isNegated }?.channelId }

private fun String.withoutCheck() = removePrefix(RESOLVED_TOPIC_PREFIX)

private val ACCENTS = Regex("\\p{Mn}+")

private fun String.folded() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** "tes" fits "test" and "stream test" but not "hostess" (common.ts phrase_match). */
private fun startsWord(query: String, phrase: String) = " ${query.folded()}" in " ${phrase.folded()}"

/** The same name first, then those that start with [query], then the rest, each in the order they were (typeahead.ts triage). */
private fun <T> List<T>.bestFirst(query: String, name: (T) -> String): List<T> = sortedBy {
    val text = name(it)
    when {
        text.equals(query, ignoreCase = true) -> 0
        text.startsWith(query) -> 1
        text.startsWith(query, ignoreCase = true) -> 2
        text.folded().startsWith(query.folded()) -> 3
        else -> 4
    }
}

/**
 * Today, yesterday, the day before, a week and a month ago, or with something typed, the days it
 * may become or that are called that (date_util.ts get_matching_default_date_suggestions).
 */
internal fun suggestedDates(typed: String, today: LocalDate): List<LocalDate> {
    val names = listOf(
        today to "today",
        today.minusDays(1) to "yesterday",
        today.minusDays(2) to "${today.minusDays(2)}",
        today.minusWeeks(1) to "a week ago",
        today.minusMonths(1) to "a month ago",
    )
    if (typed.isEmpty()) return names.map { it.first }
    val completed = names.mapNotNull { (day, _) -> completeDate(typed, day) }
    return (completed + if (completed.size == names.size) emptyList() else names.filter { startsWord(typed, it.second) }.map { it.first })
        .distinct()
}

/** [typed] followed by the rest of [target] as long as it's the same, and by the first of what's left after that. */
private fun completeDate(typed: String, target: LocalDate): LocalDate? {
    val parts = typed.trimEnd('-').ifEmpty { return null }.split('-')
    if (parts.size > 3 || parts.any { part -> part.any { it !in '0'..'9' } }) return null
    var isSame = true
    val whole = "$target".split('-').mapIndexed { index, wanted ->
        val part = parts.getOrElse(index) { "" }
        when {
            part.isEmpty() -> if (index == 0 || isSame) wanted else "01"

            isSame && wanted.startsWith(part) -> wanted

            else -> {
                isSame = false
                if (index > 0 && part == "0") "01" else part.padEnd(if (index == 0) 4 else 2, '0')
            }
        }
    }
    return parseDay(whole.joinToString("-"))
}
