package dev.ondt.zulix.core.content

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.emojiText
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Parses the HTML the server renders messages to.
 * Format: https://zulip.com/api/message-formatting. Unknown markup degrades to its text.
 */
fun parseMessageContent(html: String): MessageContent = parseMessageContent(html, Jsoup.parseBodyFragment(html))

internal fun parseMessageContent(html: String, document: Document): MessageContent {
    // Kept as written, for math's KaTeX HTML.
    document.outputSettings().prettyPrint(false)
    val body = document.body()
    val blocks = parseBlocks(body.childNodes())
    return MessageContent(
        if (EQUATION_NUMBER in html) numberEquations(blocks) else blocks,
        isOnlyEmoji = isOnlyEmoji(body),
        isRtl = isRtl(body.text()),
    )
}

/**
 * Whether a message has link previews one can hide (message_parser.ts message_has_link_preview):
 * websites and other sites' videos. Not image previews, which may be all that shows of a link.
 */
internal fun hasLinkPreview(html: String): Boolean =
    LINK_PREVIEWS.any { it in html } && Jsoup.parseBodyFragment(html).selectFirst(LINK_PREVIEWS.joinToString { ".$it" }) != null

private val LINK_PREVIEWS = listOf("message_embed", "youtube-video", "embed-video", "vimeo-video")

/**
 * The web app's direction for a message (rendered_markdown.ts update_elements, rtl.ts get_direction):
 * right to left when the first strongly directional character of its text, outside isolates, is
 * right to left (Hebrew, Arabic and the like).
 */
internal fun isRtl(text: String): Boolean {
    var isolates = 0
    var index = 0
    while (index < text.length) {
        val char = text.codePointAt(index)
        index += Character.charCount(char)
        when (char) {
            0x2066, 0x2067, 0x2068 -> isolates++

            0x2069 -> if (isolates > 0) isolates--

            else -> if (isolates == 0) {
                when (Character.getDirectionality(char)) {
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
                }
            }
        }
    }
    return false
}

/**
 * The web app's rule for a message of only emoji (postprocess_content.ts process_emoji_only_message):
 * one paragraph and nothing else, holding only emoji and whitespace, however many emoji.
 */
private fun isOnlyEmoji(body: Element): Boolean {
    val paragraph = body.children().singleOrNull()?.takeIf { it.normalName() == "p" } ?: return false
    return paragraph.childNodes().all { node ->
        when (node) {
            is TextNode -> node.isBlank
            is Element -> node.hasClass("emoji")
            else -> true
        }
    } && paragraph.children().isNotEmpty()
}

private val INLINE_TAGS = setOf("a", "span", "strong", "b", "em", "i", "del", "s", "code", "br", "time", "img", "sub", "sup", "u")

private fun parseBlocks(nodes: List<Node>): List<Block> {
    val blocks = mutableListOf<Block>()
    val loose = mutableListOf<Node>() // inline content directly inside a list item, quote or body

    fun add(block: Block) {
        val last = blocks.lastOrNull()
        if (block is Block.Images && last is Block.Images) {
            blocks[blocks.lastIndex] = Block.Images(last.images + block.images, last.textBefore, block.textAfter)
        } else {
            blocks += block
        }
    }

    fun flush() {
        if (loose.isNotEmpty()) parseParagraph(loose, isParagraph = false, Block::Paragraph).forEach(::add)
        loose.clear()
    }

    for (node in nodes) {
        when (node) {
            is TextNode -> if (!node.isBlank || loose.isNotEmpty()) loose.add(node)

            is Element -> {
                if (node.normalName() in INLINE_TAGS) {
                    loose.add(node)
                } else {
                    flush()
                    parseBlock(node).forEach(::add)
                }
            }

            else -> Unit
        }
    }
    flush()
    return blocks
}

internal fun parseBlock(element: Element): List<Block> = when (element.normalName()) {
    "p" -> parseParagraph(element.childNodes(), isParagraph = true, Block::Paragraph)

    "h1", "h2", "h3", "h4", "h5", "h6" -> {
        val level = element.normalName().drop(1).toInt()
        parseParagraph(element.childNodes(), isParagraph = false) { Block.Heading(level, it) }
    }

    "ul" -> listOf(Block.ItemList(start = null, parseItems(element), isLoose(element)))

    "ol" -> listOf(Block.ItemList(start = element.attr("start").toIntOrNull() ?: 1, parseItems(element), isLoose(element)))

    "blockquote" -> listOf(Block.Quote(parseBlocks(element.childNodes())))

    "hr" -> listOf(Block.Rule)

    "table" -> listOf(parseTable(element))

    "pre" -> listOf(Block.Code(language = null, parseCode(element)))

    "audio" -> listOf(Block.Media(element.attr("src"), element.attr("title")))

    "div" -> when {
        element.hasClass("codehilite") -> listOf(
            Block.Code(
                language = element.attr("data-code-language").ifEmpty { null },
                tokens = parseCode(element),
            ),
        )

        element.hasClass("spoiler-block") -> listOf(
            Block.Spoiler(
                header = element.child("spoiler-header")?.let { parseBlocks(it.childNodes()) }.orEmpty(),
                content = element.child("spoiler-content")?.let { parseBlocks(it.childNodes()) }.orEmpty(),
            ),
        )

        element.hasChanges() && element.classNames().any { it.startsWith("message_") } -> parseChangedPreview(element)

        element.hasClass("message_inline_video") -> listOfNotNull(parseVideo(element)?.let { Block.Images(listOf(it)) })

        element.hasClass("message_inline_image") || element.hasClass("message_inline_ref") ->
            listOfNotNull(parseImagePreview(element)?.let { Block.Images(listOf(it)) })

        element.hasClass("twitter-tweet") -> listOf(parseTweet(element))

        element.hasClass("message_embed") -> listOfNotNull(parseEmbed(element))

        else -> parseBlocks(element.childNodes())
    }

    else -> parseBlocks(element.childNodes())
}

private fun Element.child(className: String) = children().firstOrNull { it.hasClass(className) }

private fun parseItems(list: Element): List<List<Block>> =
    list.children().filter { it.normalName() == "li" }.map { parseBlocks(it.childNodes()) }

private fun isLoose(list: Element): Boolean =
    list.children().any { item -> item.normalName() == "li" && item.children().any { it.normalName() == "p" } }

private fun parseCode(element: Element): List<CodeToken> {
    if (element.hasChanges()) return parseChangedCode(element)
    val root = element.selectFirst("code") ?: element
    val tokens = if (root.hasMatches()) {
        parseChangedCode(root)
    } else {
        root.childNodes().mapNotNull { node ->
            when (node) {
                is TextNode -> CodeToken(node.wholeText, null)
                is Element -> CodeToken(node.wholeText(), node.className().ifEmpty { null })
                else -> null
            }
        }.filter { it.text.isNotEmpty() }
    }
    // The server always ends code with one newline that isn't part of it.
    val last = tokens.lastOrNull() ?: return tokens
    val trimmed = last.copy(text = last.text.removeSuffix("\n"))
    return tokens.dropLast(1) + listOfNotNull(trimmed.takeIf { it.text.isNotEmpty() })
}

private fun parseTable(table: Element): Block.Table {
    // In a history, there may be a span between the cells too.
    fun cells(row: Element) = row.children().filter { it.normalName() == "td" || it.normalName() == "th" }.map { cell ->
        val style = cell.attr("style") + cell.attr("align")
        val alignment = when {
            "center" in style -> Block.Alignment.CENTER
            "right" in style -> Block.Alignment.END
            else -> Block.Alignment.START
        }
        Block.Cell(parseInlines(cell.childNodes()), alignment)
    }
    return Block.Table(
        header = table.selectFirst("thead tr")?.let(::cells).orEmpty(),
        rows = table.select("tbody tr").map(::cells),
    )
}

private fun parseImage(img: Element, link: String?, title: String, kind: MediaKind = MediaKind.IMAGE, dataId: String? = null): Image {
    val size = img.attr("data-original-dimensions").split('x').mapNotNull { it.toIntOrNull() }
    var src = img.attr("src")
    // As the web app does (postprocess_content.ts): older messages have YouTube's 120x90 picture,
    // newer ones its sharper 320x180 one.
    if (kind == MediaKind.YOUTUBE) src = src.replace(YOUTUBE_SMALL, "/mqdefault.jpg")
    val original = link ?: img.attr("data-original-src").ifEmpty { img.attr("src") }
    val isLoading = img.hasClass(LOADING)
    // As lightbox.ts picks the picture: the server's WebP copy of an original that browsers can't
    // show, the original of an upload, and another site's image through the server's image proxy,
    // as the src has it.
    val preview = if (isLoading) "" else src
    val transcoded = img.attr("data-transcoded-image").ifEmpty { null }?.takeIf { preview.isNotEmpty() }
    val viewerUrl = img.attr("data-src-fullsize").ifEmpty { null }
        ?: transcoded?.let { preview.substringBeforeLast('/') + "/" + it }
        ?: if (original.startsWith("/user_uploads/") || preview.isEmpty()) original else preview
    return Image(
        thumbnailUrl = src,
        originalUrl = original,
        title = title,
        width = size.getOrNull(0)?.takeIf { size.size == 2 && it > 0 },
        height = size.getOrNull(1)?.takeIf { size.size == 2 && it > 0 },
        isLoading = isLoading,
        kind = kind,
        isAnimated = img.attr("data-animated") == "true",
        youTubeId = if (kind == MediaKind.YOUTUBE) youTubeVideoId(src, dataId) else null,
        viewerUrl = viewerUrl,
        isTranscoded = transcoded != null && img.attr("data-src-fullsize").isEmpty(),
        originalContentType = img.attr("data-original-content-type").ifEmpty { null },
    )
}

private val YOUTUBE_SMALL = Regex("/default\\.jpg$")

/**
 * The server's previews: an image, a YouTube video (with the video's ID in data-id), or a video
 * another site described through oEmbed (embed-video; vimeo-video in old messages).
 */
private fun parseImagePreview(element: Element): Image? {
    val img = element.selectFirst("img") ?: return null
    val link = element.selectFirst("a")
    val kind = when {
        element.hasClass("youtube-video") -> MediaKind.YOUTUBE
        element.hasClass("embed-video") || element.hasClass("vimeo-video") -> MediaKind.EMBED_VIDEO
        else -> MediaKind.IMAGE
    }
    return parseImage(
        img,
        link?.attr("href")?.ifEmpty { null },
        link?.attr("title").orEmpty(),
        kind,
        dataId = link?.attr("data-id")?.ifEmpty { null },
    )
}

/** An uploaded or linked video file. The preview shows the video from its src; a tap opens the link. */
private fun parseVideo(element: Element): Image? {
    val link = element.selectFirst("a")
    val video = element.selectFirst("video")
    val href = link?.attr("href")?.ifEmpty { null }
    val src = video?.attr("src")?.ifEmpty { null } ?: href ?: return null
    return Image(
        thumbnailUrl = src,
        originalUrl = href ?: src,
        title = link?.attr("title").orEmpty().ifEmpty { fileName(href ?: src).orEmpty() },
        width = null,
        height = null,
        isLoading = false,
        kind = MediaKind.VIDEO,
    )
}

private fun fileName(url: String) = url.substringBefore('?').substringAfterLast('/').takeIf { '.' in it }

private val CSS_URL = Regex("""url\(["']?(.*?)["']?\)""")

/** The class around it, inline-preview-twitter, has no look of its own (rendered_markdown.css .twitter-tweet). */
private fun parseTweet(element: Element): Block {
    val avatar = element.selectFirst("img.twitter-avatar")
    return Block.Tweet(
        url = avatar?.closest("a")?.attr("href").orEmpty(),
        avatarUrl = avatar?.attr("src")?.takeUnless(::isAtTwitter),
        text = parseInlines(element.selectFirst("p")?.childNodes().orEmpty()),
        author = element.children().firstOrNull { it.normalName() == "span" }?.text().orEmpty(),
        pictures = element.select(".twitter-image img").mapNotNull { img ->
            val url = img.attr("src")
            Block.Tweet.Picture(img.closest("a")?.attr("href") ?: url, url).takeUnless { isAtTwitter(url) }
        },
    )
}

private fun isAtTwitter(url: String): Boolean {
    val host = url.substringAfter("//", "").substringBefore('/').substringBefore(':').lowercase()
    return (host.isEmpty() && !url.startsWith("/")) || TWITTER_HOSTS.any { host == it || host.endsWith(".$it") }
}

private val TWITTER_HOSTS = listOf("twimg.com", "twitter.com", "x.com", "t.co")

private fun parseEmbed(element: Element): Block? {
    val link = element.selectFirst(".message_embed_title a, a") ?: return null
    return Block.LinkPreview(
        url = link.attr("href"),
        title = element.selectFirst(".message_embed_title")?.text().orEmpty(),
        description = element.selectFirst(".message_embed_description")?.text().orEmpty(),
        imageUrl = element.selectFirst(".message_embed_image")?.attr("style")
            ?.let { CSS_URL.find(it)?.groupValues?.get(1) },
    )
}

/**
 * Splits out display math, audio and galleries, which are blocks here but sit inside paragraphs in
 * the HTML. As in the web app (postprocess_content.ts), an uploaded image ([isParagraph] only)
 * makes a gallery when it has a paragraph to itself or a line break on either side; one that runs
 * on with the text stays in the line.
 */
private fun parseParagraph(nodes: List<Node>, isParagraph: Boolean, makeBlock: (List<Inline>) -> Block): List<Block> {
    val blocks = mutableListOf<Block>()
    val run = mutableListOf<Node>()
    fun flush() {
        // The line break that ended the line before a gallery or math goes with it.
        val inlines = parseInlines(run).let { if (blocks.isEmpty()) it else it.dropWhile { inline -> inline == Inline.LineBreak } }
        if (inlines.isNotEmpty()) blocks += makeBlock(inlines)
        run.clear()
    }
    for (node in nodes) {
        val standalone = (node as? Element)?.let { element ->
            when {
                element.hasClass("katex-display") -> Block.MathBlock(element.tex(), element.katexHtml())

                element.hasClass("inline-image") && isParagraph && !element.isRunInlineWithText() ->
                    Block.Images(listOf(parseImage(element, link = null, title = element.attr("alt"))))

                element.normalName() == "audio" -> parseBlock(element).single()

                else -> null
            }
        }
        if (standalone == null) {
            run += node
        } else {
            flush()
            val last = blocks.lastOrNull()
            if (standalone is Block.Images && last is Block.Images) {
                blocks[blocks.lastIndex] = Block.Images(last.images + standalone.images)
            } else {
                blocks += standalone
            }
        }
    }
    flush()
    return blocks.mapIndexed { index, block ->
        if (block !is Block.Images) {
            block
        } else {
            block.copy(
                textBefore = blocks.getOrNull(index - 1) is Block.Paragraph,
                textAfter = blocks.getOrNull(index + 1) is Block.Paragraph,
            )
        }
    }
}

/** The web app's is_media_run_inline_with_text: something other than a line break right before or after. */
private fun Element.isRunInlineWithText(): Boolean {
    val before = previousSibling()
    val after = nextSibling()
    if (before == null && after == null) return false
    fun Node?.isBreak() = (this is TextNode && wholeText == "\n") || (this is Element && normalName() == "br")
    return !before.isBreak() && !after.isBreak()
}

private fun Element.tex() = selectFirst("annotation[encoding=application/x-tex]")?.wholeText()?.trim() ?: text()

private fun Element.katexHtml() = selectFirst(".katex-html")?.outerHtml()

private fun parseInlines(nodes: List<Node>): List<Inline> {
    val inlines = nodes.flatMap(::parseInline)
    // Like a browser: whitespace collapses, and disappears at the edges and around line breaks.
    val result = mutableListOf<Inline>()
    for (inline in inlines) {
        if (inline is Inline.Text) {
            val atStart = result.isEmpty() || result.last() == Inline.LineBreak
            val text = inline.text.replace(BREAKING_WHITESPACE, " ").let { if (atStart) it.trimStart(' ') else it }
            if (text.isEmpty()) continue
            val last = result.lastOrNull()
            if (last is Inline.Text) result[result.lastIndex] = Inline.Text(last.text + text) else result += Inline.Text(text)
        } else {
            if (inline == Inline.LineBreak) result.trimEndOfLine()
            result += inline
        }
    }
    result.trimEndOfLine()
    while (result.lastOrNull() == Inline.LineBreak) result.removeLast()
    return result
}

private val BREAKING_WHITESPACE = Regex("[ \\t\\r\\n]+")

private fun MutableList<Inline>.trimEndOfLine() {
    val last = lastOrNull() as? Inline.Text ?: return
    val text = last.text.trimEnd(' ')
    if (text.isEmpty()) removeLast() else this[lastIndex] = Inline.Text(text)
}

internal fun parseInline(node: Node): List<Inline> {
    if (node is TextNode) return listOf(Inline.Text(node.wholeText))
    val element = node as? Element ?: return emptyList()
    if (element.hasChanges() || element.hasMatches()) parseChangedInline(element)?.let { return it }
    fun children() = parseNested(element.childNodes())
    return when (element.normalName()) {
        "strong", "b" -> listOf(Inline.Styled(Inline.Style.BOLD, children()))

        "em", "i" -> listOf(Inline.Styled(Inline.Style.ITALIC, children()))

        "del", "s" -> listOf(Inline.Styled(Inline.Style.STRIKETHROUGH, children()))

        "code" -> listOf(Inline.Code(element.wholeText()))

        "br" -> listOf(Inline.LineBreak)

        "a" -> listOf(Inline.Link(element.attr("href"), children(), channelLink(element)))

        "time" -> listOf(parseTime(element))

        "img" -> if (element.hasClass("emoji")) {
            listOf(Inline.CustomEmoji(element.attr("src"), element.attr("alt").trim(':')))
        } else if (element.hasClass("inline-image")) {
            listOf(Inline.Picture(parseImage(element, link = null, title = element.attr("alt"))))
        } else {
            val url = element.attr("data-original-src").ifEmpty { element.attr("src") }
            listOf(Inline.Link(url, listOf(Inline.Text(element.attr("alt").ifEmpty { "image" }))))
        }

        "span" -> parseSpan(element) ?: children()

        else -> children()
    }
}

/** Keeps spaces at the edges, which matter next to the surrounding text. */
internal fun parseNested(nodes: List<Node>): List<Inline> = nodes.flatMap(::parseInline).map {
    if (it is Inline.Text) Inline.Text(it.text.replace(BREAKING_WHITESPACE, " ")) else it
}

/**
 * As the web app's rendered_markdown.ts finds them: a.stream by its data-stream-id, and
 * a.stream-topic and a.message-link by the channel and topic in the link
 * (hash_util.decode_stream_topic_from_url).
 */
private fun channelLink(element: Element): Inline.ChannelLink? {
    val classes = element.classNames()
    if ("stream" in classes) {
        return element.attr("data-stream-id").toIntOrNull()?.let { Inline.ChannelLink(it, topic = null) }
    }
    val isMessage = "message-link" in classes
    if (!isMessage && "stream-topic" !in classes) return null
    val link = parseInternalLink(element.attr("href"), realmUrl = "", selfUserId = 0) ?: return null
    val topic = ((link.narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic) ?: return null
    return Inline.ChannelLink(topic.channelId, topic.topic, isMessage)
}

private fun parseTime(element: Element): Inline = try {
    Inline.Time(OffsetDateTime.parse(element.attr("datetime")).toInstant())
} catch (e: DateTimeParseException) {
    Inline.Text(element.text())
}

private fun parseSpan(element: Element): List<Inline>? {
    val classes = element.classNames()
    return when {
        "katex" in classes || "katex-display" in classes -> listOf(Inline.Math(element.tex(), element.katexHtml()))

        // As the web app shows it: the text the server put there, in grey.
        "tex-error" in classes -> listOf(Inline.Math(element.wholeText(), isError = true))

        "emoji" in classes -> listOf(parseEmoji(element, classes))

        "user-mention" in classes || "user-group-mention" in classes || "topic-mention" in classes ->
            listOf(parseMention(element, classes))

        else -> null
    }
}

private fun parseEmoji(element: Element, classes: Set<String>): Inline {
    val code = classes.firstOrNull { it.startsWith("emoji-") }?.removePrefix("emoji-")
    val text = code?.let(::emojiText) ?: return Inline.Text(element.text())
    return Inline.Emoji(text, element.attr("title").ifEmpty { element.text().trim(':') }, code)
}

private fun parseMention(element: Element, classes: Set<String>): Inline.Mention {
    val userId = element.attr("data-user-id")
    val kind = when {
        "user-group-mention" in classes -> Inline.MentionKind.GROUP

        "topic-mention" in classes || "channel-wildcard-mention" in classes || userId == "*" ||
            element.attr("data-user-email") == "*" -> Inline.MentionKind.WILDCARD

        else -> Inline.MentionKind.USER
    }
    return Inline.Mention(
        element.text(),
        userId.toIntOrNull(),
        kind,
        isSilent = "silent" in classes,
        groupId = if (kind == Inline.MentionKind.GROUP) element.attr("data-user-group-id").toIntOrNull() else null,
        isTopicWildcard = "topic-mention" in classes,
    )
}

/** The uploads whose small pictures the server hadn't made yet when it wrote [html], each by its path, `/user_uploads/…`. */
fun unfinishedPictures(html: String): List<String> {
    if (LOADING !in html) return emptyList()
    return Jsoup.parseBodyFragment(html).select("img.$LOADING").map { img ->
        img.closest("a")?.attr("href").orEmpty().ifEmpty { img.attr("data-original-src") }
    }.filter { it.startsWith("/user_uploads/") }.distinct()
}

private const val LOADING = "image-loading-placeholder"
