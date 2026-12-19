package dev.ondt.zulix.core.content

/**
 * The class of KaTeX's automatic equation numbers, which environments like {equation} and {align}
 * write as an empty element. The web app numbers them with a CSS counter
 * (katex.css: `.eqn-num::before { counter-increment: katexEqnNo; content: "(" counter(katexEqnNo) ")" }`),
 * reset only once for the whole page; Zulix counts them within each message instead, so a
 * message's equations are numbered the same wherever it shows. A \tag is written out as text and
 * takes no number.
 */
internal const val EQUATION_NUMBER = "eqn-num"

/** Elements with the class, but not mml-eqn-num, which is in the MathML copy. */
private val EQUATION_NUMBER_CLASS = Regex("""class="(?:[^"]*\s)?eqn-num(?:\s[^"]*)?"""")

/** How many automatic equation numbers a formula's KaTeX HTML has. */
internal fun countEquationNumbers(katexHtml: String): Int = EQUATION_NUMBER_CLASS.findAll(katexHtml).count()

/** Gives each formula in [blocks] the number its first equation gets, counting in document order from 1. */
internal fun numberEquations(blocks: List<Block>): List<Block> = EquationCounter().blocks(blocks)

private class EquationCounter {
    private var next = 1

    private fun take(katexHtml: String?): Int {
        val first = next
        if (katexHtml != null) next += countEquationNumbers(katexHtml)
        return first
    }

    fun blocks(blocks: List<Block>): List<Block> = blocks.map(::block)

    private fun block(block: Block): Block = when (block) {
        is Block.MathBlock -> block.copy(firstEquation = take(block.katexHtml))
        is Block.Paragraph -> block.copy(inlines = inlines(block.inlines))
        is Block.Heading -> block.copy(inlines = inlines(block.inlines))
        is Block.Quote -> block.copy(blocks = blocks(block.blocks))
        is Block.ItemList -> block.copy(items = block.items.map(::blocks))
        is Block.Spoiler -> block.copy(header = blocks(block.header), content = blocks(block.content))
        is Block.Table -> block.copy(header = cells(block.header), rows = block.rows.map(::cells))
        else -> block
    }

    private fun cells(cells: List<Block.Cell>) = cells.map { it.copy(inlines = inlines(it.inlines)) }

    private fun inlines(inlines: List<Inline>): List<Inline> = inlines.map { inline ->
        when (inline) {
            is Inline.Math -> inline.copy(firstEquation = take(inline.katexHtml))
            is Inline.Styled -> inline.copy(children = inlines(inline.children))
            is Inline.Link -> inline.copy(children = inlines(inline.children))
            else -> inline
        }
    }
}
