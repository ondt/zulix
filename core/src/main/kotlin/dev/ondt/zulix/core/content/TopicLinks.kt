package dev.ondt.zulix.core.content

import java.util.concurrent.ConcurrentHashMap

/** What the organization's linkifiers, or an address, make a link of in a topic's name: the characters [start] to [end], which go to [url]. */
data class TopicLink(val start: Int, val end: Int, val url: String)

/**
 * The links in the name of a [topic], in its order. They're worked out as the server does for a message's topic_links
 * (markdown/__init__.py topic_links) and the web app for messages it's still sending (markdown.ts get_topic_links), so they're
 * there for every topic at once, with or without a message of it, and change with its name and with the linkifiers.
 *
 * Only addresses without "https://", such as "example.com", stay text: the server knows them by a list of all top-level domains.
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

/** The server's get_web_link_regex for what has a scheme. No parenthesis can be closed here, as the name is split at those. */
private val ADDRESS =
    Regex("""(https?://[\p{L}\p{N}_.:@-]+?(?:/[^\s()"]*?|\?(?![)"\s]|$)[^\s()"]*?)?)[!:;?),.'">]*(?:$|\s.*)""", RegexOption.DOT_MATCHES_ALL)

private fun addressesIn(topic: String): List<TopicLink> = buildList {
    if ("://" !in topic) return@buildList
    var start = 0
    while (start < topic.length) {
        val end = topic.indexOfAny(SEPARATORS, start).let { if (it < 0) topic.length else it }
        ADDRESS.matchEntire(topic.substring(start, end))?.let { match ->
            val url = match.groupValues[1]
            add(TopicLink(start, start + url.length, url))
        }
        start = end + 1
    }
}
