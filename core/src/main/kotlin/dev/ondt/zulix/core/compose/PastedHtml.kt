package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.content.withoutAddresses
import dev.ondt.zulix.core.session.RealmState
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Formatted text from another app or page as Zulip's Markdown: the rules of the web app's paste_handler_converter
 * (compose_paste.ts), on top of those of Turndown, the library it uses. [text] is the same without formatting.
 */
internal fun RealmState.markdownFromHtml(html: String, text: String, realmUrl: String): String {
    val body = Jsoup.parse(html, realmUrl.trimEnd('/') + "/").body()
    // Code editors copy it so.
    if (body.childNodeSize() == 1 && body.children().firstOrNull()?.let { PRE_STYLE.containsMatchIn(it.attr("style")) } == true) {
        return codeMarkdown(text, language = "")
    }
    val first = body.children().firstOrNull()
    if (first != null && first.childNodeSize() > 0 && first.normalName() !in KEPT_ALONE && body.select(MENTIONS).isEmpty()) {
        // What's all in one element, such as a heading, comes without its look.
        body.wrappedTexts().singleOrNull()?.let { return LINE_BREAKS.replace(it, " ") }
    }
    collapseSpaces(body)
    val markdown = HtmlConverter(this).convert(body).trimStart('\t', '\r', '\n').trimEnd()
    return LIST_GAPS.replace(markdown) { "\n" + it.groupValues[1] + " " }
}

private val PRE_STYLE = Regex("""(?i)white-space\s*:\s*pre\s*(;|$)""")
private val KEPT_ALONE = setOf("pre", "ul", "ol", "a", "code", "time")
private const val MENTIONS = ".user-mention, .user-group-mention, .topic-mention"
private val LINE_BREAKS = Regex("""\s*\n\s*""")
private val LIST_GAPS = Regex("""\n+([*+-])[ \t]+""")

/** The first two texts that have any. */
private fun Element.wrappedTexts(): List<String> {
    val texts = ArrayList<String>()
    fun visit(node: Node) {
        if (texts.size == 2) return
        if (node is TextNode) node.wholeText.takeIf { it.isNotBlank() }?.let(texts::add)
        node.childNodes().forEach(::visit)
    }
    visit(this)
    return texts
}

private val BLOCKS = setOf(
    "address", "article", "aside", "audio", "blockquote", "body", "canvas", "center", "dd", "dir", "div", "dl", "dt", "fieldset",
    "figcaption", "figure", "footer", "form", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "html",
    "isindex", "li", "main", "menu", "nav", "noframes", "noscript", "ol", "output", "p", "pre", "section", "table", "tbody", "td", "tfoot",
    "th", "thead", "tr", "ul",
)
private val VOIDS = setOf(
    "area", "base", "br", "col", "command", "embed", "hr", "img", "input", "keygen", "link", "meta", "param", "source", "track", "wbr",
)

/** Elements that mean something even when there's no text in them. */
private val KEPT_BLANK = setOf("a", "table", "thead", "tbody", "tfoot", "th", "td", "iframe", "script", "audio", "video")

private val Element.isBlockElement get() = normalName() in BLOCKS

/** Leaves the spaces that would show (Turndown's collapse-whitespace.js). */
private fun collapseSpaces(root: Element) {
    var last: TextNode? = null
    var keepsNext = false

    fun edge(element: Element) {
        if (element.isBlockElement || element.normalName() == "br") {
            last?.let { it.text(it.wholeText.removeSuffix(" ")) }
            last = null
            keepsNext = false
        } else if (element.normalName() in VOIDS || element.normalName() == "pre") {
            last = null
            keepsNext = true
        } else if (last != null) {
            keepsNext = false
        }
    }

    fun visit(node: Node) {
        when (node) {
            is TextNode -> {
                var text = SPACES.replace(node.wholeText, " ")
                val before = last
                if ((before == null || before.wholeText.endsWith(' ')) && !keepsNext) text = text.removePrefix(" ")
                node.text(text)
                if (text.isNotEmpty()) last = node
            }

            is Element -> {
                edge(node)
                if (node.normalName() != "pre") {
                    node.childNodes().toList().forEach(::visit)
                    if (node.childNodeSize() > 0) edge(node)
                }
            }

            else -> node.remove()
        }
    }
    root.childNodes().toList().forEach(::visit)
    last?.let { it.text(it.wholeText.removeSuffix(" ")) }
}

private val SPACES = Regex("""[ \r\n\t]+""")

private class HtmlConverter(private val realm: RealmState) {
    /** The parents of formulas that are written already. */
    private val written = HashSet<Element>()

    fun convert(parent: Element): String = parent.childNodes().fold("") { output, node ->
        join(
            output,
            when (node) {
                is TextNode -> node.wholeText
                is Element -> element(node)
                else -> ""
            },
        )
    }

    /** With as many new lines between them as the one with more has, but two at most. */
    private fun join(first: String, second: String): String {
        val before = first.trimEnd('\n')
        val after = second.trimStart('\n')
        val lines = maxOf(first.length - before.length, second.length - after.length).coerceAtMost(2)
        return before + "\n".repeat(lines) + after
    }

    private fun element(element: Element): String {
        val content = convert(element)
        if (element.isBlockElement) return markdown(element, content)
        // The spaces at its edges go outside of its marks.
        val text = element.wholeText()
        var before = text.takeWhile { it.isWhitespace() }
        var after = if (text.isBlank()) "" else text.takeLastWhile { it.isWhitespace() }
        if (before.isNotEmpty() && endsWithSpace(element.previousSibling())) before = before.trimStart(' ', '\t', '\r', '\n')
        if (after.isNotEmpty() && startsWithSpace(element.nextSibling())) after = after.trimEnd(' ', '\t', '\r', '\n')
        val inner = if (before.isEmpty() && after.isEmpty()) content else content.trim()
        return before + markdown(element, inner) + after
    }

    private fun endsWithSpace(node: Node?) = textBeside(node)?.endsWith(' ') == true
    private fun startsWithSpace(node: Node?) = textBeside(node)?.startsWith(' ') == true
    private fun textBeside(node: Node?) = when (node) {
        is TextNode -> node.wholeText
        is Element -> if (node.isBlockElement) null else node.wholeText()
        else -> null
    }

    private fun isBlank(element: Element) =
        element.normalName().let { it !in VOIDS && it !in KEPT_BLANK } && element.wholeText().isBlank() &&
            element.allElements.none { it !== element && it.normalName().let { name -> name in VOIDS || name in KEPT_BLANK } }

    private fun markdown(element: Element, content: String): String {
        val name = element.normalName()
        if (isBlank(element)) return if (element.isBlockElement) "\n\n" else ""
        return when {
            name == "p" && element.attr("data-message-header-paragraph") == "true" -> "\n\n$content\n"

            name == "div" && !element.isImagePreview() -> "\n$content\n"

            name == "pre" && element.codeIn() != null -> code(element)

            name == "img" -> image(element)

            // The link to the picture is there too, or the picture alone wouldn't have been copied.
            element.isImagePreview() -> ""

            element.hasClass("katex-mathml") || element.hasClass("katex-html") ->
                if (element.parent()?.parent()?.hasClass("katex-display") == true) content else inlineMath(element, content)

            element.hasClass("katex-display") && element.parent()?.hasClass("katex-display") != true -> mathBlock(element, content)

            name == "li" -> listItem(element, content)

            name == "a" -> link(element, content)

            element.isTime() -> "<time:${element.attr("datetime").ifEmpty { element.attr("data-datetime") }}>"

            name in setOf("del", "s", "strike") -> "~~$content~~"

            name == "style" || name == "script" || name == "title" -> ""

            name == "span" && element.`is`(MENTIONS) -> mention(element)

            name == "br" -> "\n"

            name.length == 2 && name[0] == 'h' && name[1] in '1'..'6' -> "\n\n" + "#".repeat(name[1].digitToInt()) + " $content\n\n"

            name == "hr" -> "\n\n* * *\n\n"

            name == "blockquote" -> "\n\n" + content.trim('\n').lineSequence().joinToString("\n") { "> $it" } + "\n\n"

            name == "ul" || name == "ol" ->
                if (element.parent()?.normalName() == "li" && element.nextElementSibling() == null) "\n$content" else "\n\n$content\n\n"

            name == "em" || name == "i" -> if (content.isBlank()) "" else "*$content*"

            name == "strong" || name == "b" -> if (content.isBlank()) "" else "**$content**"

            name == "code" && !(element.parent()?.normalName() == "pre" && element.siblingNodes().isEmpty()) ->
                inlineCode(content.replace(Regex("\r?\n|\r"), " "))

            element.isBlockElement -> "\n\n$content\n\n"

            else -> content
        }
    }

    private fun Element.isImagePreview() = (hasClass("message_inline_image") || hasClass("message-media-preview-image")) &&
        firstChild()?.nodeName() == "a"

    private fun Element.isTime() = (normalName() == "time" && hasAttr("datetime") && selectFirst(".timestamp-content-wrapper") != null) ||
        (hasAttr("data-datetime") && closest("time") == null)

    /** The only thing in a block of code, if that's what it is. */
    private fun Element.codeIn(): Element? = childNodes().singleOrNull { node ->
        when (node) {
            is TextNode -> node.wholeText.isNotBlank()
            is Element -> node.wholeText().isNotBlank()
            else -> false
        }
    }.let { it as? Element }?.takeIf { it.normalName() == "code" }

    private fun code(pre: Element): String {
        val code = checkNotNull(pre.codeIn())
        val language = if (pre.parent()?.hasClass("zulip-code-block") == true) {
            pre.closest(".codehilite")?.attr("data-code-language").orEmpty()
        } else {
            LANGUAGE.find(code.className())?.groupValues?.get(1).orEmpty()
        }
        return codeMarkdown(code.wholeText(), language)
    }

    private fun image(image: Element): String {
        val alt = image.attr("alt")
        if (image.hasClass("emoji") && image.hasAttr("alt")) return alt
        val source = image.attr("data-original-src").ifEmpty { image.attr("src") }
        if (source.isEmpty()) return alt
        val label = if (image.hasClass("inline-image")) alt else image.attr("title").replace(Regex("""(\n+\s*)+"""), "\n")
        return "![$label]($source)"
    }

    private fun inlineMath(element: Element, content: String): String =
        if (element.hasClass("katex-html")) "" else "$$" + (element.selectFirst(FORMULA)?.wholeText()?.trim() ?: content) + "$$"

    /** Every formula beside it goes into the same block, with an empty line between them. */
    private fun mathBlock(element: Element, content: String): String {
        val parent = element.parent() ?: return content
        if (!written.add(parent)) return ""
        val block = StringBuilder("```math\n")
        var isAfterEmpty = false
        for (child in parent.children()) {
            val formula = child.selectFirst(".katex-mathml $FORMULA")?.wholeText()?.trim().orEmpty()
                // The first one can lack its source, when what was copied starts with it.
                .ifEmpty { content.takeIf { child.hasClass("katex-display") && child.selectFirst("math")?.wholeText() != "" }.orEmpty() }
            block.append(formula)
            // Empty ones are the new lines there were between others.
            block.append(if (formula.isNotEmpty() || isAfterEmpty) "\n\n" else "\n\n\n")
            isAfterEmpty = formula.isEmpty()
        }
        return block.dropLast(1).toString() + "```"
    }

    private fun listItem(item: Element, content: String): String {
        val inner = content.trimStart('\n').replace(Regex("\n+$"), "\n").replace("\n", "\n  ")
        val list = item.parent()
        val mark = if (list?.normalName() == "ol") {
            "${(list.attr("start").toIntOrNull() ?: 1) + list.children().indexOf(item)}. "
        } else {
            "* "
        }
        return mark + inner + if (item.nextSibling() != null && !inner.endsWith("\n")) "\n" else ""
    }

    private fun link(link: Element, content: String): String {
        val url = link.absUrl("href").ifEmpty { link.attr("href") }
        return when {
            url.isEmpty() || url == content || url == "$content/" -> content
            link.childNodeSize() == 1 && link.firstChild()?.nodeName() == "img" -> content
            realm.linkifiers.withoutAddresses(url) == content.trim() -> content
            else -> "[$content]($url)"
        }
    }

    private fun mention(mention: Element): String {
        val isGroup = mention.hasClass("user-group-mention")
        val marks = if (isGroup) "*" else "**"
        val start = (if (mention.hasClass("silent")) "@_" else "@") + marks
        val userId = mention.attr("data-user-id").toIntOrNull()
        if (userId != null && mention.hasClass("user-mention") && !mention.hasClass("channel-wildcard-mention")) {
            // By the ID, as what it says may have more than the name.
            return start + realm.users[userId]?.name.orEmpty() + "|$userId" + marks
        }
        val group = mention.attr("data-user-group-id").toIntOrNull()?.takeIf { isGroup }?.let { realm.userGroups[it] }
        return start + (group?.name ?: mention.wholeText().trim().removePrefix("@")) + marks
    }

    private companion object {
        val LANGUAGE = Regex("""language-(\S+)""")
        const val FORMULA = """annotation[encoding="application/x-tex"]"""
    }
}

/** [code] in a line if it has only one and no [language], or as a block, in more backquotes than it has itself. */
private fun codeMarkdown(code: String, language: String): String {
    if ('\n' !in code) return inlineCode(code)
    val longest = Regex("(?m)^`{3,}").findAll(code).maxOfOrNull { it.value.length } ?: 2
    val fence = "`".repeat(longest + 1)
    return "\n\n$fence$language\n${code.removeSuffix("\n")}\n$fence\n\n"
}

internal fun inlineCode(code: String): String {
    if (code.isEmpty()) return ""
    val space = if (Regex("^`|^ .*?[^ ].* $|`$").containsMatchIn(code)) " " else ""
    val used = Regex("`+").findAll(code).mapTo(HashSet()) { it.value.length }
    val marks = "`".repeat(generateSequence(1) { it + 1 }.first { it !in used })
    return marks + space + code + space + marks
}
