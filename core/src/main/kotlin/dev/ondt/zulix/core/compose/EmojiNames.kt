package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.model.isTextByDefault

/** What the server reads before it looks for emoji, whose colons and emoji stay text: mentions, times, math, links and addresses. */
private const val OTHERS =
    """@_?\*\*[^*\n]+\*\*|@_?\*[^*\n]+\*|#\*\*[^*\n]+\*\*|<time:[^>\n]*>|\$\$[^\n$]+\$\$|\[[^]\n]*]\([^()\s]+\)|https?://\S+"""

/** As the server reads a name (markdown/__init__.py EMOJI_REGEX). */
private val NAMES = Regex("""$OTHERS|:([\p{L}\p{N}_+-]+):""")

private val OTHERS_OR_CODE = Regex("""(?<![`\\])(`+)(?!`)[^\n]+?(?<!`)\1(?!`)|$OTHERS""")

/** Every `:name:` in [text] that can be an emoji, and where it is. Not those in code, links and mentions. */
fun findEmojiNames(text: String): List<Pair<IntRange, String>> {
    if (':' !in text) return emptyList()
    return NAMES.findAll(text).mapNotNull { match ->
        val name = match.groups[1]?.value ?: return@mapNotNull null
        if (isCodeAt(text, match.range.first)) null else match.range to name
    }.toList()
}

/** Whether what's at [position] is code, in a line or in a block. */
fun isCodeAt(text: String, position: Int): Boolean = isInCode(text, position) || isInCodeSpan(text, position)

/**
 * Every emoji among the characters of [text] that the server turns into one (markdown/__init__.py UnicodeEmoji), and its
 * code, if that's [known]. It leaves out those with a skin tone, which no code has, and symbols that are text unless a
 * variation selector follows.
 */
fun findEmojiCharacters(text: String, known: Set<String>): List<Pair<IntRange, String>> {
    if (text.none { it >= FIRST || it == KEYCAP }) return emptyList()
    val found = mutableListOf<Pair<IntRange, String>>()
    val blocks = CodeBlocks()
    var start = 0
    for (line in text.lineSequence()) {
        val inLine = if (blocks.isVerbatim) emptyList() else emojiIn(line, known)
        if (inLine.isNotEmpty()) {
            val others = OTHERS_OR_CODE.findAll(line).map { it.range }.toList()
            for ((range, code) in inLine) {
                if (others.none { range.first in it }) found += range.first + start..range.last + start to code
            }
        }
        blocks.add(line)
        start += line.length + 1
    }
    return found
}

private fun emojiIn(line: String, known: Set<String>): List<Pair<IntRange, String>> {
    val found = mutableListOf<Pair<IntRange, String>>()
    var at = 0
    while (at < line.length) {
        val first = line.codePointAt(at)
        val isKey = first < FIRST.code
        if (isKey && line.getOrNull(at + 1) != LOOK) {
            at++
            continue
        }
        val end = emojiEnd(line, at)
        val written = line.substring(at, end)
        val isText = isTextByDefault(first) && written.length == Character.charCount(first)
        val code = if (isText || (isKey && KEYCAP !in written)) null else codeOf(written)
        if (code != null && code in known) {
            found += at until end to code
            at = end
        } else {
            // One that isn't known stays text as a whole. What isn't an emoji is a single letter or sign.
            at = if (Character.getType(first) in SYMBOLS) end else at + Character.charCount(first)
        }
    }
    return found
}

/** Where the emoji that starts at [start] ends (markdown/__init__.py POSSIBLE_EMOJI_RE). */
private fun emojiEnd(line: String, start: Int): Int {
    var at = start
    while (true) {
        val first = line.codePointAt(at)
        at += Character.charCount(first)
        val next = if (at < line.length) line.codePointAt(at) else return at
        when {
            first in LETTERS_OF_FLAGS && next in LETTERS_OF_FLAGS -> at += 2

            next in SKIN_TONES -> at += 2

            next == LOOK.code -> {
                at++
                if (line.getOrNull(at) == KEYCAP) at++
            }

            next in TAGS -> while (at < line.length && line.codePointAt(at) in TAGS) at += 2
        }
        if (at + 1 >= line.length || line[at] != JOINER) return at
        at++
    }
}

private fun codeOf(written: String): String = buildString {
    var at = 0
    while (at < written.length) {
        val point = written.codePointAt(at)
        at += Character.charCount(point)
        if (point == LOOK.code) continue
        if (isNotEmpty()) append('-')
        append(point.toString(16).padStart(4, '0'))
    }
}

/** The first character over ASCII that's an emoji. */
private const val FIRST = '\u00A9'
private const val LOOK = '\uFE0F'
private const val KEYCAP = '\u20E3'
private const val JOINER = '\u200D'
private val LETTERS_OF_FLAGS = 0x1F1E6..0x1F1FF
private val SKIN_TONES = 0x1F3FB..0x1F3FF
private val TAGS = 0xE0020..0xE007F
private val SYMBOLS = setOf(Character.OTHER_SYMBOL.toInt(), Character.MATH_SYMBOL.toInt())
