package dev.ondt.zulix.core.search

import dev.ondt.zulix.core.content.channelOperand
import dev.ondt.zulix.core.content.decodeOperand
import dev.ondt.zulix.core.content.encodeHashComponent
import dev.ondt.zulix.core.content.narrowParts
import dev.ondt.zulix.core.model.ChannelsKind
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Search
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.toSearch
import dev.ondt.zulix.core.session.RealmState

/**
 * Reads the web app's link to any view of messages, such as `/#narrow/channel/7-design/search/lunch`
 * (hash_util.ts parse_narrow). Null for other links and for one that makes no sense.
 */
fun parseSearchLink(url: String, realmUrl: String, realm: RealmState): Search? {
    val parts = narrowParts(url, realmUrl) ?: return null
    val terms = ArrayList<SearchTerm>()
    for (pair in parts.chunked(2)) {
        val name = decodeOperand(pair[0]) ?: return null
        if (name.isEmpty()) break
        val raw = pair.getOrNull(1) ?: return null
        val operator = currentOperator(name.removePrefix("-"))
        if (raw.isEmpty() && operator != "topic") return null
        terms += realm.linkedTerm(operator, raw, isNegated = name.startsWith("-")) ?: return null
    }
    return if (terms.isEmpty()) null else Search.of(terms)
}

private fun RealmState.linkedTerm(operator: String, raw: String, isNegated: Boolean): SearchTerm? {
    fun people(): List<Int>? = if (raw == "me") listOf(selfUserId) else peopleOf(raw)
    return when (operator) {
        "channel" -> channelOf(raw)?.let { SearchTerm.InChannel(it, isNegated) }
        "channels" -> decodeOperand(raw)?.let(ChannelsKind::of)?.let { SearchTerm.Channels(it, isNegated) }
        "topic" -> decodeOperand(raw)?.let { SearchTerm.Topic(it, isNegated) }
        "dm" -> people()?.let { SearchTerm.Dm(it, isNegated) }
        "dm-including" -> people()?.let { SearchTerm.DmIncluding(it, isNegated) }
        "sender" -> people()?.singleOrNull()?.let { SearchTerm.Sender(it, isNegated) }
        "mentions" -> people()?.singleOrNull()?.let { mentions(it, isNegated) }
        TypedTerm.WORDS -> decodeOperand(raw)?.let { SearchTerm.Words(it, isNegated) }
        else -> decodeOperand(raw)?.let { plainTerm(operator, it, isNegated) }
    }
}

/** The ID in front of the name, or in links from long ago only the name. */
private fun RealmState.channelOf(raw: String): Int? {
    val slug = decodeOperand(raw) ?: return null
    val id = slug.substringBefore('-').toIntOrNull()
    if (id != null) return id
    return (channels.values + otherChannels.values).find { it.name == slug || it.name.replace(' ', '-') == slug }?.id
}

/** What follows the IDs is only a hint, as in `15-King-Hamlet` or `7,8-group`. */
private fun peopleOf(raw: String): List<Int>? = raw.substringBefore('-').split(',').map { it.toIntOrNull() ?: return null }.sorted()

/** The web app's link to the search (hash_util.ts search_terms_to_hash). */
fun Search.toLink(realmUrl: String, realm: RealmState): String = "${realmUrl.trimEnd('/')}/#narrow/" + terms.joinToString("/") { term ->
    "${if (term.isNegated) "-" else ""}${term.operator}/${term.linkOperand(realm)}"
}

/** The web app's link to the view. */
fun Narrow.toLink(realmUrl: String, realm: RealmState): String = toSearch(realm.selfUserId).toLink(realmUrl, realm)

private fun SearchTerm.linkOperand(realm: RealmState): String = when (this) {
    is SearchTerm.InChannel -> channelOperand(channelId, realm.channel(channelId)?.name)
    is SearchTerm.Dm -> realm.slug(userIds)
    is SearchTerm.DmIncluding -> realm.slug(userIds)
    is SearchTerm.Sender -> realm.slug(listOf(userId))
    is SearchTerm.Mentions -> realm.slug(listOf(userId))
    is SearchTerm.Words -> encodeHashComponent(text)
    is SearchTerm.Topic -> encodeHashComponent(topic)
    is SearchTerm.Channels -> kind.operand
    is SearchTerm.Has -> kind.operand
    is SearchTerm.Is -> kind.operand
    is SearchTerm.In -> kind.operand
    is SearchTerm.Id -> "$messageId"
    is SearchTerm.Near -> "$messageId"
    is SearchTerm.With -> "$messageId"
    is SearchTerm.Date -> "$day"
}

/** people.ts user_ids_to_slug. */
private fun RealmState.slug(ids: List<Int>): String {
    if (ids.size > 1) return ids.joinToString(",") + "-group"
    val name = users[ids.single()]?.name ?: return "${ids.single()}"
    return "${ids.single()}-" + name.replace(NOT_IN_SLUGS, "-")
}

private val NOT_IN_SLUGS = Regex("[ \"%/<>`\\p{C}]+")
