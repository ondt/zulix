package dev.ondt.zulix.core.content

import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/** What the organization's linkifiers, or an address, make a link of in a topic's name: the characters [start] to [end], which go to [url]. */
data class TopicLink(val start: Int, val end: Int, val url: String)

/** One of a message's topic_links: a [text] in the topic's name and where it leads. */
@Serializable
data class LinkedText(val text: String, val url: String)

/**
 * Where in the name of a [topic] these are, which the server doesn't say. They're in the name's order. One in the middle of a word
 * is only taken if there's no other, and one that isn't found is left out.
 */
fun List<LinkedText>.placedIn(topic: String): List<TopicLink> {
    var from = 0
    return mapNotNull { link ->
        if (link.text.isEmpty()) return@mapNotNull null
        val places = generateSequence(topic.indexOf(link.text, from, ignoreCase = true)) {
            topic.indexOf(link.text, it + 1, ignoreCase = true)
        }.takeWhile { it >= 0 }
        val start = places.firstOrNull {
            topic.getOrNull(it - 1)?.isLetterOrDigit() != true && topic.getOrNull(it + link.text.length)?.isLetterOrDigit() != true
        } ?: places.firstOrNull() ?: return@mapNotNull null
        from = start + link.text.length
        TopicLink(start, from, link.url)
    }
}

/**
 * The links in the name of a [topic] without a saved message, in its order. They're worked out as the server does for a message's
 * topic_links (markdown/__init__.py topic_links) and the web app for messages it's still sending (markdown.ts get_topic_links).
 *
 * Only addresses without a scheme, such as "example.com" and "me@example.com", stay text, as they do in the web app's: the
 * server knows them by a list of all top-level domains.
 */
fun List<Linkifier>.linksIn(topic: String): List<TopicLink> {
    if (isEmpty() && "://" !in topic) return emptyList()
    val cache = found.takeIf { it.linkifiers === this } ?: Found(this).also { found = it }
    if (cache.links.size > MAX_KEPT) cache.links.clear()
    return cache.links.getOrPut(topic) { findLinks(topic) }
}

/** Lists of topics and feeds ask for the same ones again and again. */
private class Found(val linkifiers: List<Linkifier>) {
    val links = ConcurrentHashMap<String, List<TopicLink>>()
}

@Volatile private var found = Found(emptyList())

private const val MAX_KEPT = 500

private fun List<Linkifier>.findLinks(topic: String): List<TopicLink> {
    // The first linkifiers win over later ones, and all of them over addresses.
    val all = flatMap { it.linksIn(topic) } + addressesIn(topic)
    val links = ArrayList<TopicLink>()
    for (link in all) if (links.none { link.start < it.end && it.start < link.end }) links += link
    return links.sortedBy { it.start }
}

private val SEPARATORS = charArrayOf(' ', '!', ';', ')', ',', '\'', '"')

/**
 * The server's get_web_link_regex for what has a scheme. It may start behind some signs and any character that isn't ASCII, and
 * ends before a space. No parenthesis can be closed here, as the name is split at those.
 */
private val ADDRESS = Regex(
    """(?<![\x00-\x7F&&[^\s'"(,:<]])((?:https?|hansoft|obsidian|zotero|asanadesktop)://[\p{L}\p{N}_.:@-]+?""" +
        """(?:/[^\s()"]*?|\?(?![)"\s]|$)[^\s()"]*?)?)(?=[!:;?),.'">]*(?:$|\s))""",
)

private fun addressesIn(topic: String): List<TopicLink> = buildList {
    if ("://" !in topic) return@buildList
    var start = 0
    while (start < topic.length) {
        val end = topic.indexOfAny(SEPARATORS, start).let { if (it < 0) topic.length else it }
        // One in each part, as the server has it.
        ADDRESS.find(topic.substring(start, end))?.let { add(TopicLink(start + it.range.first, start + it.range.last + 1, it.value)) }
        start = end + 1
    }
}
