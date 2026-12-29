package dev.ondt.zulix.ui.content

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.AlertWords
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.Spacing
import dev.ondt.zulix.core.content.leadingSpaces
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.content.spacingBeforeItem
import dev.ondt.zulix.core.content.spacingBetween
import dev.ondt.zulix.core.content.trailingSpaces
import dev.ondt.zulix.core.content.withLoginOf
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.LocalTapAreas
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.TapAreas
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.components.tapAreas
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.theme.Marks
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.WEB_EM
import dev.ondt.zulix.ui.theme.WebFont
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlin.math.roundToInt

/** What drawing a message needs to know about its surroundings. */
data class ContentEnvironment(
    val realmUrl: String,
    val selfUserId: Int,
    val use24HourTime: Boolean,
    /** The user groups you're in, through subgroups too, so a mention of one is a mention of you. */
    val selfGroupIds: Set<Int> = emptySet(),
    /** The key of your [Emojiset]. */
    val emojiset: String = Emojiset.GOOGLE,
    /** Current names of people, groups and channels, for mentions and links to channels. */
    val directory: ContentDirectory = ContentDirectory.EMPTY,
    /** Your alert words, highlighted in messages the server flagged has_alert_word. */
    val alertWords: AlertWords = AlertWords(emptyList()),
    /** The organization's code playgrounds, offered on code blocks in their languages. */
    val codePlaygrounds: CodePlaygrounds = CodePlaygrounds.NONE,
    val onOpenLink: (String) -> Unit = {},
    /** What that opens. */
    val targetOf: (String) -> LinkTarget = { LinkTarget.Other },
    /** Opens the menu of what's held in a message. */
    val onHold: (Held) -> Unit = {},
    /** Saves, shares or copies a file. */
    val onFile: (HeldFile, FileAction) -> Unit = { _, _ -> },
    /** Opens someone's card, in a message or other place of this conversation, if any. */
    val onOpenPerson: (userId: Int, conversation: Conversation?) -> Unit = { _, _ -> },
    /** The same for a user group and its people. */
    val onOpenGroup: (groupId: Int, conversation: Conversation?) -> Unit = { _, _ -> },
    /** Opens the sheet of what was held in a list, whose keyboard comes back after it if [hadKeyboard]. */
    val onOpenHeld: (held: HasSheet, hadKeyboard: Boolean) -> Unit = { _, _ -> },
    /** Opens the media viewer at an image or video of a message, with the others of the feed it's in. */
    val onOpenInViewer: (ViewerMedia) -> Unit = {},
    /** A picture for the viewer is touched, or, with null, it turned out to be no tap. */
    val onMediaTouched: ((Image?) -> Unit)? = null,
    /** Opens a video where it can play; isFile is for a video file rather than a page such as YouTube's. */
    val onOpenVideo: (url: String, isFile: Boolean) -> Unit = { url, _ -> onOpenLink(url) },
    /** Opens an image or video file of a message with the others around it in the media viewer, or null to open it alone. */
    val onOpenWithOthers: ((Image) -> Unit)? = null,
    /** The organization's media_preview_size: how tall previews are, in percent of the web app's 10em. */
    val mediaPreviewSize: Int = 100,
    /**
     * Whether moving images move in messages, which they do only with your web_animate_image_previews
     * on "always". With "on_hover" and "never" they show a still and play in the media viewer: a
     * phone has no hover, though the web app takes "on_hover" as "always" on one.
     */
    val animatesImagePreviews: Boolean = true,
) {
    /** Opens an image or video file of a message in the media viewer. */
    fun open(image: Image) = onOpenWithOthers?.invoke(image) ?: onOpenInViewer(image.toViewer(this))

    /** The server writes links to itself without its address. Those of uploads say whose login they need, too: see [withLoginOf]. */
    fun absolute(url: String): String = withLoginOf(resolveRealmUrl(realmUrl, url), realmUrl, selfUserId)

    /** With the "text" set, emoji in messages show as :name:, as the web app does. */
    val showsEmojiAsText get() = emojiset == Emojiset.TEXT

    fun emojiUrls(code: String): List<String> = Emojiset.imageUrls(emojiset, code).map(::absolute)
}

val LocalContentEnvironment = compositionLocalOf<ContentEnvironment> { error("No ContentEnvironment") }

@Composable
fun MessageContentView(content: MessageContent, modifier: Modifier = Modifier) {
    val changes = rememberPartChanges(content)
    val blocks = (changes?.content ?: content).blocks
    // As in the web app, the message as a whole reads right to left when its first strongly
    // directional character does (rendered_markdown.ts adds .rtl), so list markers, quote bars and
    // table columns move to the right, and every paragraph starts from the message's side.
    var style = LocalTextStyle.current.copy(textDirection = if (content.isRtl) TextDirection.Rtl else TextDirection.Ltr)
    // A message of only emoji gets them twice as large, as in the web app (rendered_markdown.css
    // .emoji-only): text of twice the base, 32sp, makes the emoji 45.7sp. Only the message as a
    // whole: a quote or list item of only emoji stays as it is. With emoji shown as text there are
    // no emoji to enlarge, as there.
    if (content.isOnlyEmoji && !LocalContentEnvironment.current.showsEmojiAsText) {
        style = style.copy(fontSize = EmojiImages.EMOJI_ONLY_SP.sp / WEB_EM, lineHeight = 47.sp)
    }
    val around = LocalTapAreas.current
    val areas = around ?: remember { TapAreas() }
    CompositionLocalProvider(
        LocalLayoutDirection provides if (content.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalTextStyle provides style,
        LocalPartChanges provides changes,
        LocalTapAreas provides areas,
    ) {
        Column(if (around == null) modifier.tapAreas(areas) else modifier) {
            // A message opening with a block that has room above it, such as a rule, keeps that
            // room, as in the web app (BlockSpacing.kt leadingSpaces).
            val leading = leadingSpaces(blocks)
            if (leading > 0) Spacer(Modifier.height(InterelementSpace * leading))
            Blocks(blocks)
            // The web app keeps the last block's bottom margin inside the message (message_row.css
            // .message_content hides its overflow), and the feed puts s between messages: so a
            // message ending in a block with more, such as a spoiler, has more room below it.
            val extra = trailingSpaces(blocks) - 1
            if (extra > 0) Spacer(Modifier.height(InterelementSpace * extra))
        }
    }
}

@Composable
private fun Blocks(blocks: List<Block>, modifier: Modifier = Modifier, bareText: Boolean = false) {
    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(spacingBetween(blocks[index - 1], block, bareText).toDp()))
            // Only what comes first in a list item follows its marker.
            if (index == 0 || LocalItemMarker.current.isEmpty()) {
                BlockView(block)
            } else {
                CompositionLocalProvider(LocalItemMarker provides "") { BlockView(block) }
            }
        }
    }
}

/** The web app's --markdown-interelement-space-px, s: 0.3 of a line of a message's text (information_density.ts), however large that is. */
val InterelementSpace: Dp
    @Composable @ReadOnlyComposable
    get() = ZulixTheme.messageLine * 0.3f

/**
 * A pixel of rendered_markdown.css's fixed sizes, written for the web app's old 14px base: 1/14 of
 * the size its text has there ([WEB_EM]), so they grow with the text as the web app's em sizes do.
 */
@Composable
internal fun webPx(): Dp {
    val size = LocalTextStyle.current.fontSize.takeIf { it.isSp } ?: 16.sp
    return with(LocalDensity.current) { size.toDp() } * WEB_EM / 14
}

@Composable
private fun Spacing.toDp(): Dp = maxOf(InterelementSpace * spaces, webPx() * px)

@Composable
private fun BlockView(block: Block) {
    when (block) {
        is Block.Paragraph -> InlineText(block.inlines)

        is Block.Heading -> InlineText(block.inlines, style = headingStyle(block.level))

        is Block.Code -> CodeBlock(block)

        is Block.Quote -> QuoteBlock(block)

        is Block.ItemList -> ItemList(block)

        is Block.Spoiler -> SpoilerBlock(block)

        is Block.MathBlock -> MathBlockView(block) {
            Box(Modifier.holds { HeldMath(block.tex) }) { CodeText(block.tex, block) }
        }

        is Block.Images -> MediaGallery(block)

        is Block.Media -> DisableSelection { AudioPlayer(block) }

        is Block.Table -> TableView(block)

        is Block.LinkPreview -> LinkPreview(block)

        is Block.Tweet -> TweetCard(block)

        Block.Rule -> Rule()
    }
}

/**
 * The web app's rule (rendered_markdown.css hr): two 1px borders, so a 2px line.
 */
@Composable
private fun Rule() = Box(
    Modifier.fillMaxWidth().height(2.dp).background(ZulixTheme.colors.line),
)

@Composable
private fun headingStyle(level: Int): TextStyle {
    // The web app's (rendered_markdown.css h1 to h6).
    val size = when (level) {
        1 -> 1.4f
        2 -> 1.3f
        3 -> 1.2f
        4 -> 1.1f
        5 -> 1.05f
        else -> 1f
    }
    val base = LocalTextStyle.current
    return base.copy(fontSize = base.fontSize * size, lineHeight = base.lineHeight * size, fontWeight = FontWeight.SemiBold)
}

/**
 * The web app's code block, with a button at the top end to open the code in the organization's
 * playground for its language where there is one (rendered_markdown.ts adds it, rendered_markdown.css
 * .code-buttons-container). In place of the web app's copy button, which shows only under a pointer,
 * holding the code opens a menu. Code reads left to right in any message, as there
 * (rendered_markdown.css pre: direction ltr).
 */
@Composable
private fun CodeBlock(block: Block.Code) {
    val text = codeText(block.tokens)
    val environment = LocalContentEnvironment.current
    val playgrounds = environment.codePlaygrounds.forLanguage(block.language)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxWidth().holds { HeldCode(block.text, block.language) }) {
            Box(Modifier.codeBlock(block)) {
                CodeLines(text.selectable(owner = block))
            }
            // The code as the web app takes it from the page, with the newline the server ends it with.
            if (playgrounds.isNotEmpty()) {
                // Within the code's height, so a one-line block doesn't grow to the button's touch area.
                Box(Modifier.matchParentSize(), Alignment.TopEnd) { PlaygroundButton(block.text + "\n", playgrounds) }
            }
        }
    }
}

@Composable
private fun CodeText(text: String, part: Block) =
    Box(Modifier.codeBlock(part)) { CodeLines(AnnotatedString(text).selectable(owner = part)) }

@Composable
private fun CodeLines(text: AnnotatedString) {
    val layout = remember { Ref<TextLayoutResult>() }
    Text(text, Modifier.wholePart { layout.value }, style = codeStyle(), softWrap = false, onTextLayout = { layout.value = it })
}

/**
 * The web app's pre (rendered_markdown.css): its background, 4px rounding, and padding of 5px, 7px
 * at the sides and 3px at the bottom inside a 1px transparent border, so 6px, 8px and 4px to the
 * text, scaled as [webPx]. Long lines scroll sideways, for each [part] of the message on its own.
 */
@Composable
private fun Modifier.codeBlock(part: Block): Modifier {
    val px = webPx()
    return this
        .fillMaxWidth()
        .clip(RoundedCornerShape(px * 4))
        .background(ZulixTheme.colors.codeBlock)
        .partScroll(part)
        .padding(start = px * 8, end = px * 8, top = px * 6, bottom = px * 4)
}

/**
 * The web app's code blocks: 0.825em of the text on a 1.4 line, so 13.2sp at 16sp, in
 * --color-markdown-pre-text, black or white at 85%.
 */
@Composable
private fun codeStyle(): TextStyle {
    val base = LocalTextStyle.current
    val size = (if (base.fontSize.isSp) base.fontSize else 16.sp) * 0.825f * WEB_EM
    return base.copy(
        fontFamily = SourceCode,
        fontSize = size,
        lineHeight = size * 1.4f,
        color = ZulixTheme.colors.codeText,
        textDirection = TextDirection.Ltr,
    )
}

/**
 * The web app's button to view the code in a playground (code_buttons_container.hbs
 * .code_external_link). With one
 * playground for the language it opens the code there, its label "View in" the playground's name;
 * with several, it lists them ("View in" each), as the web app's popover does
 * (playground_links_popover.ts). The link is the playground's template with the code put in, as
 * there.
 */
@Composable
private fun PlaygroundButton(code: String, playgrounds: List<CodePlayground>) {
    val environment = LocalContentEnvironment.current
    var isOpen by remember { mutableStateOf(false) }
    val single = playgrounds.singleOrNull()
    Box {
        CodeButton(
            icon = R.drawable.ic_external_link,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            label = if (single != null) {
                stringResource(R.string.view_in_playground_named, single.name)
            } else {
                stringResource(R.string.view_in_playground)
            },
        ) {
            if (single != null) environment.onOpenLink(single.url(code)) else isOpen = true
        }
        AppMenu(
            isOpen,
            { isOpen = false },
            playgrounds.map { playground ->
                MenuAction(stringResource(R.string.view_in_playground_named, playground.name), R.drawable.ic_symbol_open_in_new) {
                    environment.onOpenLink(playground.url(code))
                }
            },
        )
    }
}

/**
 * The button in a code block's top end, as the web app draws it (rendered_markdown.css
 * .code-buttons-container and .code_external_link, app_components.css .copy-button): an icon at
 * 1.1363em of the code's text, so 15sp at 16sp, with 0.125em of padding inside a 1px border and 4px
 * rounding, 4px from the top and the end. The web app blurs the code behind it; here it's on the
 * code's background, nearly opaque, so code under it stays out of the way. It takes taps over more
 * than it shows: 40dp tall, or the code's height where that's less.
 */
@Composable
private fun CodeButton(@DrawableRes icon: Int, tint: Color, label: String, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    val px = webPx()
    val iconSize = em() * 0.825f * 1.1363f
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.height(40.dp)
            .leavesLongPress()
            .clickable(interaction, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .padding(top = px * 4, end = px * 4, start = px * 1.5f),
        contentAlignment = Alignment.TopEnd,
    ) {
        val shape = RoundedCornerShape(px * 4)
        Box(
            Modifier
                .clip(shape)
                .background(colors.codeBlock.compositeOver(colors.messageBackground).copy(alpha = 0.9f))
                .border(1.dp, colors.line, shape)
                .indication(interaction, ripple())
                .padding(iconSize * 0.125f),
        ) {
            AppIcon(icon, size = iconSize, contentDescription = label, tint = tint)
        }
    }
}

/**
 * The web app's quote (rendered_markdown.css blockquote): a 4px bar of the quote color 0.2188em in,
 * about the middle of a bullet, and the text starting where a bullet list's does. The web app
 * means it to (its blockquote comment), but gets it only nearly, as its bar is 4px whatever the
 * text's size: its 0.775em past the bar puts the text 19.9px in at 16px, against the list's
 * 19.95px. Here the bar's 4px is scaled as [webPx], as link previews draw the same bar, and the
 * text starts exactly where a bullet list's does: 19.95dp at 16sp, with the bar 3.5 to 8.1dp and
 * 0.742em after it. On the start side, so on the right in a right-to-left message.
 */
@Composable
private fun QuoteBlock(block: Block.Quote) {
    Blocks(
        block.blocks,
        Modifier
            .quoteBar(ZulixTheme.colors.line, quoteBarInset(), quoteBarWidth())
            .padding(start = listTextStart(BULLET_TEXT_START_EM)),
    )
}

/** How far in the quote bar is (rendered_markdown.css blockquote, .message_embed): 0.2188em. */
@Composable
internal fun quoteBarInset(): Dp = em() * 0.2188f

/** The quote bar's 4px, scaled as [webPx]. */
@Composable
internal fun quoteBarWidth(): Dp = webPx() * 4

/** Draws the bar of a quote or a link preview at the start side, [inset] in. */
internal fun Modifier.quoteBar(color: Color, inset: Dp, width: Dp): Modifier = drawBehind {
    val barWidth = width.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) inset.toPx() else size.width - inset.toPx() - barWidth
    drawRect(color, Offset(x, 0f), Size(barWidth, size.height))
}

/** [ems] of the web app's text ([WEB_EM]) as a length, as lists place their text, so a quote's text lines up with theirs to the pixel. */
@Composable
private fun listTextStart(ems: Float): Dp {
    val style = LocalTextStyle.current
    val em = if (style.fontSize.isSp) style.fontSize.value else 16f
    return with(LocalDensity.current) { (em * WEB_EM * ems).sp.toDp() }
}

/** The size of the web app's text beside the current text ([WEB_EM]), as a length. */
@Composable
internal fun em(): Dp = webPx() * 14

/** How many bullet lists the content is in. The web app picks a list's bullet by it: •, ◦, then ▪. */
private val LocalBulletDepth = compositionLocalOf { 0 }

/** Where a bullet list's text starts, in ems: its markers' 1.1ch and the items' 0.7em. */
private const val BULLET_TEXT_START_EM = 1.1f * WebFont.DIGIT_WIDTH + 0.7f

/**
 * Lists as in the web app (rendered_markdown.css ul, ol and .counter-length-N), in ems of its text ([WEB_EM]):
 * - A bullet list's markers end 1.1ch in and its text starts 0.7em further. The bullet is 1.3
 *   times that text's size and sits on the first line's baseline without making the line taller. It's
 *   in [Marks], as Roboto only has the first of the three.
 * - A numbered list's markers, "N. " at the text's size, end (digits of the last number + 1.1)ch
 *   in, so they line up on their dots, and its text starts 0.2em further.
 * - Items of a tight list follow each other with no room between them, and with the usual room
 *   after a nested list. Items of a loose list, whose text the server put in paragraphs, always
 *   have the usual room between them.
 */
@Composable
private fun ItemList(list: Block.ItemList) {
    val style = LocalTextStyle.current
    val start = list.start
    val bulletDepth = LocalBulletDepth.current + if (start == null) 1 else 0
    val markerEndEm: Float
    val textStartEm: Float
    val markerStyle: TextStyle
    if (start == null) {
        markerEndEm = 1.1f * WebFont.DIGIT_WIDTH
        textStartEm = BULLET_TEXT_START_EM
        markerStyle = style.copy(fontFamily = Marks, fontSize = style.fontSize * WEB_EM * 1.3f)
    } else {
        val digits = (start + list.items.lastIndex).toString().length
        // The marker is drawn without its trailing space, so it ends a space short.
        markerEndEm = (digits + 1.1f) * WebFont.DIGIT_WIDTH - WebFont.SPACE_WIDTH
        textStartEm = (digits + 1.1f) * WebFont.DIGIT_WIDTH + 0.2f
        markerStyle = style
    }
    val markerEnd = listTextStart(markerEndEm)
    val textStart = listTextStart(textStartEm)
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val line = { measurer.measure("0", style) }
    val bullet = when (bulletDepth) {
        1 -> "•"
        2 -> "◦"
        else -> "▪\uFE0E"
    }
    Column {
        list.items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.height(spacingBeforeItem(list, index).toDp()))
            val marker = if (start == null) bullet else "${start + index}."
            ListItem(marker, markerStyle, markerEnd, textStart, isNumbered = start != null, line) {
                CompositionLocalProvider(
                    LocalBulletDepth provides bulletDepth,
                    LocalItemMarker provides if (LocalSelectable.current != null) LocalItemMarker.current + marker + " " else "",
                ) {
                    Blocks(item, bareText = !list.loose)
                }
            }
        }
    }
}

/**
 * The item's content [textStart] in, and its marker ending [markerEnd] in on the baseline of the
 * content's first line. Like the web app's marker, with its line-height of 0, the marker takes
 * no height: a larger one reaches above the item instead of pushing it down.
 *
 * An empty item is as tall as a [line] of text, with the marker where it would be beside one.
 * Beside content that has no text and is less tall than a line, such as a rule, a number has the
 * room of a line too, and a bullet is level with the content.
 */
@Composable
private fun ListItem(
    marker: String,
    markerStyle: TextStyle,
    markerEnd: Dp,
    textStart: Dp,
    isNumbered: Boolean,
    line: () -> TextLayoutResult,
    content: @Composable () -> Unit,
) {
    Layout({
        // Copied with the item's text ([LocalItemMarker]).
        DisableSelection { Text(marker, style = markerStyle, maxLines = 1, softWrap = false) }
        content()
    }) { measurables, constraints ->
        val indent = textStart.roundToPx()
        val bodyWidth = if (constraints.hasBoundedWidth) (constraints.maxWidth - indent).coerceAtLeast(0) else Constraints.Infinity
        val body = measurables[1].measure(Constraints(maxWidth = bodyWidth, maxHeight = constraints.maxHeight))
        val mark = measurables[0].measure(Constraints())
        val bodyBaseline = body[FirstBaseline]
        val markBaseline = mark[FirstBaseline]
        // A line beside content that's less tall and has no text to stand on.
        val lineBeside = if (bodyBaseline == AlignmentLine.Unspecified) line().takeIf { it.size.height > body.height } else null
        val hasLine = lineBeside != null && (isNumbered || body.height == 0)
        val y = when {
            markBaseline == AlignmentLine.Unspecified -> 0

            bodyBaseline != AlignmentLine.Unspecified -> bodyBaseline - markBaseline

            lineBeside == null -> 0

            else -> {
                val top = if (hasLine) 0 else (body.height - lineBeside.size.height) / 2
                top + lineBeside.firstBaseline.roundToInt() - markBaseline
            }
        }
        val height = if (hasLine) lineBeside.size.height else body.height
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else indent + body.width
        layout(width.coerceAtLeast(constraints.minWidth), height.coerceAtLeast(constraints.minHeight)) {
            mark.placeRelative(markerEnd.roundToPx() - mark.width, y)
            body.placeRelative(indent, 0)
        }
    }
}

/**
 * The web app's spoiler (rendered_markdown.css .spoiler-block), its px sizes scaled as [webPx]:
 * - A 1px border of hsl(0 0% 50%), in both themes, with 10px rounding, and padding of 2px, 8px at
 *   the end and 10px at the start.
 * - A header with 8px by 5px of padding, all of it bold, and the web app's arrow at its end.
 * - Open, the content below a 1px line of the border's color, with 5px of padding, and the last
 *   block's bottom margin, which stays inside it. It opens and closes over 0.4s, ease-in-out.
 *
 * Closed, it stands in for a picture inside that the media viewer goes back to ([PictureToShow]).
 */
@Composable
private fun SpoilerBlock(block: Block.Spoiler) {
    val opened = rememberSpoilerOpen(block)
    var isOpen by opened
    val inFeed = LocalMessageInFeed.current
    val environment = LocalContentEnvironment.current
    val toShow = LocalPictureToShow.current?.takeIf { it.isPending && !isOpen && hasMediaAt(block.content, it.spotKey, environment) }
    val px = webPx()
    val shape = RoundedCornerShape(px * 10)
    Column(
        Modifier
            .pictureToShow(toShow)
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, ZulixTheme.colors.line, shape)
            .padding(start = px * 10, end = px * 8, top = px * 2, bottom = px * 2),
    ) {
        val toggle = {
            // It opens downwards, pushing what's below down, as in the web app.
            val until = System.nanoTime() + SPOILER_MILLIS * 1_000_000L
            inFeed?.keepTop(isChanging = { System.nanoTime() < until })
            isOpen = !isOpen
        }
        val presses = remember { MutableInteractionSource() }
        Row(
            Modifier
                .fillMaxWidth()
                .tapArea(toggle, presses)
                .clip(MaterialTheme.shapes.small)
                // Links and pictures in it, which take the press first, leave the long press to the message themselves.
                .combinedClickable(
                    interactionSource = presses,
                    onClickLabel = stringResource(if (isOpen) R.string.spoiler_hide else R.string.spoiler_show),
                    role = Role.Button,
                    onLongClick = LocalMessageLongPress.current,
                    onClick = toggle,
                )
                .padding(vertical = px * 8, horizontal = px * 5),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)) {
                if (block.header.isEmpty()) {
                    Text(AnnotatedString(stringResource(R.string.spoiler)).selectable(owner = block), Modifier.weight(1f))
                } else {
                    Blocks(block.header, Modifier.weight(1f))
                }
            }
            key(opened) { SpoilerArrow(isOpen) }
        }
        // After an edit, another spoiler may be here. It shows as it is at once.
        key(opened) {
            AnimatedVisibility(
                isOpen,
                enter = expandVertically(SpoilerMotion, expandFrom = Alignment.Top),
                exit = shrinkVertically(SpoilerMotion, shrinkTowards = Alignment.Top),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = ZulixTheme.colors.line)
                    Column(Modifier.padding(px * 5)) {
                        Spacer(Modifier.height(InterelementSpace * leadingSpaces(block.content)))
                        CompositionLocalProvider(LocalItemMarker provides "") { Blocks(block.content) }
                        Spacer(Modifier.height(InterelementSpace * trailingSpaces(block.content)))
                    }
                }
            }
        }
    }
}

private const val SPOILER_MILLIS = 400
private val SpoilerMotion = tween<IntSize>(durationMillis = SPOILER_MILLIS, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f))

/**
 * The web app's spoiler arrow (rendered_markdown.css .spoiler-arrow): two 12px by 3px bars
 * meeting at a square corner, as a chevron pointing down when
 * closed and up when open. It turns over 0.4s, ease. It takes the arrow's 15px and the button's
 * 3px of padding, and as there its corner sits 8.9px from its start.
 */
@Composable
private fun SpoilerArrow(isOpen: Boolean) {
    val turn by animateFloatAsState(
        if (isOpen) 180f else 0f,
        tween(durationMillis = 400, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)),
        label = "spoiler arrow",
    )
    val px = webPx()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.padding(start = px * 3).size(px * 18, px * 12)) {
        val unit = px.toPx()
        val center = Offset(8.9f * unit, size.height / 2)
        // The bars' middle lines, from the corner's middle: 10.5px along each, at 45 degrees.
        val arm = 10.5f * unit * 0.7071f
        val depth = 3.5f * unit
        rotate(turn, Offset(center.x, center.y)) {
            val path = Path().apply {
                moveTo(center.x - arm, center.y + depth - arm)
                lineTo(center.x, center.y + depth)
                lineTo(center.x + arm, center.y + depth - arm)
            }
            drawPath(path, color, style = Stroke(width = 3 * unit, join = StrokeJoin.Miter))
        }
    }
}

/**
 * The web app's table (rendered_markdown.css table, th, td), its px sizes scaled as [webPx]: 5px in
 * from the start, 1px borders shared by neighbouring cells, 4px of padding in cells, text at their
 * top, the header bold on its own background. Columns are sized as a browser sizes them, to fit
 * the width where they can; a table that can't fit scrolls sideways, with 10px of room at its end.
 */
@Composable
private fun TableView(table: Block.Table) {
    val rows = listOf(table.header) + table.rows
    val columns = rows.maxOf { it.size }.coerceAtLeast(1)
    val px = webPx()
    // What scrolls is at least as wide as the message, from which the table takes its room. Composing it only for a known
    // width would do all of that while the message is measured, in one frame.
    Box(Modifier.padding(start = px * 5).fillMaxWidth().partScroll(table), propagateMinConstraints = true) {
        TableLayout(columns, padding = px * 10, margin = px * 5) {
            rows.forEachIndexed { index, row ->
                repeat(columns) { column ->
                    val cell = row.getOrNull(column)
                    Box(
                        Modifier.padding(px * 4),
                        contentAlignment = when (cell?.alignment) {
                            Block.Alignment.CENTER -> Alignment.TopCenter
                            Block.Alignment.END -> Alignment.TopEnd
                            else -> Alignment.TopStart
                        },
                    ) {
                        CompositionLocalProvider(
                            LocalItemMarker provides if (index == 0 && column == 0) LocalItemMarker.current else "",
                        ) {
                            InlineText(
                                cell?.inlines.orEmpty(),
                                style = LocalTextStyle.current.copy(
                                    fontWeight = if (index == 0) FontWeight.Bold else null,
                                ),
                                // As "Copy text" has it.
                                copySeparator = if (column > 0) " | " else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val TableBorder = 1.dp

/**
 * Cells in a grid with a border's width between them and around them, every row as tall as its
 * tallest cell. Columns get their widest content where all fit in the message's width, without the
 * [padding] on the table's right and its [margin]; where they can't, each gets at least its narrowest
 * (its longest word) and the rest of the room in proportion to how much more it wants, as CSS's
 * automatic table layout does; past that, the table is wider.
 */
@Composable
private fun TableLayout(columns: Int, padding: Dp, margin: Dp, content: @Composable () -> Unit) {
    val colors = ZulixTheme.colors
    // Where the cells are, by rows.
    var grid by remember { mutableStateOf(emptyList<List<IntRect>>()) }
    val borders = Modifier.drawBehind {
        val border = TableBorder.roundToPx().toFloat()
        grid.forEachIndexed { index, row ->
            row.forEach { cell ->
                val (topLeft, size) = cell.topLeft.toOffset() to cell.size.toSize()
                // In the room around it, the same line as its neighbors'.
                drawRect(
                    colors.line,
                    topLeft - Offset(border / 2, border / 2),
                    Size(size.width + border, size.height + border),
                    style = Stroke(border),
                )
                if (index == 0) drawRect(colors.tableHeader, topLeft, size)
            }
        }
    }
    Layout(content, borders) { cells, constraints ->
        val border = TableBorder.roundToPx()
        val rows = cells.chunked(columns)
        val least = List(columns) { column -> rows.maxOf { it[column].minIntrinsicWidth(Constraints.Infinity) } }
        val most = List(columns) { column -> rows.maxOf { it[column].maxIntrinsicWidth(Constraints.Infinity) } }
        val room = (constraints.minWidth - (padding + margin).roundToPx()).coerceAtLeast(0) - border * (columns + 1)
        val widths = when {
            most.sum() <= room -> most

            least.sum() >= room -> least

            else -> {
                val extra = room - least.sum()
                val wanted = most.sum() - least.sum()
                val shares = List(columns) { (least[it] + (most[it] - least[it]).toLong() * extra / wanted).toInt() }
                // What rounding left over goes to the last column.
                shares.mapIndexed { index, width -> if (index == columns - 1) width + room - shares.sum() else width }
            }
        }
        val placeables = rows.map { row -> row.mapIndexed { x, cell -> cell.measure(Constraints.fixedWidth(widths[x])) } }
        val width = maxOf(widths.sum() + border * (columns + 1) + padding.roundToPx(), constraints.minWidth)
        var top = border
        // The padding is on the right in either direction, as in the web app.
        val places = placeables.map { row ->
            val height = row.maxOf { it.height }
            var start = border
            row.map { cell ->
                val left = if (layoutDirection == LayoutDirection.Ltr) start else width - padding.roundToPx() - start - cell.width
                start += cell.width + border
                IntRect(IntOffset(left, top), IntSize(cell.width, height))
            }.also { top += height + border }
        }
        grid = places
        layout(width, top) {
            placeables.forEachIndexed { y, row -> row.forEachIndexed { x, cell -> cell.place(places[y][x].topLeft) } }
        }
    }
}
