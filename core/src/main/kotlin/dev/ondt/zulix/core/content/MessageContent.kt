package dev.ondt.zulix.core.content

import java.time.Instant

/**
 * A message's rendered HTML as a tree that native UI can draw. [isOnlyEmoji] marks a message of
 * one paragraph of only emoji, which the web app draws twice as large. [isRtl] marks one the web
 * app lays out right to left, by its first strongly directional character.
 */
data class MessageContent(val blocks: List<Block>, val isOnlyEmoji: Boolean = false, val isRtl: Boolean = false) {
    /** A short plain version, for previews and copying. */
    val plainText: String by lazy { blocks.joinToString("\n") { it.plainText() }.trim() }

    /** [plainText] on one line, with commas in lists and tables, and emoji left as emoji so a preview can draw them like the message does. */
    val preview: List<Inline> by lazy {
        val pieces = oneLine(blocks) { it.preview() }
        // Join neighbouring text, so trimming the ends works on whole runs.
        val joined = pieces.fold(mutableListOf<Inline>()) { out, piece ->
            val last = out.lastOrNull()
            if (piece is Inline.Text && last is Inline.Text) out[out.lastIndex] = Inline.Text(last.text + piece.text) else out += piece
            out
        }
        joined.mapIndexedNotNull { index, piece ->
            if (piece !is Inline.Text) return@mapIndexedNotNull piece
            var text = piece.text.replace('\n', ' ')
            if (index == 0) text = text.trimStart()
            if (index == joined.lastIndex) text = text.trimEnd()
            Inline.Text(text).takeIf { text.isNotEmpty() }
        }
    }
}

/**
 * Without the previews "Hide link previews" hides (rendered_markdown.css .hide-link-previews):
 * websites and other sites' videos. Pictures and video files stay, linked or uploaded: such a
 * preview may be all there is of the message.
 */
fun MessageContent.withoutLinkPreviews(): MessageContent = copy(blocks = blocks.withoutLinkPreviews())

private fun List<Block>.withoutLinkPreviews(): List<Block> = mapNotNull { block ->
    when (block) {
        is Block.LinkPreview -> null

        is Block.Images -> {
            val left = block.images.filter { it.kind != MediaKind.YOUTUBE && it.kind != MediaKind.EMBED_VIDEO }
            if (left.isEmpty()) null else block.copy(images = left)
        }

        is Block.Quote -> block.copy(blocks = block.blocks.withoutLinkPreviews())

        is Block.ItemList -> block.copy(items = block.items.map { it.withoutLinkPreviews() })

        is Block.Spoiler -> block.copy(header = block.header.withoutLinkPreviews(), content = block.content.withoutLinkPreviews())

        else -> block
    }
}

private fun Block.preview(): List<Inline> = when (this) {
    is Block.Paragraph -> inlines.preview()
    is Block.Heading -> inlines.preview()
    is Block.Quote -> listOf(Inline.Text("> ")) + oneLine(blocks) { it.preview() }
    is Block.ItemList -> oneLine { it.preview() }
    is Block.Table -> oneLine { it.preview() }
    else -> listOf(Inline.Text(plainText()))
}

private fun List<Inline>.preview(): List<Inline> = flatMap { inline ->
    when (inline) {
        is Inline.Emoji, is Inline.CustomEmoji -> listOf(inline)
        is Inline.Styled -> inline.children.preview()
        is Inline.Link -> inline.children.preview()
        else -> listOf(Inline.Text(listOf(inline).plainText()))
    }
}

sealed interface Block {
    data class Paragraph(val inlines: List<Inline>) : Block
    data class Heading(val level: Int, val inlines: List<Inline>) : Block
    data class Code(val language: String?, val tokens: List<CodeToken>) : Block {
        val text get() = tokens.joinToString("") { it.text }
    }
    data class Quote(val blocks: List<Block>) : Block

    /**
     * [start] is null for bullet lists. A list is [loose] when the server wrapped its items' text in
     * paragraphs, as it does for items written with blank lines between them; those get more room.
     */
    data class ItemList(val start: Int?, val items: List<List<Block>>, val loose: Boolean = false) : Block
    data class Spoiler(val header: List<Block>, val content: List<Block>) : Block

    /**
     * [katexHtml] is the server's KaTeX layout of it (its .katex-html element), or null if there is none to draw.
     *
     * [firstEquation] is the number of its first automatically numbered equation, if it has any:
     * they count up through the message (see EquationNumbers.kt).
     */
    data class MathBlock(val tex: String, val katexHtml: String? = null, val firstEquation: Int = 1) : Block

    /**
     * A gallery of image and video previews, as the web app groups them (postprocess_content.ts).
     * A gallery the server put inside a paragraph, between lines of its text, has [textBefore] or
     * [textAfter]: the web app gives it half the usual room from that text.
     */
    data class Images(val images: List<Image>, val textBefore: Boolean = false, val textAfter: Boolean = false) : Block

    /** An audio file, which the web app draws as a player. */
    data class Media(val url: String, val title: String) : Block
    data class Table(val header: List<Cell>, val rows: List<List<Cell>>) : Block
    data class LinkPreview(val url: String, val title: String, val description: String, val imageUrl: String?) : Block

    /**
     * The card of a tweet, which servers before Zulip 12 added to a link to one. The [url] is the tweet's. The pictures, [avatarUrl]
     * and those of [pictures], are null where only Twitter has them, as it's not to hear who reads the message.
     */
    data class Tweet(
        val url: String,
        val avatarUrl: String?,
        val text: List<Inline>,
        /** With a dash before it and the name in Twitter behind it, as the server wrote it. */
        val author: String,
        val pictures: List<Picture>,
    ) : Block {
        /** The picture at [imageUrl], which opens [url]. */
        data class Picture(val url: String, val imageUrl: String)
    }
    data object Rule : Block

    data class Cell(val inlines: List<Inline>, val alignment: Alignment)
    enum class Alignment { START, CENTER, END }
}

/**
 * [type] is the Pygments class, such as "k" for a keyword, or null for plain text. In a message's
 * history, [change] says whether an edit put it in or took it out.
 */
data class CodeToken(val text: String, val type: String?, val change: Inline.Style? = null)

/**
 * A preview in a gallery. [thumbnailUrl] is the picture to show; for [MediaKind.VIDEO] it is the
 * video itself, whose first frame is the picture. [originalUrl] is what a tap opens. [width] and
 * [height] are the original's, when the server says.
 */
data class Image(
    val thumbnailUrl: String,
    val originalUrl: String,
    val title: String,
    val width: Int?,
    val height: Int?,
    /** The server is still making the thumbnail. An event will replace this. */
    val isLoading: Boolean,
    val kind: MediaKind = MediaKind.IMAGE,
    /** An uploaded GIF or other moving image; [thumbnailUrl] is then the moving thumbnail. */
    val isAnimated: Boolean = false,
    /**
     * For [MediaKind.YOUTUBE] whose [thumbnailUrl] is YouTube's 320x180 picture (through the
     * server's image proxy or not), the video's ID, for YouTube's larger pictures of it.
     */
    val youTubeId: String? = null,
    /**
     * The picture the media viewer shows, as the web app's lightbox picks it (lightbox.ts): for an
     * upload the original, or the server's WebP copy ([isTranscoded]) of one browsers can't show,
     * such as TIFF or HEIC; for another site's image the copy through the server's image proxy.
     */
    val viewerUrl: String = originalUrl,
    /** [viewerUrl] is the server's WebP copy of an original in [originalContentType]. */
    val isTranscoded: Boolean = false,
    /** The original's type, such as "image/heic", when the server says. */
    val originalContentType: String? = null,
    /** In a message's history, whether an edit put it in or took it out. */
    val change: Inline.Style? = null,
)

enum class MediaKind {
    IMAGE,

    /** An uploaded or linked video file. */
    VIDEO,
    YOUTUBE,

    /** Another site's video the server found with oEmbed, such as Vimeo. */
    EMBED_VIDEO,
    ;

    val isVideo get() = this != IMAGE
}

sealed interface Inline {
    data class Text(val text: String) : Inline
    data class Styled(val style: Style, val children: List<Inline>) : Inline

    /** In a message's history, [changes] are the parts of [text] an edit put in or took out. */
    data class Code(val text: String, val changes: List<Pair<IntRange, Style>> = emptyList()) : Inline

    /** [channel] says where a link the server wrote to a channel, topic or message goes. */
    data class Link(val url: String, val children: List<Inline>, val channel: ChannelLink? = null) : Inline

    /**
     * [userId] is the person's, null for groups and wildcards such as @all; [groupId] is the
     * group's, for a mention of a group. [isTopicWildcard] tells @topic from the wildcards
     * for everyone in the channel.
     */
    data class Mention(
        val text: String,
        val userId: Int?,
        val kind: MentionKind,
        val isSilent: Boolean,
        val groupId: Int? = null,
        val isTopicWildcard: Boolean = false,
    ) : Inline

    /** A standard emoji: [text] is its characters, [code] says which picture to draw for it. */
    data class Emoji(val text: String, val name: String, val code: String) : Inline
    data class CustomEmoji(val imageUrl: String, val name: String) : Inline
    data class Time(val instant: Instant) : Inline

    /**
     * [katexHtml] is the server's KaTeX layout of it (its .katex-html element). When the server
     * couldn't render the TeX, [isError] is set and [tex] is the text it shows instead.
     */
    data class Math(val tex: String, val katexHtml: String? = null, val isError: Boolean = false, val firstEquation: Int = 1) : Inline

    /** An uploaded image written into a line of text, which the web app keeps in the line. */
    data class Picture(val image: Image) : Inline
    data object LineBreak : Inline

    /**
     * A link the server wrote for `#**channel**` ([topic] null), `#**channel>topic**`, or
     * `#**channel>topic@123**` ([isMessage]). [topic] comes from the link, as the web app reads it.
     */
    data class ChannelLink(val channelId: Int, val topic: String?, val isMessage: Boolean = false)

    enum class Style {
        BOLD,
        ITALIC,
        STRIKETHROUGH,

        /** What an edit put in and took out, in a message's history (see parseMessageDiff). */
        INSERTED,
        DELETED,

        /** Words a search looked for (see parseMatchedContent). */
        MATCHED,
    }
    enum class MentionKind { USER, GROUP, WILDCARD }
}

fun Block.plainText(): String = when (this) {
    is Block.Paragraph -> inlines.plainText()

    is Block.Heading -> inlines.plainText()

    is Block.Code -> text.trimEnd()

    is Block.Quote -> blocks.joinToString("\n") { it.plainText() }.prependIndent("> ")

    is Block.ItemList -> items.mapIndexed { index, item ->
        val marker = if (start == null) "• " else "${start + index}. "
        marker + item.joinToString("\n") { it.plainText() }
    }.joinToString("\n")

    is Block.Spoiler -> header.joinToString("\n") { it.plainText() }.ifEmpty { "Spoiler" }

    is Block.MathBlock -> tex

    is Block.Images -> images.joinToString(" ") { it.title.ifEmpty { "[image]" } }

    is Block.Media -> title

    is Block.Table -> (listOf(header) + rows).joinToString("\n") { row ->
        row.joinToString { it.inlines.plainText() }
    }

    is Block.LinkPreview, is Block.Tweet -> ""

    Block.Rule -> "---"
}

fun List<Inline>.plainText(): String = joinToString("") { inline ->
    when (inline) {
        is Inline.Text -> inline.text
        is Inline.Styled -> inline.children.plainText()
        is Inline.Code -> inline.text
        is Inline.Link -> inline.children.plainText()
        is Inline.Mention -> inline.text
        is Inline.Emoji -> inline.text
        is Inline.CustomEmoji -> ":${inline.name}:"
        is Inline.Time -> inline.instant.toString()
        is Inline.Math -> inline.tex
        is Inline.Picture -> inline.image.title.ifEmpty { "[image]" }
        Inline.LineBreak -> "\n"
    }
}
