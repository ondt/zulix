package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.content.withoutAddresses
import dev.ondt.zulix.core.session.RealmState

/** Zulip's Markdown for [blocks] of a message, to quote a part of one. */
fun RealmState.contentMarkdown(blocks: List<Block>, realmUrl: String): String = ContentWriter(this, realmUrl).write(blocks).trim('\n')

private class ContentWriter(private val realm: RealmState, private val realmUrl: String) {
    fun write(blocks: List<Block>, between: String = "\n\n", isInList: Boolean = false): String =
        blocks.map { write(it, isInList) }.filter { it.isNotBlank() }.joinToString(between)

    /**
     * The server knows a fence only at the start of a line. What's [isInList] is indented, so quotes and code have their
     * older form there. Math blocks and spoilers have none, and never are in a list.
     */
    private fun write(block: Block, isInList: Boolean): String = when (block) {
        is Block.Paragraph -> writeText(block.inlines)

        is Block.Heading -> "#".repeat(block.level) + " " + writeText(block.inlines)

        is Block.Code -> if (isInList) block.text.prefixed("    ") else fenced(block.language.orEmpty(), block.text)

        is Block.MathBlock -> fenced("math", block.tex)

        is Block.Quote ->
            if (isInList) write(block.blocks, isInList = true).prefixed("> ") else fenced("quote", write(block.blocks))

        is Block.Spoiler -> fenced("spoiler " + write(block.header).replace('\n', ' '), write(block.content))

        is Block.ItemList -> {
            val between = if (block.loose || block.hasQuoteOrCode) "\n\n" else "\n"
            block.items.withIndex().joinToString(between) { (index, item) ->
                val marker = if (block.start == null) "* " else "${block.start + index}. "
                // Right behind the marker, code would be text.
                val start = if (item.firstOrNull() is Block.Code) "\n" else ""
                marker + (start + write(item, between, isInList = true)).replace("\n", "\n  ")
            }
        }

        is Block.Table -> table(block)

        is Block.Images -> block.images.joinToString("\n") { "![${it.title}](${address(it.originalUrl)})" }

        is Block.Media -> "![${block.title}](${address(block.url)})"

        Block.Rule -> "---"

        is Block.LinkPreview, is Block.Tweet -> ""
    }

    /** They end only at an empty line, also at the end of an item. */
    private val Block.ItemList.hasQuoteOrCode: Boolean
        get() = items.any { item -> item.any { it is Block.Quote || it is Block.Code || (it is Block.ItemList && it.hasQuoteOrCode) } }

    private fun String.prefixed(start: String) = lines().joinToString("\n") { start + it }

    /** In more backquotes than anything in it. */
    private fun fenced(start: String, content: String): String {
        val fence = "`".repeat(maxOf(2, FENCES.findAll(content).maxOfOrNull { it.value.length } ?: 0) + 1)
        return "$fence${start.trim()}\n$content\n$fence"
    }

    private fun table(table: Block.Table): String {
        val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
        fun row(cells: List<String>) = cells.joinToString(" | ", "| ", " |")
        fun texts(cells: List<Block.Cell>) = List(columns) { column ->
            writeText(cells.getOrNull(column)?.inlines.orEmpty(), isInTable = true).replace('\n', ' ')
        }
        val lines = List(columns) { column ->
            when (table.header.getOrNull(column)?.alignment) {
                Block.Alignment.CENTER -> ":---:"
                Block.Alignment.END -> "---:"
                else -> "---"
            }
        }
        return (listOf(texts(table.header), lines) + table.rows.map(::texts)).joinToString("\n", transform = ::row)
    }

    private fun writeText(inlines: List<Inline>, isInTable: Boolean = false): String = inlines.joinToString("") { inline ->
        when (inline) {
            is Inline.Text -> if (isInTable) inline.text.replace("|", "\\|") else inline.text

            is Inline.Styled -> marked(writeText(inline.children, isInTable), MARKS[inline.style].orEmpty())

            is Inline.Code -> inlineCode(inline.text)

            is Inline.Link -> link(inline, writeText(inline.children, isInTable))

            is Inline.Mention -> mention(inline)

            is Inline.Emoji -> ":${inline.name.replace(' ', '_')}:"

            is Inline.CustomEmoji -> ":${inline.name}:"

            is Inline.Time -> "<time:${inline.instant}>"

            // The server's text for what isn't TeX still has the dollars.
            is Inline.Math -> if (inline.isError) inline.tex else "$$${inline.tex}$$"

            is Inline.Picture -> "![${inline.image.title}](${address(inline.image.originalUrl)})"

            Inline.LineBreak -> "\n"
        }
    }

    /** The spaces at its edges go outside of its [marks], which wouldn't be any beside them. */
    private fun marked(text: String, marks: String): String {
        val inner = text.trim()
        if (inner.isEmpty() || marks.isEmpty()) return text
        return text.takeWhile { it.isWhitespace() } + marks + inner + marks + text.takeLastWhile { it.isWhitespace() }
    }

    private fun link(link: Inline.Link, text: String): String {
        val url = resolveRealmUrl(realmUrl, link.url)
        if (link.channel != null) realm.conversationSyntax(url, realmUrl)?.let { return it }
        // Addresses, which the server links by itself.
        val isAddress = text == url || text == link.url || text in ADDED.map { url.removePrefix(it) }
        return if (isAddress || realm.linkifiers.withoutAddresses(url) == text) text else "[$text](${address(link.url)})"
    }

    /** Files stay at the server's own address without its name, as they're written there. */
    private fun address(url: String) = if (url.startsWith("/user_uploads/")) url else resolveRealmUrl(realmUrl, url)

    private fun mention(mention: Inline.Mention): String {
        val at = if (mention.isSilent) "@_" else "@"
        val name = mention.text.removePrefix("@")
        return when (mention.kind) {
            // By the ID, as two people can have the same name.
            Inline.MentionKind.USER -> "$at**${realm.users[mention.userId]?.name ?: name}${mention.userId?.let { "|$it" }.orEmpty()}**"

            Inline.MentionKind.GROUP -> "$at*${realm.userGroups[mention.groupId]?.name ?: name}*"

            Inline.MentionKind.WILDCARD -> "$at**$name**"
        }
    }

    private companion object {
        val FENCES = Regex("(?m)^`{3,}")
        val MARKS = mapOf(Inline.Style.BOLD to "**", Inline.Style.ITALIC to "*", Inline.Style.STRIKETHROUGH to "~~")

        /** What the server puts before an address written without it. */
        val ADDED = listOf("http://", "https://", "mailto:")
    }
}
