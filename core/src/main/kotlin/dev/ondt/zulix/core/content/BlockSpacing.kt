package dev.ondt.zulix.core.content

/**
 * Room between blocks, from the web app's margins (rendered_markdown.css). [spaces] counts its
 * --markdown-interelement-space-px, s, 0.3 of the text's line; [px] is a fixed pixel size, which
 * that stylesheet writes for its old 14px base. The room is the larger of the two once both are
 * in the same unit, as for a heading, whose 15px above it beats the s under a paragraph.
 */
data class Spacing(val spaces: Float, val px: Float = 0f)

/**
 * The room between two neighbouring blocks: as CSS collapses the margins, the larger of the upper
 * block's bottom margin and the lower one's top margin. The margins of a block's first and last
 * child count as its own where nothing (a border, padding) holds them inside, as for quotes and
 * lists. [bareText] says that paragraphs at this level aren't paragraphs in the HTML but the bare
 * text of a tight list's item, which has no margins.
 *
 * The web app's margins (rendered_markdown.css): a paragraph has s below it, half that when a list
 * follows, and 2s above when it follows a paragraph (to match the room between two one-line
 * messages). Headings have 15px above, none when first, and s below. A rule has 2s on both sides,
 * a spoiler 2s below, and lists, quotes, code, tables, link previews and image previews s below.
 * A gallery inside a paragraph has s/2 from the paragraph's text around it.
 */
fun spacingBetween(above: Block, below: Block, bareText: Boolean = false): Spacing {
    // A gallery inside a paragraph, between lines of its text, has s/2 from that text
    // (rendered_markdown.css p .message-thumbnail-gallery).
    if ((below is Block.Images && below.textBefore) || (above is Block.Images && above.textAfter)) return Spacing(0.5f)
    val bottom = bottomMargin(above, below, bareText)
    return when {
        below is Block.Heading -> Spacing(bottom, px = 15f)
        else -> Spacing(maxOf(bottom, topMargin(below, above, bareText)))
    }
}

/**
 * The room above the item at [index] of [list]: items have no margins of their own, so it's the
 * one between the margins of the last block above and the first below.
 */
fun spacingBeforeItem(list: Block.ItemList, index: Int): Spacing {
    val above = trailingSpaces(list.items[index - 1], bareText = !list.loose)
    val first = list.items[index].firstOrNull() ?: return Spacing(above)
    return Spacing(maxOf(above, topMargin(first, null, !list.loose)))
}

/**
 * The top margin of the first of [blocks], in s: the room above them where they open a message or
 * a spoiler's content. The web app keeps it inside those, as they hide their overflow or have
 * padding (message_row.css .message_content, rendered_markdown.css .spoiler-content), so a message
 * opening with a rule has 2s above it, as one opening with a quote of a rule does. A paragraph or
 * a heading opening one has none (rendered_markdown.css h1:first-child).
 */
fun leadingSpaces(blocks: List<Block>): Float = blocks.firstOrNull()?.let { topMargin(it, null, false) } ?: 0f

/** The bottom margin of the last of [blocks], in s: what's left below them where nothing follows. */
fun trailingSpaces(blocks: List<Block>, bareText: Boolean = false): Float =
    blocks.lastOrNull()?.let { bottomMargin(it, next = null, bareText) } ?: 0f

private fun Block.isParagraph() = this is Block.Paragraph || this is Block.MathBlock

/** In s. Headings are handled by [spacingBetween], as theirs is in px; one opening a block has none. */
private fun topMargin(block: Block, previous: Block?, bareText: Boolean): Float = when (block) {
    is Block.Paragraph, is Block.MathBlock -> if (!bareText && previous != null && previous.isParagraph()) 2f else 0f

    Block.Rule -> 2f

    // Nothing holds a first child's margin inside a quote or a list, so it's theirs.
    is Block.Quote -> block.blocks.firstOrNull()?.let { topMargin(it, null, false) } ?: 0f

    is Block.ItemList -> block.items.firstOrNull()?.firstOrNull()?.let { topMargin(it, null, !block.loose) } ?: 0f

    else -> 0f
}

/** In s. */
private fun bottomMargin(block: Block, next: Block?, bareText: Boolean): Float = when (block) {
    is Block.Paragraph, is Block.MathBlock -> when {
        bareText -> 0f
        next is Block.ItemList -> 0.5f
        else -> 1f
    }

    Block.Rule, is Block.Spoiler -> 2f

    is Block.Quote -> maxOf(1f, trailingSpaces(block.blocks))

    is Block.ItemList -> maxOf(1f, trailingSpaces(block.items.lastOrNull().orEmpty(), !block.loose))

    else -> 1f
}
