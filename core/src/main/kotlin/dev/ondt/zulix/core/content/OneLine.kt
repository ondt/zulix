package dev.ondt.zulix.core.content

private const val PUNCTUATION = ".,;:!?…"

/**
 * The [blocks] of a message on one line, each as [line] gives it. Lists and tables are set apart from the text around them
 * like their own items and cells, see [withCommas].
 */
internal fun oneLine(blocks: List<Block>, line: (Block) -> List<Inline>): List<Inline> = buildList {
    var before: Block? = null
    for (block in blocks) {
        val pieces = line(block)
        if (pieces.isBlank()) continue
        val last = before
        if (last != null) add(Inline.Text(if (last.hasItems || block.hasItems) separator() else " "))
        addAll(pieces)
        before = block
    }
}

internal fun Block.ItemList.oneLine(line: (Block) -> List<Inline>): List<Inline> = withCommas(
    items.mapIndexed { index, item ->
        val text = oneLine(item, line)
        if (start == null || text.isBlank()) text else listOf(Inline.Text("${start + index}. ")) + text
    },
)

internal fun Block.Table.oneLine(line: (List<Inline>) -> List<Inline>): List<Inline> =
    withCommas((listOf(header) + rows).flatten().map { line(it.inlines) })

/** The [parts] that aren't empty, with commas between them. */
private fun withCommas(parts: List<List<Inline>>): List<Inline> = buildList {
    for (part in parts) {
        if (part.isBlank()) continue
        if (isNotEmpty()) add(Inline.Text(separator()))
        addAll(part)
    }
}

/** What goes after these: a comma, unless they end with punctuation of their own. */
private fun List<Inline>.separator(): String {
    // The plain text of a custom emoji ends with a colon.
    val end = lastOrNull()?.takeIf { it !is Inline.CustomEmoji } ?: return ", "
    val char = listOf(end).plainText().trimEnd().lastOrNull()
    return if (char != null && char in PUNCTUATION) " " else ", "
}

private val Block.hasItems get() = this is Block.ItemList || this is Block.Table

private fun List<Inline>.isBlank() = plainText().isBlank()
