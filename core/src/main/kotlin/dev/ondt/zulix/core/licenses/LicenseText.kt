package dev.ondt.zulix.core.licenses

/**
 * A text of licenses/ laid out for the app's screen. License texts stay exactly as written, line for
 * line ([LicenseBlock.Preformatted]); only Zulix's own documents are read as Markdown, with their
 * headings, lists, tables, bold and code drawn rather than spelled out.
 */
sealed interface LicenseBlock {
    data class Heading(val level: Int, val spans: List<LicenseSpan>) : LicenseBlock
    /** Markdown prose, its lines joined as Markdown joins them: a list item starts a line of its own. */
    data class Paragraph(val lines: List<LicenseLine>) : LicenseBlock
    /** Lines shown as they are, never wrapped: a license text, or a fenced block of a document. */
    data class Preformatted(val lines: List<String>) : LicenseBlock
}

/** [isBullet]: a Markdown list item, without its dash. */
data class LicenseLine(val spans: List<LicenseSpan>, val isBullet: Boolean = false)

data class LicenseSpan(val text: String, val isBold: Boolean = false, val isCode: Boolean = false)

/** Zulix's own documents in licenses/, the ones read as Markdown. The other .md files are license texts. */
val markdownDocuments = setOf("THIRDPARTY.md", "libraries.md")

/** Lays out the file [name] of licenses/, whose text is [text]. */
fun formatLicenseFile(name: String, text: String): List<LicenseBlock> =
    if (name in markdownDocuments) formatMarkdown(text) else listOf(preformatted(text.lines()))

private fun preformatted(lines: List<String>) =
    LicenseBlock.Preformatted(lines.map { it.trimEnd().replace("\t", "    ").replace("\u000C", "") }.dropLastWhile { it.isEmpty() })

private val listItem = Regex("""^(\s*)[-*] """)

internal fun formatMarkdown(text: String): List<LicenseBlock> {
    val blocks = mutableListOf<LicenseBlock>()
    val paragraph = mutableListOf<LicenseLine>()
    var prose = StringBuilder()
    var isBullet = false
    fun endLine() {
        if (prose.isNotBlank()) paragraph += LicenseLine(inline(prose.toString().trim()), isBullet)
        prose = StringBuilder()
    }
    fun flush() {
        endLine()
        if (paragraph.isNotEmpty()) blocks += LicenseBlock.Paragraph(paragraph.toList())
        paragraph.clear()
    }
    val lines = text.replace("\r\n", "\n").lines()
    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trim()
        when {
            trimmed.isEmpty() -> flush()
            trimmed.startsWith("```") -> {
                flush()
                val fenced = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) fenced += lines[i++]
                blocks += preformatted(fenced)
            }
            Regex("^#{1,6} ").containsMatchIn(trimmed) -> {
                flush()
                val level = trimmed.takeWhile { it == '#' }.length
                blocks += LicenseBlock.Heading(level, inline(trimmed.drop(level).trim()))
            }
            trimmed.startsWith("|") -> {
                flush()
                val rows = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith("|")) rows += lines[i++].trim()
                blocks += table(rows)
                continue
            }
            listItem.containsMatchIn(lines[i]) -> {
                endLine()
                isBullet = true
                prose.append(trimmed.drop(2))
            }
            else -> {
                if (prose.isEmpty()) isBullet = false
                prose.append(' ').append(trimmed)
            }
        }
        i++
    }
    flush()
    return blocks
}

/** A Markdown table, each row a paragraph: its first cell in bold, then "Header: cell" for the others. */
private fun table(rows: List<String>): List<LicenseBlock> {
    fun cells(row: String) = row.removePrefix("|").removeSuffix("|").split("|").map { it.trim() }
    val header = cells(rows.first())
    return rows.drop(1).filterNot { row -> cells(row).all { it.matches(Regex(":?-+:?")) } }.map { row ->
        val values = cells(row)
        LicenseBlock.Paragraph(listOf(LicenseLine(inline(values.first()).map { it.copy(isBold = true) })) +
            values.drop(1).mapIndexed { index, value ->
                LicenseLine(listOf(LicenseSpan("${header.getOrElse(index + 1) { "" }}: ")) + inline(value))
            })
    }
}

/** `code`, **bold** and [links](url), the last shown as their text. */
internal fun inline(text: String): List<LicenseSpan> {
    val spans = mutableListOf<LicenseSpan>()
    var at = 0
    for (match in Regex("""`([^`]+)`|\*\*(.+?)\*\*|\[([^\]]+)]\([^)]*\)""").findAll(text)) {
        if (match.range.first > at) spans += LicenseSpan(text.substring(at, match.range.first))
        val (code, bold, link) = match.destructured
        spans += when {
            code.isNotEmpty() -> LicenseSpan(code, isCode = true)
            bold.isNotEmpty() -> LicenseSpan(bold, isBold = true)
            else -> LicenseSpan(link)
        }
        at = match.range.last + 1
    }
    if (at < text.length) spans += LicenseSpan(text.substring(at))
    return spans
}
