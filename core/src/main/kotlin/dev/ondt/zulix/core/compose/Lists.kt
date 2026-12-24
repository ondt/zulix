package dev.ondt.zulix.core.compose

private val NUMBER = Regex("""^\d+\. """)

private fun isBullet(line: String) = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")
private fun isNumber(line: String) = NUMBER.containsMatchIn(line)
private fun isItem(line: String) = line.trimStart().let { isBullet(it) || isNumber(it) }

private fun withoutMark(line: String) = when {
    isBullet(line) -> line.drop(2)
    isNumber(line) -> line.substringAfter(' ')
    else -> line
}

/** The whole lines that what's selected is on: from where the first starts until where the last ends. */
private val Writing.lines: IntRange
    get() = lineStart(text, start)..<text.indexOf('\n', end).let { if (it < 0) text.length else it }

private fun lineStart(text: String, position: Int) = text.lastIndexOf('\n', position - 1) + 1

/** Makes the lines a list, or no list if they all are one (compose_ui.ts format_list). */
internal fun Writing.list(isNumbered: Boolean): Writing {
    val before = text.substring(0, lines.first)
    var after = text.substring(lines.last + 1)
    val old = text.substring(lines).split('\n')
    val written = old.filter { it.isNotBlank() }
    val isMarked: (String) -> Boolean = if (isNumbered) ::isNumber else ::isBullet
    val new = if (written.isNotEmpty() && written.all(isMarked)) {
        old.map { if (it.isBlank()) it else withoutMark(it) }
    } else {
        // Markdown needs an empty line after a list.
        if (after.length > 1 && !after.startsWith("\n\n")) after = "\n$after"
        var number = 0
        old.map { line ->
            when {
                // Between items. A single empty line starts a list.
                line.isBlank() && old.size > 1 -> line

                isNumbered -> "${++number}. " + withoutMark(line)

                else -> "- " + withoutMark(line)
            }
        }
    }
    val list = new.joinToString("\n")
    val end = before.length + list.length
    return Writing(before + list + after, if (selected.isEmpty()) end else before.length, end)
}

/**
 * What a new line in a list does (composebox_typeahead.ts handle_bulleting_or_numbering): it starts the next
 * item, or in an item without text ends the list. Null where a new line is just that.
 */
fun Writing.newLineInList(): Writing? {
    if (start != end || isInCode(text, start)) return null
    val line = text.substring(lineStart(text, start), start)
    val item = line.trimStart()
    val indent = line.dropLast(item.length)
    val mark = when {
        isBullet(item) -> item.take(2)
        isNumber(item) -> item.substringBefore(' ') + ' '
        else -> return null
    }
    if (item == mark) {
        val from = start - line.length
        return Writing(text.substring(0, from) + text.substring(start), from)
    }
    val next = mark.substringBefore('.').toBigIntegerOrNull()?.let { "${it.inc()}. " } ?: mark
    val added = "\n$indent$next"
    return Writing(text.substring(0, start) + added + text.substring(start), start + added.length)
}

/** Moves the list items among the selected lines in or [out], two spaces at a time (compose_ui.ts handle_list_indent). */
fun Writing.indent(out: Boolean): Writing {
    var first = 0
    var all = 0
    val new = text.substring(lines).split('\n').mapIndexed { index, line ->
        val moved = when {
            !isItem(line) -> 0
            !out -> 2
            else -> -line.take(2).takeWhile { it == ' ' }.length
        }
        if (index == 0) first = moved
        all += moved
        if (moved > 0) "  $line" else line.drop(-moved)
    }.joinToString("\n")
    return Writing(
        text.replaceRange(lines, new),
        (start + first).coerceAtLeast(lines.first),
        (end + all).coerceAtLeast(lines.first),
    )
}

/** Whether there's a list item among the lines that what's selected is on, for [indent] to move. */
val Writing.hasListItem: Boolean get() = text.substring(lines).lineSequence().any(::isItem)

/** As the server's fenced_code.py FENCE_RE: the fence, the language, and a header. */
private val OPENING_FENCE = Regex("""^(`{3,}|~{3,}) *\{?\.?([a-zA-Z0-9_+./#-]*) *(?:[^ ~`][^~`]*)?$""")

/** Whether a message written as [text] would have [position] in a code block. Quotes and spoilers may have some inside. */
fun isInCode(text: String, position: Int): Boolean {
    // Without the line of [position], whose fence isn't finished.
    val above = text.substring(0, lineStart(text, position))
    return CodeBlocks().apply { above.lineSequence().toList().dropLast(1).forEach(::add) }.isCode
}

/** Follows the blocks of a message from line to line. */
internal class CodeBlocks {
    private class Block(val fence: String, val hasText: Boolean, val isCode: Boolean)

    private val open = ArrayDeque<Block>()

    /** Whether the next line is code. */
    val isCode get() = open.lastOrNull()?.isCode == true

    /** Whether it's that or math, neither of which has any Markdown. */
    val isVerbatim get() = open.lastOrNull()?.hasText == false

    fun add(line: String) {
        val last = open.lastOrNull()
        if (last != null && line.trimEnd() == last.fence) {
            open.removeLast()
        } else if (last == null || last.hasText) {
            val (fence, language) = OPENING_FENCE.find(line)?.destructured ?: return
            val hasText = language.lowercase() in setOf(QUOTE, "quoted", SPOILER)
            open.addLast(Block(fence, hasText, isCode = !hasText && language.lowercase() != MATH))
        }
    }
}
