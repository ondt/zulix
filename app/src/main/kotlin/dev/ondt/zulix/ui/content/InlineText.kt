package dev.ondt.zulix.ui.content

import androidx.annotation.DrawableRes
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.CodeToken
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.parts
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.LocalTapAreas
import dev.ondt.zulix.ui.components.TapAreas
import dev.ondt.zulix.ui.components.TapPress
import dev.ondt.zulix.ui.components.TapSpot
import dev.ondt.zulix.ui.components.checkStyle
import dev.ondt.zulix.ui.components.sharpIconMask
import dev.ondt.zulix.ui.components.tapSpots
import dev.ondt.zulix.ui.theme.CodeColors
import dev.ondt.zulix.ui.theme.MessageFont
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.WebFont
import dev.ondt.zulix.ui.theme.ZulixColors
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageFont
import dev.ondt.zulix.ui.theme.webEm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
fun InlineText(
    inlines: List<Inline>,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    /** What copying puts before it, after another text (see [selectable]). */
    copySeparator: String? = null,
    onLayout: (TextLayoutResult) -> Unit = {},
) {
    val colors = ZulixTheme.colors
    val environment = LocalContentEnvironment.current
    val math = rememberInlineMath(inlines, style)
    val message = LocalMessageContext.current
    val textColor = style.color.takeOrElse { LocalContentColor.current }
    val isSelectable = LocalSelectable.current != null
    val font = style.messageFont
    val written = remember(inlines, colors, environment, math, message, textColor, font, isSelectable) {
        InlineWriter(colors, environment, math, message, textColor, font, isSelectable).write(inlines)
    }
    // In whole pixels, as the text rounds it.
    val emojiSide =
        with(LocalDensity.current) { ceil((style.fontSize.takeIf { it.isSp } ?: 16.sp).toPx() * EmojiImages.EMOJI_EM * font.webEm).toDp() }
    val inlineContent = remember(written, environment, math, font, emojiSide) {
        // As the web app sizes them: a little taller than the line, which they overlap
        // instead of pushing the lines apart, because the text style fixes the line height.
        val emojiSize = (EmojiImages.EMOJI_EM * font.webEm).em
        val emoji = if (environment.showsEmojiAsText) {
            emptyMap()
        } else {
            inlines.emoji().associate { emoji ->
                emoji.key to InlineTextContent(Placeholder(emojiSize, emojiSize, PlaceholderVerticalAlign.TextCenter)) {
                    when (emoji) {
                        is Inline.Emoji -> EmojiImage(
                            environment.emojiUrls(emoji.code),
                            emojiSide,
                            Modifier.fillMaxSize(),
                            fallback = emoji.text,
                        )

                        is Inline.CustomEmoji ->
                            EmojiImage(
                                listOf(environment.absolute(emoji.imageUrl)),
                                emojiSide,
                                Modifier.fillMaxSize(),
                                isCustom = true,
                            )

                        else -> Unit
                    }
                }
            }
        }
        val icons = written.icons.associate { it.key to it.content(font.webEm) }
        emoji + math.inlineContent + icons
    }
    // Images in the line (MediaPreviews.kt) make it taller, which a fixed line height wouldn't allow.
    val pictures = pictureContent(inlines, style)
    val lineStyle = if (pictures.isEmpty()) style else style.copy(lineHeight = TextUnit.Unspecified)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val usual = LocalViewConfiguration.current
    val hasLinks = !isSelectable && written.text.hasLinkAnnotations(0, written.text.length)
    val mentionPress = if (!isSelectable && message.conversation != null && written.mentions.isNotEmpty()) rememberMentionPress() else null
    val opens = hasLinks || mentionPress != null
    val wider = remember(usual, opens) { if (opens) RoomForTaps(usual) { layout } else usual }
    CompositionLocalProvider(LocalViewConfiguration provides wider) {
        Text(
            written.text.selectable(copySeparator, owner = inlines),
            modifier.drawMarks(written, mentionPress) { layout }.takesTaps(written, mentionPress) { layout }
                .then(if (hasLinks || pictures.isNotEmpty()) Modifier.leavesLongPress() else Modifier)
                .then(if (written.held.isNotEmpty()) Modifier.holds { at -> layout?.heldAt(at, written) } else Modifier),
            inlineContent = inlineContent + pictures.mapValues { (_, picture) -> picture.withoutTouchArea(usual) },
            style = math.lineStyle(lineStyle),
            maxLines = maxLines,
            overflow = overflow,
            onTextLayout = {
                layout = it
                onLayout(it)
            },
        )
    }
}

/** Lets a text take taps above its first line and below its last one, as far as those lines would alone, for the links and mentions on them. */
private class RoomForTaps(private val usual: ViewConfiguration, private val layout: () -> TextLayoutResult?) : ViewConfiguration by usual {
    override val minimumTouchTargetSize: DpSize
        get() {
            val size = usual.minimumTouchTargetSize
            val text = layout() ?: return size
            val others = text.getLineTop(text.lineCount - 1) - text.getLineTop(0)
            return DpSize(size.width, size.height + with(text.layoutInput.density) { others.toDp() })
        }
}

/** Compose would give a small picture the taps right on a mention beside it. [TapAreas] has the picture's area instead. */
private fun InlineTextContent.withoutTouchArea(usual: ViewConfiguration) = InlineTextContent(placeholder) { text ->
    val none = remember(usual) {
        object : ViewConfiguration by usual {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides none) { children(text) }
}

private val Inline.key get() = when (this) {
    is Inline.Emoji -> "emoji:$code"
    is Inline.CustomEmoji -> imageUrl
    else -> error("Not an emoji")
}

/*
 * Sizes from the web app's rendered_markdown.css, in em of its text ([webEm]). Its pixel sizes are for
 * its old 14px base, so here a pixel is 1/14 of that: they grow with the text as the web app's em sizes do.
 */
private const val WEB_PX = 1f / 14

/**
 * Room the web app's padding and margins take beside a mention, time or inline code. Each is a
 * U+202F NARROW NO-BREAK SPACE, 0.12em wide in [MessageFont.marks], with letter spacing making up the
 * rest. Unlike an inline placeholder, which the line breaker sees as U+FFFC and may break on
 * either side of, it is glue (UAX #14 class GL): no break after it, nor before it unless a space
 * comes first. So the padding stays with its text, a line can still break at the space before a
 * pill or after it, and nothing can break off ", " after one: the pill moves to the next line
 * whole, as with the web app's white-space: nowrap. [InlineWriter.background] also puts a word
 * joiner between the text and its padding, for text that ends in a space or a hyphen. Roboto doesn't
 * have this space.
 */
private enum class Padding(val em: Float) {
    /** Inline code's 2px at each end. */
    CODE(2 * WEB_PX),

    /** A mention's 3px. */
    MENTION(3 * WEB_PX),

    /** A time's 2px margin outside it, and its 0.2em padding inside. */
    TIME_MARGIN(2 * WEB_PX),
    TIME(0.2f),
    ;

    /** Beside text in [font]. */
    fun style(font: MessageFont) = SpanStyle(
        fontFamily = font.marks,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Normal,
        letterSpacing = (em * font.webEm - NARROW_SPACE_EM).em,
    )
}

/** U+202F's advance in [MessageFont.marks], either way. */
private const val NARROW_SPACE_EM = 0.12f

/** U+2060 WORD JOINER: no line break on either side of it (UAX #14 class WJ). */
private const val WORD_JOINER = '\u2060'

/** U+2066 and U+2069: what's between them is laid out left to right, apart from the text around it (UAX #9). */
private const val LEFT_TO_RIGHT_ISOLATE = '\u2066'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'

/** The text with what [drawMarks] draws on it, and the icons in it. */
private class Written(
    val text: AnnotatedString,
    val marks: List<Mark>,
    val icons: Set<InlineIcon>,
    val mentions: List<Mentioned>,
    val held: List<WrittenHeld>,
)

/** Where in the text is something with a menu of its own. */
private class WrittenHeld(val held: Held, val start: Int, val end: Int)

/** Where a mention of a person or a group is in the text. */
private class Mentioned(val id: Int, val isGroup: Boolean, val start: Int, val end: Int)

/**
 * An icon in the text, as the web app draws its icon font there: [size] em of the web app's text square,
 * its middle [middle] em above the baseline, with [before] and [after] em of room beside it. It
 * doesn't make the line taller.
 */
private data class InlineIcon(
    @DrawableRes val id: Int,
    val size: Float,
    val middle: Float,
    val color: Color,
    val before: Float = 0f,
    val after: Float = 0f,
) {
    val key = "icon:$id:$size:$middle:${color.value}:$before:$after"

    fun content(webEm: Float) = InlineTextContent(
        Placeholder(((before + size + after) * webEm).em, (size * webEm).em, PlaceholderVerticalAlign.AboveBaseline),
    ) {
        val context = LocalContext.current
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                val mask = sharpIconMask(context, id, size.height.roundToInt().coerceAtLeast(1))
                val em = size.height / this@InlineIcon.size
                // The placeholder sits on the baseline; move the icon to where its middle belongs, by
                // whole pixels, as its edges are on them.
                val left = (before * em).roundToInt().toFloat()
                val top = ((this@InlineIcon.size / 2 - middle) * em).roundToInt().toFloat()
                val tint = ColorFilter.tint(color)
                onDrawBehind { drawImage(mask, Offset(left, top), colorFilter = tint) }
            },
        )
    }
}

private sealed interface Mark {
    val start: Int
    val end: Int
}

/** A link's underline (rendered_markdown.css a): 1px thick, 0.2143em below the baseline. */
private class Underline(override val start: Int, override val end: Int, val color: Color) : Mark

/**
 * The rounded background of a mention, time or inline code, with an optional 1px ring around it,
 * or the square one of an alert word or a change ([radius] 0). Its height is the line box the web app gives
 * the element's own font: [font] of the web app's text. [radius] is in the web app's px.
 */
private class Background(
    override val start: Int,
    override val end: Int,
    val font: BoxFont,
    val color: Color,
    val ring: Color? = null,
    val radius: Float = 3f,
) : Mark

/**
 * A box font's size in em of the web app's text ([webEm]), and its ascent and descent in em of itself: the web
 * app's font's ([WebFont]), whatever font the text is in, or Source Code Pro's from its hhea table (984, -273).
 * Mentions and times are 0.95em, code 0.825em with 0.0714em of its own above and below.
 */
private enum class BoxFont(val size: Float, val ascent: Float, val descent: Float, val padding: Float = 0f) {
    TEXT(0.95f, WebFont.ASCENT, WebFont.DESCENT),
    CODE(0.825f, 0.984f, 0.273f, 0.0714f),

    /** The span of an alert word or a change, in the text's own font, or in code's without its padding. */
    SPAN(1f, WebFont.ASCENT, WebFont.DESCENT),
    SPAN_IN_CODE(0.825f, 0.984f, 0.273f),
}

private class InlineWriter(
    private val colors: ZulixColors,
    private val environment: ContentEnvironment,
    private val math: InlineMath,
    private val message: MessageContext,
    /** The text's color, for icons drawn in it. */
    private val textColor: Color,
    /** The text's. */
    private val font: MessageFont,
    /** Says how to copy it, and leaves links out (see [LocalSelectable]). */
    private val isSelectable: Boolean = false,
) {
    private val out = AnnotatedString.Builder()
    private val marks = mutableListOf<Mark>()
    private val icons = mutableSetOf<InlineIcon>()
    private val emoji = mutableListOf<IntRange>()
    private val mentions = mutableListOf<Mentioned>()
    private val held = mutableListOf<WrittenHeld>()
    private val directory = environment.directory
    private val alertWords = environment.alertWords.takeIf { message.hasAlertWord && !it.isEmpty }

    /** How many inlines have a number, and whether what's written is in one of them. */
    private var parts = 0
    private var inWhole = false
    private var inLink = false
    private var inCode = false
    private var linkHasAlertWord = false

    /** The color of the change being written, if any. */
    private var changeColor: Color? = null

    fun write(inlines: List<Inline>): Written {
        writeAll(inlines)
        // An empty table cell, which copying a row still counts.
        if (isSelectable && out.length == 0) glue(WORD_JOINER)
        return Written(out.toAnnotatedString(), marks, icons, mentions, held)
    }

    /** What [write] writes is copied as [text]. */
    private inline fun copiedAs(text: String, write: () -> Unit) {
        if (!isSelectable) return write()
        val index = out.pushStringAnnotation(COPIED_AS, text)
        write()
        out.pop(index)
    }

    /** What [write] writes is the inline with this number, or what of it can be selected by the character. */
    private inline fun part(number: Int?, write: () -> Unit) {
        if (number == null) return write()
        val index = out.pushStringAnnotation(PART, number.toString())
        write()
        out.pop(index)
    }

    /** A character that's only there for the layout. */
    private fun glue(char: Char) = copiedAs("") { out.append(char) }

    private fun writeAll(inlines: List<Inline>) {
        for (inline in inlines) {
            val number = if (isSelectable && !inWhole && inline.parts == null) parts++ else null
            if (number == null || inline is Inline.Text || inline is Inline.Code) {
                write(inline, number)
            } else {
                inWhole = true
                part(number) { write(inline, null) }
                inWhole = false
            }
        }
    }

    /** What [write] writes has the menu of [part], unless it's in a link, which has its own. */
    private inline fun holds(part: Held, write: () -> Unit) {
        val start = out.length
        write()
        if (!inLink) held += WrittenHeld(part, start, out.length)
    }

    private fun write(inline: Inline, number: Int?): Unit = with(out) {
        when (inline) {
            is Inline.Text -> part(number) { writeText(inline.text) }

            is Inline.Styled -> when (inline.style) {
                Inline.Style.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { writeAll(inline.children) }

                Inline.Style.ITALIC -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { writeAll(inline.children) }

                Inline.Style.STRIKETHROUGH ->
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { writeAll(inline.children) }

                Inline.Style.INSERTED, Inline.Style.DELETED, Inline.Style.MATCHED -> changed(inline.style) { writeAll(inline.children) }
            }

            is Inline.Code -> holds(HeldCode(inline.text)) { code(inline.text, inline.changes, number) }

            is Inline.Math -> holds(HeldMath(inline.tex)) {
                var isDrawn = false
                copiedAs(inline.tex) { isDrawn = math.append(out, inline, inLink) }
                if (!isDrawn) code(inline.tex)
            }

            is Inline.Link -> link(inline)

            is Inline.Mention -> mention(inline)

            // The text behind a picture is what copying and screen readers get: the emoji itself where there is one.
            is Inline.Emoji ->
                if (environment.showsEmojiAsText) append(":${inline.name}:") else picture(inline.key, inline.text)

            is Inline.CustomEmoji ->
                if (environment.showsEmojiAsText) append(":${inline.name}:") else picture(inline.key, ":${inline.name}:")

            is Inline.Time -> time(inline)

            is Inline.Picture -> picture(inline.key, inline.image.title.ifEmpty { "image" })

            Inline.LineBreak -> append('\n')
        }
    }

    /**
     * Text, with its alert words highlighted when the message has one, as the web app's
     * alert_words.ts does (rendered_markdown.css .alert-word): a square background, the text in
     * --color-text-alert-word, and inside a link the link's alert word color at weight 500.
     */
    private fun writeText(text: String) {
        val found = alertWords?.find(text).orEmpty()
        var from = 0
        for (range in found) {
            out.append(text, from, range.first)
            val start = out.length
            val style = if (inLink) {
                SpanStyle(color = colors.linkAlertWord, fontWeight = FontWeight.Medium)
            } else {
                SpanStyle(color = colors.alertWordText)
            }
            out.withStyle(style) { append(text, range.first, range.last + 1) }
            marks += Background(
                start,
                out.length,
                if (inCode) BoxFont.SPAN_IN_CODE else BoxFont.SPAN,
                colors.alertWord,
                radius = 0f,
            )
            if (inLink) linkHasAlertWord = true
            from = range.last + 1
        }
        out.append(text, from, text.length)
    }

    /**
     * What an edit put in or took out, as in the web app's history (message_edit_history.css
     * .highlight_text_inserted and .highlight_text_deleted): a square background and the text in its
     * color, struck through if it's gone. In a link, whose color the text would have otherwise, it
     * has an underline of its own over the link's. A word a search found looks like an alert word.
     */
    private inline fun changed(change: Inline.Style, content: () -> Unit) {
        val start = out.length
        val index = marks.size
        val outer = changeColor
        val color = colors.changeText(change)
        if (change != Inline.Style.MATCHED) changeColor = color
        out.withStyle(changeStyle(change, color)) { content() }
        changeColor = outer
        marks.add(
            index,
            Background(start, out.length, if (inCode) BoxFont.SPAN_IN_CODE else BoxFont.SPAN, colors.change(change), radius = 0f),
        )
        if (inLink && change != Inline.Style.MATCHED) marks += Underline(start, out.length, color)
    }

    private fun picture(key: String, text: String) {
        val start = out.length
        copiedAs(text) { out.appendInlineContent(key, text) }
        emoji += start until out.length
    }

    private fun pad(padding: Padding) = out.withStyle(padding.style(font)) { glue('\u202F') }

    /**
     * An icon is a placeholder, U+FFFC to the line breaker, which allows a break on either side:
     * [joined] puts a word joiner before or after it, against the text it belongs with.
     */
    private fun icon(icon: InlineIcon, joined: Joined, copied: String = "") {
        icons += icon
        if (joined == Joined.BEFORE) glue(WORD_JOINER)
        copiedAs(copied) { out.appendInlineContent(icon.key, "\u2063") }
        if (joined == Joined.AFTER) glue(WORD_JOINER)
    }

    private enum class Joined { BEFORE, AFTER }

    // The web app's link text, and its underline in the same color at 30% (--color-markdown-link-decoration),
    // with gaps under emoji as they are pictures there. Pressed, the text takes --color-markdown-link-active.
    // The color is a span of its own rather than the link's style, which would cover the colors inside it.
    private fun link(link: Inline.Link) {
        val start = out.length
        val emojiBefore = emoji.size
        inLink = true
        linkHasAlertWord = false
        val write: AnnotatedString.Builder.() -> Unit = {
            withStyle(SpanStyle(color = if (changeColor == null) colors.link else colors.changedLink)) {
                val target = link.channel
                val channel = target?.let { directory.channel(it.channelId) }
                if (target != null && channel != null) channelLink(target, channel) else writeAll(link.children)
            }
        }
        val annotation =
            LinkAnnotation.Clickable(
                tag = link.url,
                styles = TextLinkStyles(pressedStyle = SpanStyle(color = colors.linkActive)),
                linkInteractionListener = { environment.onOpenLink(link.url) },
            )
        // A link would take the long press that starts a selection.
        if (isSelectable) out.write() else out.withLink(annotation) { write() }
        inLink = false
        held += WrittenHeld(environment.held(link), start, out.length)
        // A link with an alert word in it (rendered_markdown.css a:has(.alert-word)).
        val decoration = (changeColor ?: if (linkHasAlertWord) colors.linkAlertWord else colors.link).copy(alpha = 0.3f)
        var from = start
        for (gap in emoji.subList(emojiBefore, emoji.size)) {
            if (gap.first > from) marks += Underline(from, gap.first, decoration)
            from = gap.last + 1
        }
        if (out.length > from) marks += Underline(from, out.length, decoration)
    }

    /**
     * As the web app redraws links to channels, topics and messages (rendered_markdown.ts
     * update_stream_link_element and update_topic_or_message_link_element, with the templates
     * decorated_channel_name, topic_link and channel_message_link): the channel's privacy icon
     * and current name, kept on one line, then "> topic" and for a message "@ 💬". The topic is
     * the one in the link; the empty one shows as the organization names it, in italics.
     */
    private fun channelLink(target: Inline.ChannelLink, channel: Channel) {
        icon(privacyIcon(channel), Joined.AFTER, copied = "#")
        copiedAs(channel.name) { out.append(unbroken(channel.name)) }
        val topic = target.topic ?: return
        out.append(" > ")
        if (topic.isEmpty()) {
            out.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { writeText(directory.emptyTopicName) }
        } else {
            val from = out.length
            writeText(topic)
            if (topic.startsWith(RESOLVED_TOPIC_PREFIX)) out.addStyle(checkStyle(), from, from + 1)
        }
        if (target.isMessage) out.append(" @ 💬")
    }

    /**
     * The icon stream_privacy.hbs picks, sized and placed as app_components.css does in text
     * (.inline-decorated-channel-name): 0.75em, or 0.8em for the lock, 0.0688 of its own size
     * below where the icon font puts it, 0.0937em of room before it and 0.125em after.
     */
    private fun privacyIcon(channel: Channel): InlineIcon {
        val (id, size) = when {
            channel.isArchived -> R.drawable.ic_archive to 0.75f
            channel.isPrivate -> R.drawable.ic_lock to 0.8f
            channel.isWebPublic -> R.drawable.ic_globe to 0.75f
            else -> R.drawable.ic_hashtag to 0.75f
        }
        return InlineIcon(
            id,
            // The web app's lock is 1024 wide and 960 tall. Here it's in a square as wide.
            size = if (channel.isPrivate && !channel.isArchived) size * 1024 / 960 else size,
            middle = size / 2 - 0.0688f * size,
            color = colors.link,
            before = 0.0937f,
            after = 0.125f,
        )
    }

    // The web app's inline code (rendered_markdown.css code): 0.825em, in the link color inside a
    // link. In a message tinted for a mention, on a little more grey (--color-markdown-code-background-mentions).
    // It reads left to right in any message, as there (unicode-bidi: embed; direction: ltr), so
    // "f(x)" in a right-to-left message doesn't come out as "(f(x". Here it's an isolate, which
    // lays out the same and leaves the text around it as it would be without the code. The PDI
    // follows a word joiner: after a space, it would otherwise allow a break before itself (UAX #14
    // LB10), and the code's end padding could start the next line alone.
    private fun code(text: String, changes: List<Pair<IntRange, Inline.Style>> = emptyList(), number: Int? = null) =
        background(BoxFont.CODE, if (message.isMentionTinted) colors.codeInMention else colors.code, padding = Padding.CODE) {
            inCode = true
            out.withStyle(
                SpanStyle(
                    fontFamily = SourceCode,
                    fontSize = (0.825f * font.webEm).em,
                    color = if (inLink) Color.Unspecified else changeColor ?: colors.codeText,
                ),
            ) {
                glue(LEFT_TO_RIGHT_ISOLATE)
                var from = 0
                for ((range, change) in changes) {
                    writeText(text.substring(from, range.first))
                    changed(change) { writeText(text.substring(range)) }
                    from = range.last + 1
                }
                part(number) { writeText(text.substring(from)) }
                glue(WORD_JOINER)
                glue(POP_DIRECTIONAL_ISOLATE)
            }
            inCode = false
        }

    // As the web app colors them (rendered_markdown.css .user-mention and the rest): mentions of
    // people on the direct mention color, of groups and everyone on the group one, and in a color
    // of their own, semibold, when they're of you. As rendered_markdown.ts marks them: @all and
    // the like when the server flagged the message stream_wildcard_mentioned for you, @topic when
    // topic_wildcard_mentioned, and a group you're in, silent or not.
    private fun mention(mention: Inline.Mention) {
        val isGroup = mention.kind != Inline.MentionKind.USER
        val isYou = when (mention.kind) {
            Inline.MentionKind.USER -> mention.userId == environment.selfUserId

            Inline.MentionKind.WILDCARD ->
                if (mention.isTopicWildcard) message.isTopicWildcardMentioned else message.isChannelWildcardMentioned

            Inline.MentionKind.GROUP -> mention.groupId in environment.selfGroupIds
        }
        val color = when {
            !isYou -> colors.otherMentionText
            isGroup -> colors.groupMentionText
            else -> colors.directMentionText
        }
        val style = SpanStyle(color = color, fontWeight = if (isYou) FontWeight.SemiBold else null)
        val user = mention.userId?.takeIf { mention.kind == Inline.MentionKind.USER }?.let { directory.users[it] }
            ?.takeUnless { it.isInaccessible }
        val start = out.length
        background(BoxFont.TEXT, if (isGroup) colors.groupMentionChip else colors.directMentionChip, padding = Padding.MENTION) {
            val text = mentionText(mention, user)
            copiedAs(text) { out.withStyle(style) { append(unbroken(text)) } }
            // mention_content_wrapper.hbs, sized and placed as rendered_markdown.css .user-mention
            // i.zulip-icon-bot: the mention's 0.95em, 0.3 of that before it, its middle at half the
            // x-height plus 1px above the baseline.
            if (user != null && user.isBot && !(directory.showsGuests && user.isGuest)) {
                icon(
                    InlineIcon(
                        R.drawable.ic_bot,
                        size = 0.95f,
                        middle = 0.95f * WebFont.X_HEIGHT / 2 + WEB_PX,
                        color = color.takeOrElse { textColor },
                        before = 0.3f * 0.95f,
                    ),
                    Joined.BEFORE,
                )
            }
        }
        // As in the web app, nothing opens for everyone, nor for a group that's gone.
        val id = if (isGroup) mention.groupId?.takeIf { it in directory.userGroups } else mention.userId
        if (id != null) mentions += Mentioned(id, isGroup, start, out.length)
    }

    /**
     * rendered_markdown.ts set_name_in_mention_element: a person by their current name, with
     * "(guest)" where the organization marks guests, and a group by its current name, the
     * built-in ones as the web app names them. "@" unless silent. Someone or a group this app
     * doesn't know keeps the name the server wrote.
     */
    private fun mentionText(mention: Inline.Mention, user: User?): String {
        val at = if (mention.isSilent) "" else "@"
        return when (mention.kind) {
            Inline.MentionKind.USER -> when {
                user == null -> mention.text
                directory.showsGuests && user.isGuest -> directory.guestName(at + user.name)
                else -> at + user.name
            }

            Inline.MentionKind.GROUP ->
                mention.groupId?.let { directory.userGroups[it] }?.let { at + directory.groupName(it) } ?: mention.text

            Inline.MentionKind.WILDCARD -> mention.text
        }
    }

    // The web app's time (rendered_markdown.css time, markdown_timestamp.hbs): its clock icon at
    // the text's size, centered on the line, 3px before the date.
    private fun time(time: Inline.Time) {
        pad(Padding.TIME_MARGIN)
        background(BoxFont.TEXT, colors.timeChip, colors.timeRing, Padding.TIME) {
            icon(
                InlineIcon(R.drawable.ic_clock, size = 1f, middle = WebFont.MIDDLE, color = textColor, after = 3 * WEB_PX),
                Joined.AFTER,
            )
            val text = Times.dateAndTime(time.instant, environment.use24HourTime)
            copiedAs(text) { out.append(unbroken(text)) }
        }
        pad(Padding.TIME_MARGIN)
    }

    // Behind what's in it, so an alert word in code shows over the code's background.
    private inline fun background(font: BoxFont, color: Color, ring: Color? = null, padding: Padding, content: () -> Unit) {
        val start = out.length
        val index = marks.size
        pad(padding)
        glue(WORD_JOINER)
        content()
        glue(WORD_JOINER)
        pad(padding)
        marks.add(index, Background(start, out.length, font, color, ring))
    }
}

/**
 * The web app's white-space: nowrap, for mentions and times: no-break spaces, and a word joiner
 * after the marks a line could otherwise break after. A name longer than the line still breaks.
 */
private fun unbroken(text: String) = buildString {
    for (char in text) {
        append(if (char == ' ') '\u00A0' else char)
        if (char in "-/?!|\u2010\u2013\u2014") append('\u2060')
    }
}

/**
 * Draws what spans can't: link underlines in their own color, thickness and offset (Compose 1.13.1's
 * TextDecoration has none of those) and rounded backgrounds (a SpanStyle background is square). It
 * works from the text's last layout, a piece per line, so wrapping, edits and text size changes move
 * it along; until the layout of new text arrives it draws nothing. As the web app does with
 * box-decoration-break: slice, a background that wraps is rounded only at its real start and end.
 */
private fun Modifier.drawMarks(written: Written, press: MentionPress?, layout: () -> TextLayoutResult?) = if (written.marks.isEmpty()) {
    this
} else {
    drawWithCache {
        // Built again only when the layout or the size changes, not on every frame it's drawn in.
        val pieces = ArrayList<DrawScope.() -> Unit>()
        val result = layout()?.takeIf { it.layoutInput.text.text == written.text.text }
        if (result != null) {
            val size = result.layoutInput.style.fontSize.takeIf { it.isSpecified } ?: 16.sp
            val em = size.toPx() * result.layoutInput.style.webEm
            val px = em * WEB_PX
            for (mark in written.marks) {
                result.forEachPiece(mark.start, mark.end) { line, left, right, isStart, isEnd ->
                    val baseline = result.getLineBaseline(line)
                    when (mark) {
                        is Underline -> {
                            val line = underline(left, right, baseline, em)
                            pieces += { drawRect(mark.color, line.topLeft, line.size) }
                        }

                        is Background -> {
                            val font = mark.font.size * em
                            val rect = Rect(
                                left,
                                baseline - font * (mark.font.ascent + mark.font.padding),
                                right,
                                baseline + font * (mark.font.descent + mark.font.padding),
                            )
                            val isLtr = result.getParagraphDirection(mark.start) == ResolvedTextDirection.Ltr
                            val roundLeft = if (isLtr) isStart else isEnd
                            val roundRight = if (isLtr) isEnd else isStart
                            mark.ring?.let { ring ->
                                val path = rounded(rect.inflate(px / 2), (mark.radius + 0.5f) * px, roundLeft, roundRight)
                                val stroke = Stroke(px)
                                pieces += { drawPath(path, ring, style = stroke) }
                            }
                            if (mark.radius == 0f) {
                                pieces += { drawRect(mark.color, rect.topLeft, rect.size) }
                            } else {
                                val path = rounded(rect, mark.radius * px, roundLeft, roundRight)
                                pieces += { drawPath(path, mark.color) }
                                if (press != null && written.mentions.any { it.start == mark.start }) {
                                    pieces += { press.alphaOf(mark.start).let { if (it > 0f) drawPath(path, press.color, it) } }
                                }
                            }
                        }
                    }
                }
            }
        }
        onDrawBehind {
            if (pieces.isNotEmpty()) clipRect { pieces.forEach { it() } }
        }
    }
}

/** Where a link's underline is, below text on the [baseline] whose [em] is the web app's. */
internal fun underline(left: Float, right: Float, baseline: Float, em: Float): Rect {
    val top = (baseline + 0.2143f * em).roundToInt().toFloat()
    return Rect(left, top, right, top + (em * WEB_PX).roundToInt().coerceAtLeast(1))
}

/**
 * How a mention looks while it's pressed: Material's pressed shade over its background. A ripple covers all of what it's on, so
 * a part of a text can't have one. Only drawing reads it.
 */
private class MentionPress(val color: Color, private val fade: FiniteAnimationSpec<Float>, private val scope: CoroutineScope) {
    private var start by mutableIntStateOf(-1)
    private val shade = Animatable(0f)

    fun alphaOf(mention: Int) = if (mention == start) shade.value * PRESSED_ALPHA else 0f

    /** For the mention that starts at [mention]. */
    fun at(mention: Int) = TapPress {
        start = mention
        scope.launch { shade.snapTo(1f) }
        val end = { scope.launch { shade.animateTo(0f, fade) } }
        { end() }
    }
}

/** Material's pressed state layer (StateTokens.PressedStateLayerOpacity). */
private const val PRESSED_ALPHA = 0.1f

@Composable
private fun rememberMentionPress(): MentionPress {
    val color = MaterialTheme.colorScheme.onSurface
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val scope = rememberCoroutineScope()
    return remember(color, fade, scope) { MentionPress(color, fade, scope) }
}

/**
 * A tap on a mention opens the person's card or the group's people, in a message of a feed. A long press opens the
 * message's menu as anywhere on it, which a link would keep for itself, so a mention isn't one.
 * Links take the taps right on them themselves.
 */
@Composable
private fun Modifier.takesTaps(written: Written, press: MentionPress?, layout: () -> TextLayoutResult?): Modifier {
    if (LocalSelectable.current != null) return this
    val conversation = LocalMessageContext.current.conversation
    val environment = LocalContentEnvironment.current
    val areas = LocalTapAreas.current ?: remember { TapAreas() }
    if ((conversation == null || written.mentions.isEmpty()) && !written.text.hasLinkAnnotations(0, written.text.length)) return this
    return tapSpots(areas) {
        val text = layout()?.takeIf { it.layoutInput.text.text == written.text.text } ?: return@tapSpots emptyList()
        buildList {
            if (conversation != null) {
                written.mentions.forEach { mentioned ->
                    val open = if (mentioned.isGroup) environment.onOpenGroup else environment.onOpenPerson
                    addAll(text.spots(mentioned.start, mentioned.end, press?.at(mentioned.start)) { open(mentioned.id, conversation) })
                }
            }
            addAll(text.linkSpots())
        }
    }
}

/**
 * A tap close to a link in the text opens it. Compose's own larger touch area is off
 * (see [dev.ondt.zulix.ZulixApplication]): it also takes the taps on what else is in the text.
 */
@Composable
internal fun Modifier.opensNearLinks(layout: () -> TextLayoutResult?): Modifier =
    tapSpots(remember { TapAreas() }) { layout()?.linkSpots().orEmpty() }

private fun TextLayoutResult.linkSpots(): List<TapSpot> {
    val text = layoutInput.text
    return text.getLinkAnnotations(0, text.length).flatMap { link ->
        spots(link.start, link.end) { link.item.linkInteractionListener?.onClick(link.item) }
    }
}

/** What with a menu of its own is right at [at]. */
private fun TextLayoutResult.heldAt(at: Offset, written: Written): Held? {
    if (layoutInput.text.text != written.text.text) return null
    return written.held.firstOrNull { part -> spots(part.start, part.end) {}.any { at in it.place } }?.held
}

/** Whether [at] is right on a line's text. */
internal fun TextLayoutResult.hasTextAt(at: Offset) = (0 until lineCount).any { line ->
    Rect(getLineLeft(line), getLineTop(line), getLineRight(line), getLineBottom(line)).contains(at)
}

/** The text from [start] to [end], a spot for each line it's on. */
private fun TextLayoutResult.spots(start: Int, end: Int, press: TapPress? = null, action: () -> Unit): List<TapSpot> = buildList {
    forEachPiece(start, end) { line, left, right, _, _ ->
        add(TapSpot(Rect(left, getLineTop(line), right, getLineBottom(line)), press, action = action))
    }
}

private fun rounded(rect: Rect, radius: Float, left: Boolean, right: Boolean) = Path().apply {
    val round = CornerRadius(radius)
    val leftCorner = if (left) round else CornerRadius.Zero
    val rightCorner = if (right) round else CornerRadius.Zero
    addRoundRect(RoundRect(rect, leftCorner, rightCorner, rightCorner, leftCorner))
}

/**
 * Calls [piece] for each line [start] to [end] lies on, with its horizontal bounds on that line
 * (without spaces where it breaks), and whether the piece holds the range's start and end.
 */
internal inline fun TextLayoutResult.forEachPiece(
    start: Int,
    end: Int,
    piece: (line: Int, left: Float, right: Float, isStart: Boolean, isEnd: Boolean) -> Unit,
) {
    val length = layoutInput.text.length
    val from = start.coerceIn(0, length)
    val to = end.coerceIn(0, length)
    if (from >= to) return
    for (line in getLineForOffset(from)..getLineForOffset(to - 1)) {
        val lineStart = maxOf(from, getLineStart(line))
        val lineEnd = minOf(to, getLineEnd(line, visibleEnd = true))
        if (lineStart >= lineEnd) continue
        val (left, right) = horizontalExtent(lineStart, lineEnd)
        piece(line, left, right, lineStart == from, lineEnd == to)
    }
}

/**
 * From the leftmost to the rightmost edge of the characters [start] to [end] on one line. Each run
 * of one direction is in one piece there, with its logical ends at its visual ones, so it's
 * enough to look at the ends of the runs: in left-to-right code in a right-to-left line, the
 * code's first character isn't at an end of the whole.
 */
internal fun TextLayoutResult.horizontalExtent(start: Int, end: Int): Pair<Float, Float> {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var direction = getBidiRunDirection(start)
    for (offset in start until end) {
        val next = getBidiRunDirection(offset)
        val isRunStart = offset == start || next != direction
        val isRunEnd = offset == end - 1 || getBidiRunDirection(offset + 1) != next
        direction = next
        if (!isRunStart && !isRunEnd) continue
        val box = getBoundingBox(offset)
        left = minOf(left, box.left)
        right = maxOf(right, box.right)
    }
    return left to right
}

private fun List<Inline>.emoji(): List<Inline> = flatMap {
    when (it) {
        is Inline.Emoji, is Inline.CustomEmoji -> listOf(it)
        is Inline.Styled -> it.children.emoji()
        is Inline.Link -> it.children.emoji()
        else -> emptyList()
    }
}

@Composable
fun codeText(tokens: List<CodeToken>): AnnotatedString {
    val colors = ZulixTheme.colors
    val palette = if (colors.isDark) CodeColors.dark else CodeColors.light
    return remember(tokens, palette) {
        buildAnnotatedString {
            for (token in tokens) {
                // "nf" falls back to "n", as the stylesheet's more general rules would.
                val style = token.type?.let { palette[it] ?: palette[it.take(1)] }
                val change = token.change?.let { changeStyle(it, colors.changeText(it), colors.change(it)) }
                // As in the web app, the language's colors go over the change's.
                val whole = change?.merge(style) ?: style
                if (whole == null) append(token.text) else withStyle(whole) { append(token.text) }
            }
        }
    }
}

private fun changeStyle(change: Inline.Style, color: Color, background: Color = Color.Unspecified) = SpanStyle(
    color = color,
    background = background,
    textDecoration = if (change == Inline.Style.DELETED) TextDecoration.LineThrough else null,
)

private fun ZulixColors.changeText(change: Inline.Style) = when (change) {
    Inline.Style.DELETED -> deletedText
    Inline.Style.MATCHED -> alertWordText
    else -> insertedText
}

private fun ZulixColors.change(change: Inline.Style) = when (change) {
    Inline.Style.DELETED -> deleted
    Inline.Style.MATCHED -> alertWord
    else -> inserted
}

/** [text] marked as put in or taken out by an edit, as in a message's history. */
fun changedText(text: String, change: Inline.Style, colors: ZulixColors, style: SpanStyle = SpanStyle()): AnnotatedString =
    AnnotatedString(text, changeStyle(change, colors.changeText(change), colors.change(change)).merge(style))

/** What [InlineText] lays out for some inlines: for tests of where its lines break. */
@VisibleForTesting
internal class InlineTextForTest(
    val text: AnnotatedString,
    /** The icons' placeholders, as the text's inline content asks for them. */
    val placeholders: List<AnnotatedString.Range<Placeholder>>,
    /** The mentions, times and inline code, each with its padding. */
    val pills: List<IntRange>,
)

@VisibleForTesting
internal fun inlineTextForTest(
    inlines: List<Inline>,
    colors: ZulixColors,
    environment: ContentEnvironment,
    message: MessageContext = MessageContext(),
    textColor: Color = Color.Black,
): InlineTextForTest {
    val font = MessageFont.ROBOTO
    val written = InlineWriter(colors, environment, InlineMath.None, message, textColor, font).write(inlines)
    val icons = written.icons.associateBy { it.key }
    val placeholders = written.text.getStringAnnotations(INLINE_CONTENT_TAG, 0, written.text.length).mapNotNull { range ->
        val icon = icons[range.item] ?: return@mapNotNull null
        AnnotatedString.Range(icon.content(font.webEm).placeholder, range.start, range.end)
    }
    val pills = written.marks.filterIsInstance<Background>().filter { it.radius > 0f }.map { it.start until it.end }
    return InlineTextForTest(written.text, placeholders, pills)
}

/** The annotation appendInlineContent marks inline content with. */
private const val INLINE_CONTENT_TAG = "androidx.compose.foundation.text.inlineContent"
