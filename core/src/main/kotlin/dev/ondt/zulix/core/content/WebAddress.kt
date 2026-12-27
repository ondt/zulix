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
