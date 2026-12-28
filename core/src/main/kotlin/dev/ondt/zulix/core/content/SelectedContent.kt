package dev.ondt.zulix.core.content

import java.util.IdentityHashMap

/**
 * Which part of a message is selected. The message's texts are the inlines of a paragraph, a heading or a table's cell,
 * and those blocks that are a text of their own. Each is told by its very object, as others can say the same.
 */
class SelectedParts {
    /** The texts there are to select, which those in a closed spoiler aren't. */
    private val shown = IdentityHashMap<Any, Unit>()
    private val selected = IdentityHashMap<Any, Map<Int, IntRange>>()

    /** Of what [text] says, [parts] are selected: characters of an inline by its number (see [parts]), or of a block as number 0. */
    fun add(text: Any, parts: Map<Int, IntRange>) {
        shown[text] = Unit
        if (parts.values.any { !it.isEmpty() }) selected[text] = parts
    }

    internal fun isShown(text: Any) = text in shown
    internal operator fun get(text: Any) = selected[text]
    internal val size get() = selected.size
}

/**
 * What's in this inline to select one by one, or null for one with a number of its own in [SelectedParts]: numbers
 * count those from the start of a text. Except for text and code, such an inline is selected as a whole.
 */
val Inline.parts: List<Inline>?
    get() = when (this) {
        is Inline.Styled -> children
        is Inline.Link -> children.takeIf { channel == null }
        else -> null
    }

/** What of these blocks is selected, still in the lists, quotes and spoilers it's in. */
fun List<Block>.selected(parts: SelectedParts): List<Block> = SelectionCutter(parts, linksIn(this)).cut(this)

private class SelectionCutter(private val selected: SelectedParts, private val links: Set<String>) {
    /** How many of the selected texts there were so far. */
    private var seen = 0

    private val isBetween get() = seen in 1..<selected.size

    fun cut(blocks: List<Block>): List<Block> = blocks.flatMap(::cut)

    private fun cut(block: Block): List<Block> = when (block) {
        is Block.Paragraph -> cutText(block.inlines).map(Block::Paragraph)

        is Block.Heading -> cutText(block.inlines).map { inlines ->
            // A few words of nothing but a heading come without its look, as in the web app.
            if (selected.size == 1 && inlines != block.inlines) Block.Paragraph(inlines) else Block.Heading(block.level, inlines)
        }

        is Block.Code -> listOfNotNull(cutCode(block))

        is Block.MathBlock -> if (take(block) != null) listOf(block) else emptyList()

        is Block.Quote -> cut(block.blocks).let { if (it.isEmpty()) it else listOf(Block.Quote(it)) }

        is Block.ItemList -> cutList(block)

        is Block.Spoiler -> cutSpoiler(block)

        is Block.Table -> listOfNotNull(cutTable(block))

        // There's nothing in them to select, but they're between what is.
        is Block.Media, Block.Rule -> if (isBetween) listOf(block) else emptyList()

        is Block.Images -> {
            // Not the previews of links, which the server adds.
            val written = if (isBetween) block.images.filter { it.originalUrl !in links } else emptyList()
            if (written.isEmpty()) emptyList() else listOf(block.copy(images = written))
        }

        is Block.LinkPreview, is Block.Tweet -> emptyList()
    }

    private fun take(text: Any): Map<Int, IntRange>? = selected[text]?.also { seen++ }

    /** At most one. */
    private fun cutText(inlines: List<Inline>): List<List<Inline>> {
        val parts = take(inlines) ?: return emptyList()
        var number = 0
        fun cut(inlines: List<Inline>): List<Inline> = inlines.mapNotNull { inline ->
            if (inline.parts == null) {
                val range = parts[number++]?.takeUnless { it.isEmpty() } ?: return@mapNotNull null
                return@mapNotNull when (inline) {
                    is Inline.Text -> Inline.Text(inline.text.cut(range))
                    is Inline.Code -> Inline.Code(inline.text.cut(range))
                    else -> inline
                }
            }
            when (inline) {
                is Inline.Styled -> inline.copy(children = cut(inline.children)).takeIf { it.children.isNotEmpty() }
                is Inline.Link -> inline.copy(children = cut(inline.children)).takeIf { it.children.isNotEmpty() }
                else -> inline
            }
        }
        return listOf(cut(inlines)).filter { it.isNotEmpty() }
    }

    private fun String.cut(range: IntRange) = substring(range.first.coerceIn(0, length), (range.last + 1).coerceIn(0, length))

    private fun cutCode(code: Block.Code): Block? {
        val text = code.text
        val part = text.cut(take(code)?.get(0) ?: return null)
        if (part == text) return code
        val lines = part.trim('\n')
        // A piece of a line, as the web app has it.
        if ('\n' !in lines) return lines.trim().ifEmpty { null }?.let { Block.Paragraph(listOf(Inline.Code(it))) }
        return Block.Code(code.language, listOf(CodeToken(lines, null)))
    }

    private fun cutList(list: Block.ItemList): List<Block> {
        val items = list.items.map(::cut)
        val first = items.indexOfFirst { it.isNotEmpty() }
        if (first < 0) return emptyList()
        // With nothing selected of an item but the list in it, that list isn't in an item anymore.
        val isListOnly = items[first].first() is Block.ItemList && list.items[first].first() !is Block.ItemList
        val from = if (isListOnly) first + 1 else first
        val rest = items.drop(from).filter { it.isNotEmpty() }
        val before = if (isListOnly) items[first] else emptyList()
        if (rest.isEmpty()) return before
        val last = before.lastOrNull() as? Block.ItemList
        // Two lists of bullets would be one with room between its items.
        if (last != null && last.start == null && list.start == null) return before.dropLast(1) + last.copy(items = last.items + rest)
        return before + Block.ItemList(list.start?.plus(from), rest, list.loose)
    }

    private fun cutSpoiler(spoiler: Block.Spoiler): List<Block> {
        val isUntitled = spoiler.header.isEmpty() && take(spoiler) != null
        val header = cut(spoiler.header)
        val content = cut(spoiler.content)
        return when {
            // What's hidden stays so, under its title.
            content.isNotEmpty() -> listOf(spoiler.copy(content = content))

            header.isEmpty() && !isUntitled -> emptyList()

            // Closed, it's there as a whole.
            header == spoiler.header && !isShown(spoiler.content) -> listOf(spoiler)

            else -> header
        }
    }

    private fun isShown(blocks: List<Block>): Boolean = blocks.any { block ->
        when (block) {
            is Block.Paragraph -> selected.isShown(block.inlines)
            is Block.Heading -> selected.isShown(block.inlines)
            is Block.Quote -> isShown(block.blocks)
            is Block.ItemList -> block.items.any(::isShown)
            is Block.Spoiler -> selected.isShown(block) || isShown(block.header)
            is Block.Table -> (block.header + block.rows.flatten()).any { selected.isShown(it.inlines) }
            else -> selected.isShown(block)
        }
    }

    /** What's in a single cell is only a text. A table keeps its header, as it can't be without one. */
    private fun cutTable(table: Block.Table): Block? {
        val rows =
            (listOf(table.header) + table.rows).map { row -> row.map { it.copy(inlines = cutText(it.inlines).singleOrNull().orEmpty()) } }
        val cells = rows.flatten().filter { it.inlines.isNotEmpty() }
        if (cells.size < 2) return cells.singleOrNull()?.let { Block.Paragraph(it.inlines) }
        return Block.Table(table.header, rows.drop(1).filter { row -> row.any { it.inlines.isNotEmpty() } })
    }
}

private fun linksIn(blocks: List<Block>): Set<String> {
    val links = HashSet<String>()
    fun add(inlines: List<Inline>): Unit = inlines.forEach { inline ->
        if (inline is Inline.Link) links += inline.url
        inline.parts?.let(::add)
    }
    fun addBlocks(blocks: List<Block>): Unit = blocks.forEach { block ->
        when (block) {
            is Block.Paragraph -> add(block.inlines)
            is Block.Heading -> add(block.inlines)
            is Block.Quote -> addBlocks(block.blocks)
            is Block.ItemList -> block.items.forEach(::addBlocks)
            is Block.Spoiler -> addBlocks(block.header + block.content)
            is Block.Table -> (block.header + block.rows.flatten()).forEach { add(it.inlines) }
            else -> Unit
        }
    }
    addBlocks(blocks)
    return links
}
