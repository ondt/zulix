package dev.ondt.zulix.core.content

/**
 * Finds alert words in a message's text the way the web app does (alert_words.ts
 * highlight_alert_words), for a message the server flagged with has_alert_word.
 *
 * The web app runs one regular expression per word, longest word first, over the message's HTML,
 * and wraps each match in a highlight. A word matches regardless of case, only where it starts
 * the text, follows a space, a tag or one of ( " . , ' ; [ and where it ends the text, comes
 * before a space, a tag or one of ) " ? ! : . , ' ; ]. Here each piece of text between two
 * tags is searched on its own, so the start and end of the piece stand for the tags. The search
 * runs on the text as the HTML writes it (with &amp;, &lt; and &gt;), so the characters before and
 * after a word count as they do there: "a&b" has "b" after the ";" of "&amp;".
 */
class AlertWords(words: List<String>) {
    // Longest first, as the web app sorts them (set_words), so a phrase wins over a word in it.
    private val patterns = words.filter { it.isNotEmpty() }.sortedByDescending { it.length }.map(::pattern)

    val isEmpty get() = patterns.isEmpty()

    /** Where alert words are in [text], in order, as ranges of [text]. */
    fun find(text: String): List<IntRange> {
        if (patterns.isEmpty() || text.isEmpty()) return emptyList()
        val (html, rawIndex) = escape(text)
        // Pieces still to search; a highlighted part is cut out, and its edges then act as tags.
        var pieces = listOf(0 until html.length)
        val found = mutableListOf<IntRange>()
        for (pattern in patterns) {
            pieces = pieces.flatMap { piece ->
                val matcher = pattern.matcher(html).region(piece.first, piece.last + 1)
                val rest = mutableListOf<IntRange>()
                var from = piece.first
                while (matcher.find()) {
                    val start = matcher.start(2)
                    val end = matcher.end(2)
                    if (end <= start) continue
                    found += rawIndex[start]..rawIndex[end - 1]
                    if (start > from) rest += from until start
                    from = end
                }
                if (piece.last + 1 > from) rest += from..piece.last
                rest
            }
        }
        return found.sortedBy { it.first }
    }

    private companion object {
        /** JavaScript's \s, which Java's leaves at ASCII. */
        const val SPACE = "[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"
        const val BEFORE = "$SPACE|^|>|[\\(\\\".,';\\[]"
        const val AFTER = "(?=$SPACE)|$|<|[\\)\\\"\\?!:.,';\\]!]"

        val REPLACEMENTS = mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "(?:\"|&quot;)", '\'' to "(?:'|&#39;)")

        fun pattern(word: String): java.util.regex.Pattern {
            val clean = buildString {
                for (char in word) append(REPLACEMENTS[char] ?: java.util.regex.Pattern.quote(char.toString()))
            }
            return java.util.regex.Pattern.compile(
                "($BEFORE)($clean)($AFTER)",
                java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE,
            )
        }

        /** The text as the server's HTML writes it, and for each of its characters the one of [text] it stands for. */
        fun escape(text: String): Pair<String, IntArray> {
            val html = StringBuilder(text.length)
            val index = ArrayList<Int>(text.length)
            for ((i, char) in text.withIndex()) {
                val written = when (char) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    else -> null
                }
                if (written == null) {
                    html.append(char)
                    index += i
                } else {
                    html.append(written)
                    repeat(written.length) { index += i }
                }
            }
            return html.toString() to index.toIntArray()
        }
    }
}
