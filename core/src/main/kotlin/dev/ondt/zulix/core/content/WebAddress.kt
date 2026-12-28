package dev.ondt.zulix.core.content

/**
 * The first address in a [part] of a topic's name, by the rules of the server's get_web_link_regex (markdown/__init__.py): one
 * with a scheme, one that ends with a known top-level domain, an e-mail address or a Bitcoin address.
 *
 * The part has none of the characters that topic_links splits names at, so no parenthesis is ever closed in it. That leaves nothing
 * of the server's nested groups for them. Its alternation of all domains is a search in a list here.
 */
internal fun firstAddress(part: String): LinkedText? {
    if ('.' !in part && ':' !in part) return null
    for (start in part.indices) {
        if (!part.canStartAddress(start)) continue
        SCHEME.matchAt(part, start)?.let { return LinkedText(it.value, it.value) }
        endOfDomainAddress(part, start)?.let { end ->
            val text = part.substring(start, end)
            return LinkedText(text, withScheme(text))
        }
        if ('@' in part) EMAIL.matchAt(part, start)?.let { return LinkedText(it.value, "https://${it.value}") }
        BITCOIN.matchAt(part, start)?.let { return LinkedText(it.value, it.value) }
    }
    return null
}

/** Behind whitespace, some signs and whatever isn't ASCII, but never inside of a character. */
private fun String.canStartAddress(index: Int): Boolean {
    if (this[index].isLowSurrogate()) return false
    val before = getOrNull(index - 1) ?: return true
    return before.code >= 0x80 || before in "'\"(,:<" || before in '\t'..'\r' || before in '\u001C'..' '
}

/** Where an address without a scheme that starts at [start] ends, or null if there's none. The longest domain wins. */
private fun endOfDomainAddress(part: String, start: Int): Int? {
    val names = NAMES.matchAt(part, start) ?: return null
    for (dot in names.range.reversed()) {
        if (part[dot] != '.') continue
        val domain = NAME.matchAt(part, dot + 1) ?: continue
        if (!TopLevelDomains.has(domain.value)) continue
        REST.matchAt(part, domain.range.last + 1)?.let { return it.range.last + 1 }
    }
    return null
}

/** Python's urlsplit and geturl, which leave out a "?" or "#" with nothing behind it. */
private fun withScheme(address: String): String {
    val beforeFragment = address.substringBefore('#')
    val fragment = address.substringAfter('#', "")
    val query = beforeFragment.substringAfter('?', "")
    return buildString {
        append("https://").append(beforeFragment.substringBefore('?'))
        if (query.isNotEmpty()) append('?').append(query)
        if (fragment.isNotEmpty()) append('#').append(fragment)
    }
}

// Python's \w and \s, written out, as Android's regular expressions have others.
private const val W = """\p{L}\p{N}_"""
private const val S = """\x09-\x0D\x1C-\x20\x85\xA0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000"""

private const val END = """(?=[?.:>]*(?:\z|[$S]))"""
private const val PATH_OR_QUERY = """(?:/[^$S(]*?|\?(?![$S]|\z)[^$S(]*?)?$END"""

private val SCHEME = Regex("""(?:https?|hansoft|obsidian|zotero|asanadesktop)://[$W.:@-]+?$PATH_OR_QUERY""")
private val NAMES = Regex("""(?:[$W-]+\.)+""")
private val NAME = Regex("""[$W-]+""")
private val REST = Regex(PATH_OR_QUERY)
private val EMAIL = Regex("""[$W.-]+@[$W.-]+\.[$W]+$END""")
private val BITCOIN = Regex("""bitcoin:[13][a-km-zA-HJ-NP-Z1-9]{25,34}$END""")

/**
 * Where an address in a message that starts at [start] ends, by the same rules of the server, or null if none does. Unlike in a
 * topic's name, parentheses count, and more punctuation may follow.
 */
internal fun messageAddressEnd(text: String, start: Int): Int? {
    val first = text[start]
    if (!first.isLetterOrDigit() && first !in "_-.") return null
    if (!text.canStartAddress(start)) return null
    var wordEnd = start
    while (wordEnd < text.length && !text[wordEnd].isWhitespace()) wordEnd++
    val word = text.substring(start, wordEnd)
    if ('.' !in word && ':' !in word) return null
    // The shortest that has only punctuation behind it.
    val shortest = word.trimEnd { it in "!:;?),.'\">" }.length
    return (maxOf(shortest, 1)..word.length).firstOrNull { isMessageAddress(word.substring(0, it)) }?.let { start + it }
}

private fun isMessageAddress(address: String): Boolean {
    if (MESSAGE_EMAIL.matches(address)) return true
    val site = MESSAGE_SITE.matchAt(address, 0)?.value
        ?: MESSAGE_DOMAIN.matchAt(address, 0)?.value?.takeIf { TopLevelDomains.has(it.substringAfterLast('.')) }
        ?: return false
    val rest = address.substring(site.length)
    if (rest.isEmpty()) return true
    if ((rest[0] != '/' && (rest[0] != '?' || rest.length == 1)) || '"' in rest) return false
    var depth = 0
    for (c in rest) {
        if (c == '(') depth++
        if (c == ')' && --depth < 0) return false
    }
    return depth == 0
}

/** [address] as the server puts it into a link (sanitize_url), or null if it doesn't take its scheme. */
internal fun safeAddress(address: String): String? {
    val url = address.replace(" ", "%20")
    if (url.startsWith("/")) return url.takeIf { !it.startsWith("//") && !it.startsWith("/\\") }
    if (url.startsWith("#")) return url
    val scheme = URL_SCHEME.matchAt(url, 0)?.groupValues?.get(1)?.lowercase()
    return when {
        scheme != null -> url.takeIf { scheme in ALLOWED_SCHEMES }
        '@' in url.substringBefore('?').substringBefore('#') -> "mailto:$url"
        else -> "http://$url"
    }
}

private val MESSAGE_SITE = Regex("""(?:https?|hansoft|obsidian|zotero|asanadesktop)://[$W.:@-]+""")
private val MESSAGE_DOMAIN = Regex("""(?:[$W-]+\.)+[$W-]+""")
private val MESSAGE_EMAIL = Regex("""[$W.-]+@[$W.-]+\.[$W]+""")
private val URL_SCHEME = Regex("([a-zA-Z][a-zA-Z0-9+.-]*):")
private val ALLOWED_SCHEMES = (
    "http https ftp mid bitcoin geo im irc ircs magnet mailto matrix mms news nntp openpgp4fpr sip sms smsto ssh tel urn webcal " +
        "wtai xmpp hansoft obsidian zotero asanadesktop"
    ).split(' ').toSet()
