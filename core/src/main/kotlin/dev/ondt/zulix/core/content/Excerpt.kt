package dev.ondt.zulix.core.content

private val SPACES = Regex("\\s+")

/**
 * The message as one run of text, for a line or two of it in a list of what a search found: with the
 * words found still marked ([Inline.Style.MATCHED]), and without what a line has no room for. If the
 * first of them is further in than [before] characters, it starts about that far before it.
 */
fun MessageContent.excerpt(before: Int): List<Inline> {
    val whole = oneLine(blocks) { it.excerpt() }.joined()
    val first = whole.indexOfFirst { it.isMatch }
    var room = before
    var start = first
    while (start > 0 && whole[start - 1].length <= room) room -= whole[--start].length
    if (start <= 0) return whole
    val cut = (whole[start - 1] as? Inline.Text)?.text.orEmpty().takeLast(room).substringAfter(' ', "")
    return listOf(Inline.Text("… $cut")) + whole.drop(start)
}

private val Inline.isMatch get() = this is Inline.Styled && style == Inline.Style.MATCHED

/** About as many characters as it takes up. */
private val Inline.length: Int
    get() = when (this) {
        is Inline.Emoji, is Inline.CustomEmoji -> 2
        else -> listOf(this).plainText().length
    }

/** Neighboring text joined, on one line, and without spaces at the ends. */
private fun List<Inline>.joined(): List<Inline> {
    val out = ArrayList<Inline>()
    for (piece in this) {
        val last = out.lastOrNull()
        if (piece is Inline.Text && last is Inline.Text) out[out.lastIndex] = Inline.Text(last.text + piece.text) else out += piece
    }
    return out.mapIndexedNotNull { index, piece ->
        if (piece !is Inline.Text) return@mapIndexedNotNull piece
        var text = piece.text.replace(SPACES, " ")
        if (index == 0) text = text.trimStart()
        if (index == out.lastIndex) text = text.trimEnd()
        Inline.Text(text).takeIf { text.isNotEmpty() }
    }
}

private fun Block.excerpt(): List<Inline> = when (this) {
    is Block.Paragraph -> inlines.excerpt()

    is Block.Heading -> inlines.excerpt()

    is Block.Quote -> oneLine(blocks) { it.excerpt() }

    is Block.ItemList -> oneLine { it.excerpt() }

    is Block.Table -> oneLine { it.excerpt() }

    is Block.Code -> tokens.map { token ->
        val text = Inline.Text(token.text)
        if (token.change == Inline.Style.MATCHED) Inline.Styled(Inline.Style.MATCHED, listOf(text)) else text
    }

    // What a spoiler hides stays hidden.
    is Block.Spoiler, is Block.MathBlock, is Block.Images, is Block.Media, is Block.LinkPreview, Block.Rule ->
        listOf(Inline.Text(plainText()))
}

private fun List<Inline>.excerpt(): List<Inline> = buildList { this@excerpt.addTo(this) }

private fun List<Inline>.addTo(out: MutableList<Inline>) {
    for (inline in this) {
        when (inline) {
            is Inline.Text, is Inline.Emoji, is Inline.CustomEmoji, is Inline.Mention, is Inline.Code, is Inline.Time -> out += inline
            is Inline.Styled -> if (inline.isMatch) out += inline else inline.children.addTo(out)
            is Inline.Link -> inline.children.addTo(out)
            is Inline.Math, is Inline.Picture, Inline.LineBreak -> out += Inline.Text(listOf(inline).plainText())
        }
    }
}
