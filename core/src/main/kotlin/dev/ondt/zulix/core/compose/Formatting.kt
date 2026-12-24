package dev.ondt.zulix.core.compose

/** What a formatting button does. Links are in [Writing.link], as they take an address. */
enum class Format { BOLD, ITALIC, STRIKE, CODE, BULLETS, NUMBERS, QUOTE, SPOILER, MATH }

/**
 * What a formatting button makes of what's selected: it adds the Markdown around it, or takes it away
 * where it already is, as the web app's compose_ui.ts format_text.
 */
fun Writing.format(format: Format): Writing = when (format) {
    Format.BOLD -> trimmed().toggle("**")
    Format.ITALIC -> trimmed().italic()
    Format.STRIKE -> trimmed().toggle("~~")
    Format.CODE -> trimmed().code()
    Format.BULLETS -> trimmed(start = false).list(isNumbered = false)
    Format.NUMBERS -> trimmed(start = false).list(isNumbered = true)
    Format.QUOTE -> trimmed().run { toggle(ownLineBefore("$FENCE$QUOTE\n"), ownLineAfter("\n$FENCE")) }
    Format.SPOILER -> trimmed().spoiler()
    Format.MATH -> trimmed().math()
}

/** Without the spaces and new lines at the ends of what's selected. */
private fun Writing.trimmed(start: Boolean = true): Writing {
    if (this.start == end) return this
    val from = if (start) this.start + selected.length - selected.trimStart().length else this.start
    val until = end - (selected.length - selected.trimEnd().length)
    // Nothing but spaces were selected.
    return copy(start = minOf(from, until.coerceAtLeast(this.start)), end = until.coerceAtLeast(this.start))
}

private fun Writing.ownLineBefore(fence: String) = if (hasLineBefore) "\n$fence" else fence
private fun Writing.ownLineAfter(fence: String) = if (hasLineAfter) "$fence\n" else fence

private fun Writing.toggle(before: String, after: String = before): Writing = when {
    isAround(before, after) -> Writing(
        text.substring(0, start - before.length) + selected + text.substring(end + after.length),
        start - before.length,
        end - before.length,
    )

    isInside(before, after) -> {
        val inner = selected.substring(before.length, selected.length - after.length)
        Writing(text.substring(0, start) + inner + text.substring(end), start, start + inner.length)
    }

    else -> wrap(before, after)
}

/** Bold text has stars around it too, and doesn't count as italic for that. */
private fun Writing.italic(): Writing {
    val isAroundItalic = if (isAround("**")) isAround("***") else isAround("*")
    val isInsideItalic = selected.length > 2 && if (isInside("**")) selected.length > 6 && isInside("***") else isInside("*")
    return if (isAroundItalic || isInsideItalic) toggle("*") else wrap("*")
}

/** Whether [Format.CODE] is about code within a line now, not a block of it. */
val Writing.isCodeInline: Boolean get() = trimmed().hasInlineCode

private val Writing.hasInlineCode get() = selected.isNotEmpty() && '\n' !in selected && !isAround("$FENCE\n", "\n$FENCE")

private fun Writing.code(): Writing {
    if (hasInlineCode) return toggle("`")
    val before = ownLineBefore("$FENCE\n")
    val formatted = toggle(before, ownLineAfter("\n$FENCE"))
    if (formatted.text.length < text.length) return formatted
    // For the language to be typed.
    val afterFence = start + before.length - 1
    return formatted.copy(start = afterFence, end = afterFence)
}

private fun Writing.math(): Writing {
    if (selected.isNotEmpty() && '\n' !in selected && !isAround("$FENCE$MATH\n", "\n$FENCE")) return toggle("$$")
    return toggle(ownLineBefore("$FENCE$MATH\n"), ownLineAfter("\n$FENCE"))
}

/** A spoiler has a header after its fence, which stays as a line of text when the spoiler goes. */
private fun Writing.spoiler(): Writing {
    val fence = "$FENCE$SPOILER "
    val close = "\n$FENCE"
    val noHeader = "$fence\n"
    fun without(open: String): Writing {
        val inner = selected.substring(open.length, selected.length - close.length)
        return Writing(text.substring(0, start) + inner + text.substring(end), start, start + inner.length)
    }

    fun within(open: String) = Writing(
        text.substring(0, start - open.length) + selected + text.substring(end + close.length),
        start - open.length,
        end - open.length,
    )
    // The line of the fence right above what's selected, if that's a spoiler's.
    val above = if (start > 0 && text[start - 1] == '\n') text.lastIndexOf('\n', start - 2) + 1 else -1
    return when {
        isInside(noHeader, close) -> without(noHeader)

        isInside(fence, close) -> without(fence)

        isAround(fence, close) -> within(fence)

        isAround(noHeader, close) -> within(noHeader)

        // Only the text below the header.
        above >= 0 && text.startsWith(fence, above) && text.startsWith(close, end) -> Writing(
            text.substring(0, above) + text.substring(above + fence.length, end) + text.substring(end + close.length),
            above,
            end - fence.length,
        )

        // Only the header.
        isAround(fence, "\n") && text.indexOf(close, end) >= 0 -> {
            val from = if (selected.isEmpty()) start + 1 else start
            val until = text.indexOf(close, start).coerceAtLeast(from)
            val opened = start - fence.length
            Writing(
                text.substring(0, opened) + text.substring(from, until) + text.substring((until + close.length).coerceAtMost(text.length)),
                opened,
                opened + until - from,
            )
        }

        else -> {
            val open = ownLineBefore(fence)
            wrap("$open$SPOILER_HEADER\n", ownLineAfter(close))
                .copy(start = start + open.length, end = start + open.length + SPOILER_HEADER.length)
        }
    }
}

/** What the server shows for a spoiler without a header, in English like the other words of the syntax. */
const val SPOILER_HEADER = "Header"
const val SPOILER = "spoiler"
internal const val QUOTE = "quote"
internal const val MATH = "math"
internal const val FENCE = "```"

/** A link in the text, for a form to change: the [description] shown and the address, from [start] to [end]. */
data class WrittenLink(val description: String, val url: String, val start: Int, val end: Int)

private val LINK = Regex("""\[([^\[\]\n]*)]\(([^()\s]*)\)""")

/** The link that what's selected is in, or null. */
fun Writing.linkHere(): WrittenLink? = LINK.findAll(text).firstOrNull { it.range.first <= start && end <= it.range.last + 1 }
    // Right beside a link is not in it.
    ?.takeIf { start != end || (start > it.range.first && end <= it.range.last) }
    ?.let { WrittenLink(it.groupValues[1], it.groupValues[2], it.range.first, it.range.last + 1) }

/** Writes a link in place of [replaced], or of what's selected, with the cursor after it. */
fun Writing.link(description: String, url: String, replaced: WrittenLink? = null): Writing {
    val from = replaced?.start ?: start
    val label = description.trim().ifEmpty { url }
    val link = "[$label]($url)"
    return Writing(text.substring(0, from) + link + text.substring(replaced?.end ?: end), from + link.length)
}

/** Leaves of [link] its description and its address, as the web app's link button does the second time. */
fun Writing.unlink(link: WrittenLink): Writing {
    val words = listOf(link.description, link.url).filter { it.isNotEmpty() }.distinct().joinToString(" ")
    return Writing(text.substring(0, link.start) + words + text.substring(link.end), link.start, link.start + words.length)
}
