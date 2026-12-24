package dev.ondt.zulix.core.compose

/** As the server reads a name (markdown/__init__.py EMOJI_REGEX), or before it something that it reads first and whose names stay text. */
private val NAMES = Regex(
    """@_?\*\*[^*\n]+\*\*|@_?\*[^*\n]+\*|#\*\*[^*\n]+\*\*|<time:[^>\n]*>|\$\$[^\n$]+\$\$|]\([^()\s]+\)|https?://\S+|:([\p{L}\p{N}_+-]+):""",
)

/** Every `:name:` in [text] that can be an emoji, and where it is. Not those in code, addresses and mentions. */
fun findEmojiNames(text: String): List<Pair<IntRange, String>> {
    if (':' !in text) return emptyList()
    return NAMES.findAll(text).mapNotNull { match ->
        val name = match.groups[1]?.value ?: return@mapNotNull null
        if (isCodeAt(text, match.range.first)) null else match.range to name
    }.toList()
}

/** Whether what's at [position] is code, in a line or in a block. */
fun isCodeAt(text: String, position: Int): Boolean = isInCode(text, position) || isInCodeSpan(text, position)
