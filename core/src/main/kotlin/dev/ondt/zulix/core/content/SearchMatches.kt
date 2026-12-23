package dev.ondt.zulix.core.content

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** Around each word that a search found, in what the server sends as match_content and match_subject. */
internal const val MATCHED = "highlight"

/** An attribute of a document with those, so that parsing any other message needn't look for them. */
private const val HAS_MATCHES = "data-has-matches"

/** What the server draws or writes as one thing, which the words found in it stay a part of. */
private const val WHOLE = ".katex, .user-mention, .user-group-mention, .topic-mention, .emoji, time"

/** Whether this is or holds a word that a search found. */
internal fun Element.hasMatches(): Boolean =
    ownerDocument()?.hasAttr(HAS_MATCHES) == true && (hasClass(MATCHED) || getElementsByClass(MATCHED).isNotEmpty())

/** A message as a search found it, with the words marked as [Inline.Style.MATCHED]. */
fun parseMatchedContent(html: String): MessageContent {
    val document = Jsoup.parseBodyFragment(html)
    document.select(WHOLE).forEach { whole -> whole.getElementsByClass(MATCHED).toList().filter { it !== whole }.forEach { it.unwrap() } }
    document.attr(HAS_MATCHES, true)
    return parseMessageContent(html, document)
}

/** Where the words that a search found are in a topic's name, by the server's HTML for it. */
fun parseMatchedTopic(html: String): List<IntRange> {
    val found = ArrayList<IntRange>()
    var length = 0
    val document = Jsoup.parseBodyFragment(html)
    for (node in document.body().childNodes()) {
        val text = if (node is Element) node.wholeText() else (node as? TextNode)?.wholeText.orEmpty()
        if (node is Element && node.hasClass(MATCHED) && text.isNotEmpty()) found += length until length + text.length
        length += text.length
    }
    return found
}
