package dev.ondt.zulix.ui.content

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.CodeToken
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.theme.CodeColors
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.ZulixColors
import dev.ondt.zulix.ui.theme.ZulixTheme

@Composable
fun InlineText(
    inlines: List<Inline>, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
) {
    val colors = ZulixTheme.colors
    val environment = LocalContentEnvironment.current
    val text = remember(inlines, colors, environment) {
        buildAnnotatedString { InlineWriter(this, colors, environment).write(inlines) }
    }
    val emoji = remember(inlines, environment) {
        if (environment.showsEmojiAsText) emptyMap()
        else inlines.emoji().associate { emoji ->
            emoji.key to InlineTextContent(Placeholder(EMOJI_SIZE, EMOJI_SIZE, PlaceholderVerticalAlign.TextCenter)) {
                when (emoji) {
                    is Inline.Emoji -> EmojiImage(environment.emojiUrls(emoji.code), Modifier.fillMaxSize(), fallback = emoji.text)
                    is Inline.CustomEmoji ->
                        EmojiImage(listOf(environment.absolute(emoji.imageUrl)), Modifier.fillMaxSize(), isCustom = true, isInMessage = true)
                    else -> Unit
                }
            }
        }
    }
    Text(text, modifier, inlineContent = emoji, style = style, maxLines = maxLines, overflow = overflow)
}

/**
 * As the web app sizes them: a little taller than the line, which they overlap
 * instead of pushing the lines apart, because the text style fixes the line height.
 */
private val EMOJI_SIZE = EmojiImages.EMOJI_EM.em

private val Inline.key get() = when (this) {
    is Inline.Emoji -> "emoji:$code"
    is Inline.CustomEmoji -> imageUrl
    else -> error("Not an emoji")
}

private class InlineWriter(
    private val out: AnnotatedString.Builder,
    private val colors: ZulixColors,
    private val environment: ContentEnvironment,
) {
    fun write(inlines: List<Inline>): Unit = with(out) {
        for (inline in inlines) when (inline) {
            is Inline.Text -> append(inline.text)
            is Inline.Styled -> withStyle(when (inline.style) {
                Inline.Style.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
                Inline.Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                Inline.Style.STRIKETHROUGH -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            }) { write(inline.children) }
            is Inline.Code -> withStyle(codeSpan) { append(inline.text) }
            is Inline.Math -> withStyle(codeSpan) { append(inline.tex) }
            is Inline.Link -> withLink(LinkAnnotation.Clickable(
                tag = inline.url,
                styles = TextLinkStyles(SpanStyle(color = colors.link)),
                linkInteractionListener = { environment.onOpenLink(inline.url) },
            )) { write(inline.children) }
            is Inline.Mention -> withStyle(mentionSpan(inline)) { append(inline.text) }
            // The text behind a picture is what copying and screen readers get: the emoji itself where there is one.
            is Inline.Emoji ->
                if (environment.showsEmojiAsText) append(":${inline.name}:") else appendInlineContent(inline.key, inline.text)
            is Inline.CustomEmoji ->
                if (environment.showsEmojiAsText) append(":${inline.name}:") else appendInlineContent(inline.key, ":${inline.name}:")
            is Inline.Time -> withStyle(SpanStyle(background = colors.timeChip)) {
                append(" ${Times.dateAndTime(inline.instant, environment.use24HourTime)} ")
            }
            Inline.LineBreak -> append('\n')
        }
    }

    // The web app's inline code: 0.825em (rendered_markdown.css code), the code blocks' size.
    private val codeSpan = SpanStyle(fontFamily = SourceCode, fontSize = 0.825.em, background = colors.code)

    private fun mentionSpan(mention: Inline.Mention): SpanStyle {
        val isGroup = mention.kind != Inline.MentionKind.USER
        val isYou = mention.userId == environment.selfUserId || mention.kind == Inline.MentionKind.WILDCARD
        return SpanStyle(
            background = if (isGroup) colors.groupMentionChip else colors.directMentionChip,
            color = when {
                !isYou || mention.isSilent -> colors.text
                isGroup -> colors.groupMentionText
                else -> colors.directMentionText
            },
            fontWeight = if (isYou && !mention.isSilent) FontWeight.SemiBold else null)
    }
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
    val palette = if (ZulixTheme.colors.isDark) CodeColors.dark else CodeColors.light
    return remember(tokens, palette) {
        buildAnnotatedString {
            for (token in tokens) {
                // "nf" falls back to "n", as the stylesheet's more general rules would.
                val style = token.type?.let { palette[it] ?: palette[it.take(1)] }
                if (style == null) append(token.text) else withStyle(style) { append(token.text) }
            }
        }
    }
}

fun List<Block>.isOnlyEmoji(): Boolean {
    val inlines = (singleOrNull() as? Block.Paragraph)?.inlines ?: return false
    val emoji = inlines.count { it is Inline.Emoji || it is Inline.CustomEmoji }
    return emoji in 1..5 && inlines.all {
        it is Inline.Emoji || it is Inline.CustomEmoji || (it is Inline.Text && it.text.isBlank())
    }
}
