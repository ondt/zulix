package dev.ondt.zulix.core.content

import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/** A link in a topic's name: the characters [start] to [end], which go to [url]. */
data class TopicLink(val start: Int, val end: Int, val url: String)

/** One of a message's topic_links: a [text] in the topic's name and where it leads. */
@Serializable
data class LinkedText(val text: String, val url: String)

/**
 * Where in the name of a [topic] these are, which the server doesn't say. They're nearly always in the name's order. One where the
 * server wouldn't start a link, as in the middle of a word, is only taken if there's no other. What isn't found, or only inside of
 * another link, is left out.
 */
fun List<LinkedText>.placedIn(topic: String): List<TopicLink> {
    val placed = ArrayList<TopicLink>()
    for ((text, url) in this) {
        if (text.isEmpty()) continue
        val places = topic.freePlacesOf(text, placed, ignoreCase = false).ifEmpty { topic.freePlacesOf(text, placed, ignoreCase = true) }
        val likely = places.filter { topic.canStartLink(it) && topic.getOrNull(it + text.length)?.isLetterOrDigit() != true }
        val last = placed.lastOrNull()?.end ?: 0
        val start = likely.firstOrNull { it >= last } ?: likely.firstOrNull() ?: places.firstOrNull() ?: continue
        placed += TopicLink(start, start + text.length, url)
    }
    return placed.sortedBy { it.start }
}

private fun String.freePlacesOf(text: String, placed: List<TopicLink>, ignoreCase: Boolean): List<Int> =
    generateSequence(indexOf(text, ignoreCase = ignoreCase)) { indexOf(text, it + 1, ignoreCase) }
        .takeWhile { it >= 0 }
        .filter { start -> placed.none { start < it.end && it.start < start + text.length } }
        .toList()

private fun String.canStartLink(index: Int): Boolean {
    val before = getOrNull(index - 1) ?: return true
    return before.isWhitespace() || before in "'\"(,:<" || (before.code >= 0x80 && !before.isLetterOrDigit())
}

/**
 * The links in the name of a [topic] without a saved message, in its order: exactly what the server's topic_links
 * (markdown/__init__.py) would say of a message there.
 */
fun List<Linkifier>.linksIn(topic: String): List<LinkedText> {
    if (isEmpty() && '.' !in topic && ':' !in topic) return emptyList()
    val cache = found.takeIf { it.linkifiers === this } ?: Found(this).also { found = it }
    if (cache.links.size > MAX_KEPT) cache.links.clear()
    return cache.links.getOrPut(topic) { findLinks(topic) }
}

/** Lists of topics and feeds ask for the same ones again and again. */
private class Found(val linkifiers: List<Linkifier>) {
    val links = ConcurrentHashMap<String, List<LinkedText>>()
}

@Volatile private var found = Found(emptyList())

private const val MAX_KEPT = 500

/**
 * A [link] and the [index] by which the server orders and compares them, in code points. That isn't always where the text is: a
 * linkifier's includes the character in front, and an address has the start of its part of the name.
 */
internal class TopicLinkMatch(val link: LinkedText, val index: Int) {
    private val end = index + link.text.codePointCount(0, link.text.length)

    fun overlaps(other: TopicLinkMatch) = index in other.index..<other.end || other.index in index..<end
}

private fun List<Linkifier>.findLinks(topic: String): List<LinkedText> {
    // The first linkifiers win over later ones, and all of them over addresses.
    val matches = ArrayList<TopicLinkMatch>()
    for (match in flatMap { it.matchesIn(topic) } + addressesIn(topic)) if (matches.none(match::overlaps)) matches += match
    return matches.sortedBy { it.index }.map { it.link }
}

/** At most one in each part of the name, as on the server (basic_link_splitter). */
private fun addressesIn(topic: String): List<TopicLinkMatch> = buildList {
    var start = 0
    while (start < topic.length) {
        val end = topic.indexOfAny(SEPARATORS, start).let { if (it < 0) topic.length else it }
        firstAddress(topic.substring(start, end))?.let { add(TopicLinkMatch(it, topic.codePointCount(0, start))) }
        start = end + 1
    }
}

private val SEPARATORS = charArrayOf(' ', '!', ';', ')', ',', '\'', '"')
