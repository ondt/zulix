package dev.ondt.zulix.core.content

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/*
 * What an edit changed, from the content_html_diff in a message's history. The server compares the
 * two versions' HTML word by word with lxml's htmldiff (zerver/lib/html_diff.py) and puts what's
 * new in span.highlight_text_inserted and what's gone in span.highlight_text_deleted. No message
 * has those classes otherwise. htmldiff knows nothing of Zulip's markup, so the spans can be
 * anywhere in it, even inside a mention.
 */

private const val INSERTED = "highlight_text_inserted"
private const val DELETED = "highlight_text_deleted"

/** An attribute of the document of a diff, so that parsing any other message needn't look for changes. */
private const val IS_DIFF = "data-is-diff"

/**
 * A version of a message as its history shows it. [inserted] and [deleted] are the pieces of text
 * the edit put in and took out, for those who can't see them marked.
 */
class MessageVersionContent(val content: MessageContent, val inserted: List<String> = emptyList(), val deleted: List<String> = emptyList())

/** A version without changes marked, such as the first one. */
fun parseMessageVersion(html: String): MessageVersionContent {
    val document = Jsoup.parseBodyFragment(html)
    document.body().finishImages()
    return MessageVersionContent(parseMessageContent(html, document))
}

/** The [diff] between the HTML [before] and [after] an edit. */
fun parseMessageDiff(diff: String, before: String, after: String): MessageVersionContent {
    val document = Jsoup.parseBodyFragment(diff)
    document.attr(IS_DIFF, true)
    document.body().finishImages()
    document.body().shortenLinks()
    fun texts(name: String) = document.getElementsByClass(name).map { it.text() }.filter { it.isNotBlank() }
    val inserted = texts(INSERTED)
    val deleted = texts(DELETED)
    val content = parseMessageContent(diff, document)
    if ("<pre" !in diff) return MessageVersionContent(content, inserted, deleted)
    val spaces = CodeSpaces(parseMessageContent(before).blocks.code(), parseMessageContent(after).blocks.code())
    return MessageVersionContent(content.copy(blocks = spaces.restore(content.blocks)), inserted, deleted)
}

/**
 * A version whose image was still being processed keeps the spinner for good. As the web app does
 * (message_edit_history.ts), it becomes the picture for a missing file.
 */
private fun Element.finishImages() = getElementsByClass("image-loading-placeholder").toList().forEach {
    it.attr("src", "/static/images/errors/image-not-exist.png")
    it.removeClass("image-loading-placeholder")
}

/** htmldiff writes " Link: " and the address after a changed link's text. Not needed where the text is the address. */
private fun Element.shortenLinks() = select("a[href]").forEach { link ->
    val address = link.attr("href")
    link.textNodes().filter { it.text().trim() == "$address Link: $address" }.forEach { it.text(address) }
}

private val Element.change: Inline.Style?
    get() = when {
        hasClass(INSERTED) -> Inline.Style.INSERTED
        hasClass(DELETED) -> Inline.Style.DELETED
        hasClass(MATCHED) -> Inline.Style.MATCHED
        else -> null
    }

/** Whether this is or holds something an edit changed. */
internal fun Element.hasChanges(): Boolean = ownerDocument()?.hasAttr(IS_DIFF) == true &&
    (change != null || getElementsByClass(INSERTED).isNotEmpty() || getElementsByClass(DELETED).isNotEmpty())

/** An inline element with changes in it, or null for one that takes them as its children, such as bold text. */
internal fun parseChangedInline(element: Element): List<Inline>? {
    val change = element.change
    return when {
        change != null -> parseMarked(element, change)

        element.normalName() == "code" -> listOf(parseMarkedCode(element))

        // Drawn as one thing, so it's shown whole, before and after.
        element.hasClass("katex") || element.hasClass("katex-display") ->
            listOf(Inline.Style.INSERTED to DELETED, Inline.Style.DELETED to INSERTED).flatMap { (style, other) ->
                val version = element.clone().apply { without(other) }.unmarked()
                // htmldiff's own spaces. KaTeX writes its as no-break ones.
                version.select("*").flatMap { it.textNodes() }.filter { it.isBlank }.forEach { it.remove() }
                listOf(Inline.Text(" "), Inline.Styled(style, parseInline(version)))
            }.drop(1)

        // A name or a picture that's new, and after it what was there.
        element.hasClass("user-mention") || element.hasClass("user-group-mention") || element.hasClass("topic-mention") ||
            element.hasClass("emoji") || element.normalName() == "time" -> {
            val now = element.clone()
            val gone = now.without(DELETED)
            val isNew = now.getElementsByClass(INSERTED).isNotEmpty()
            val shown = parseInline(now.unmarked())
            (if (isNew) listOf(Inline.Styled(Inline.Style.INSERTED, shown)) else shown) +
                gone.flatMap { parseMarked(it, Inline.Style.DELETED) }
        }

        else -> null
    }
}

/** Takes out the elements with class [name], and returns them. */
private fun Element.without(name: String): List<Element> = getElementsByClass(name).toList().onEach { it.remove() }

/** Without the spans around what changed, whose content stays. */
private fun Element.unmarked(): Element = apply {
    (getElementsByClass(INSERTED) + getElementsByClass(DELETED)).forEach { it.unwrap() }
}

private fun parseMarked(element: Element, change: Inline.Style): List<Inline> {
    // Between list items or paragraphs there are spans of only a space, which draw nothing.
    if (element.children().isEmpty() && element.text().isBlank()) return listOf(Inline.Text(" "))
    val children = mutableListOf<Inline>()
    for (inline in parseNested(element.childNodes())) {
        // As in a browser, no space starts a line.
        children +=
            if (inline is Inline.Text && children.lastOrNull() == Inline.LineBreak) Inline.Text(inline.text.trimStart(' ')) else inline
        // The mark behind a picture hardly shows, so its name is marked beside it.
        if (inline is Inline.Picture && inline.image.title.isNotEmpty()) children += Inline.Text(" " + inline.image.title)
    }
    return listOf(Inline.Styled(change, children.map { it.withChangedPictures(change) }))
}

private fun Inline.withChangedPictures(change: Inline.Style): Inline = when (this) {
    is Inline.Picture -> Inline.Picture(image.copy(change = change))
    is Inline.Styled -> copy(children = children.map { it.withChangedPictures(change) })
    is Inline.Link -> copy(children = children.map { it.withChangedPictures(change) })
    else -> this
}

private fun parseMarkedCode(element: Element): Inline.Code {
    val text = StringBuilder()
    val changes = mutableListOf<Pair<IntRange, Inline.Style>>()
    element.forEachText { piece, _, change ->
        if (change != null && piece.isNotEmpty()) changes += (text.length until text.length + piece.length) to change
        text.append(piece)
    }
    // It ends with a space of htmldiff's.
    val code = text.trimEnd().toString()
    return Inline.Code(
        code,
        changes.mapNotNull { (range, change) -> (range.first..minOf(range.last, code.lastIndex)).takeIf { !it.isEmpty() }?.to(change) },
    )
}

/**
 * A preview of an image, a video or a link, with changes in it: the address, which htmldiff writes
 * out as "Link: ...", marked, with the preview itself below. A picture or video that's gone is
 * there too, after what took its place.
 */
internal fun parseChangedPreview(element: Element): List<Block> {
    val links = element.getElementsByClass(INSERTED) + element.getElementsByClass(DELETED)
    val names = links.mapNotNull { span ->
        val change = span.change ?: return@mapNotNull null
        val link = span.selectFirst("a[href]") ?: span.closest("a[href]") ?: return@mapNotNull null
        val name = link.attr("title").ifEmpty { link.attr("href") }
        Inline.Styled(change, listOf(Inline.Link(link.attr("href"), listOf(Inline.Text(name)))))
    }.distinct()
    fun preview(other: String): List<Block> {
        val version = element.clone().apply { without(other) }.unmarked()
        return if (version.selectFirst("a") == null) emptyList() else parseBlock(version)
    }
    val now = preview(DELETED)
    val gone = preview(INSERTED).filter { it is Block.Images && it !in now }
    val isNew = element.getElementsByClass(INSERTED).any { it.selectFirst("a") != null }
    val preview = (if (isNew) now.map { it.withChange(Inline.Style.INSERTED) } else now) + gone.map { it.withChange(Inline.Style.DELETED) }
    val line = names.flatMapIndexed { index, name -> if (index == 0) listOf(name) else listOf(Inline.Text(" "), name) }
    return listOfNotNull(Block.Paragraph(line).takeIf { line.isNotEmpty() }) + preview
}

private fun Block.withChange(change: Inline.Style): Block =
    if (this is Block.Images) copy(images = images.map { it.copy(change = change) }) else this

/** The tokens of a code block: htmldiff can put the code element inside its spans, or end it before one. */
internal fun parseChangedCode(element: Element): List<CodeToken> {
    val tokens = mutableListOf<CodeToken>()
    element.forEachText { text, type, change -> if (text.isNotEmpty()) tokens += CodeToken(text, type, change) }
    return tokens
}

private fun Element.forEachText(action: (text: String, type: String?, change: Inline.Style?) -> Unit) {
    fun visit(node: Node, type: String?, change: Inline.Style?) {
        when (node) {
            is TextNode -> action(node.wholeText, type, change)

            is Element -> {
                val here = node.change
                val name = if (here != null || node.normalName() != "span") type else node.className().ifEmpty { null } ?: type
                node.childNodes().forEach { visit(it, name, here ?: change) }
            }
        }
    }
    childNodes().forEach { visit(it, null, null) }
}

/**
 * Puts back the spaces and line breaks of code, which htmldiff mostly drops between tokens (the web
 * app then shows it all on one line). The characters of a block that aren't spaces are those of a
 * block in the version [after] once the deleted ones are left out, and of one [before] without the
 * inserted ones, so the spaces come from there. A block that matches neither stays as it is.
 */
private class CodeSpaces(before: List<Block.Code>, after: List<Block.Code>) {
    /** Code without its spaces, and before each character, the spaces that were there. */
    private class Source(text: String) {
        val letters = StringBuilder()
        val spaces = mutableListOf<String>()

        init {
            var from = 0
            for ((index, char) in text.withIndex()) {
                if (char.isWhitespace()) continue
                spaces += text.substring(from, index)
                letters.append(char)
                from = index + 1
            }
        }
    }

    private val before = before.map { Source(it.text) }
    private val after = after.map { Source(it.text) }

    fun restore(blocks: List<Block>): List<Block> = blocks.map { block ->
        when (block) {
            is Block.Code -> if (block.tokens.any { it.change != null }) restore(block) else unchanged(block)
            is Block.Quote -> block.copy(blocks = restore(block.blocks))
            is Block.ItemList -> block.copy(items = block.items.map(::restore))
            is Block.Spoiler -> block.copy(header = restore(block.header), content = restore(block.content))
            else -> block
        }
    }

    private fun List<Source>.matching(block: Block.Code, without: Inline.Style): Source? {
        val letters = block.tokens.filter { it.change != without }.joinToString("") { it.text }.filterNot(Char::isWhitespace)
        return if (letters.isEmpty()) Source("") else find { it.letters.contentEquals(letters) }
    }

    private fun unchanged(block: Block.Code) = if (after.isEmpty()) block else restore(block)

    private fun restore(block: Block.Code): Block.Code {
        val new = after.matching(block, without = Inline.Style.DELETED) ?: return block
        // Some of what's deleted may have ended up outside the block. Then it keeps the spaces it has.
        val old = before.matching(block, without = Inline.Style.INSERTED)
        var newIndex = 0
        var oldIndex = 0
        var lastChange: Inline.Style? = null
        val tokens = block.tokens.flatMap { token ->
            val isDeleted = token.change == Inline.Style.DELETED
            if (isDeleted && old == null) return@flatMap listOf(token)
            val text = buildString {
                for (char in token.text) {
                    if (char.isWhitespace()) continue
                    append(if (isDeleted) old!!.spaces[oldIndex] else new.spaces[newIndex])
                    append(char)
                    if (!isDeleted) newIndex++
                    if (token.change != Inline.Style.INSERTED) oldIndex++
                }
            }
            if (text.isEmpty()) return@flatMap emptyList()
            // The space or the line break before a change isn't marked.
            val space = if (token.change != null && token.change != lastChange) text.takeWhile(Char::isWhitespace) else ""
            lastChange = token.change
            listOfNotNull(CodeToken(space, null).takeIf { space.isNotEmpty() }, token.copy(text = text.substring(space.length)))
        }
        return block.copy(tokens = tokens)
    }
}

private fun List<Block>.code(): List<Block.Code> = flatMap { block ->
    when (block) {
        is Block.Code -> listOf(block)
        is Block.Quote -> block.blocks.code()
        is Block.ItemList -> block.items.flatMap { it.code() }
        is Block.Spoiler -> block.header.code() + block.content.code()
        else -> emptyList()
    }
}
