package dev.ondt.zulix.ui.content

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.net.URI

/** What drawing a message needs to know about its surroundings. */
data class ContentEnvironment(
    val realmUrl: String,
    val selfUserId: Int,
    val use24HourTime: Boolean,
    /** The user groups you're in, through subgroups too, so a mention of one is a mention of you. */
    val selfGroupIds: Set<Int> = emptySet(),
    /** The key of your [Emojiset]. */
    val emojiset: String = Emojiset.GOOGLE,
    val onOpenLink: (String) -> Unit = {},
    val onOpenImage: (Image) -> Unit = {},
) {
    /** The server writes links to itself without its address. */
    fun absolute(url: String): String = runCatching { URI(realmUrl).resolve(url).toString() }.getOrDefault(url)

    /** With the "text" set, emoji in messages show as :name:, as the web app does. */
    val showsEmojiAsText get() = emojiset == Emojiset.TEXT

    fun emojiUrls(code: String): List<String> = Emojiset.imageUrls(emojiset, code).map(::absolute)
}

val LocalContentEnvironment = compositionLocalOf<ContentEnvironment> { error("No ContentEnvironment") }

@Composable
fun MessageContentView(content: MessageContent, modifier: Modifier = Modifier) =
    Blocks(content.blocks, modifier)

@Composable
private fun Blocks(blocks: List<Block>, modifier: Modifier = Modifier) {
    // A message of just a few emoji gets them twice as large, as in the web app (rendered_markdown.css
    // .emoji-only): text of twice the base, 32sp, makes the emoji 45.7sp.
    val style = if (blocks.isOnlyEmoji()) LocalTextStyle.current.copy(fontSize = EmojiImages.EMOJI_ONLY_SP.sp, lineHeight = 47.sp)
        else LocalTextStyle.current
    CompositionLocalProvider(LocalTextStyle provides style) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { BlockView(it) }
        }
    }
}

@Composable
private fun BlockView(block: Block) {
    when (block) {
        is Block.Paragraph -> InlineText(block.inlines)
        is Block.Heading -> InlineText(block.inlines, style = headingStyle(block.level))
        is Block.Code -> CodeBlock(block)
        is Block.Quote -> QuoteBlock(block)
        is Block.ItemList -> ItemList(block)
        is Block.Spoiler -> SpoilerBlock(block)
        is Block.MathBlock -> CodeText(block.tex)
        is Block.Images -> ImageGrid(block.images)
        is Block.Media -> MediaRow(block)
        is Block.Table -> TableView(block)
        is Block.LinkPreview -> LinkPreview(block)
        Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp), color = ZulixTheme.colors.tableBorder)
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle {
    // The web app's (rendered_markdown.css h1 to h6).
    val size = when (level) { 1 -> 1.4f; 2 -> 1.3f; 3 -> 1.2f; 4 -> 1.1f; 5 -> 1.05f; else -> 1f }
    val base = LocalTextStyle.current
    return base.copy(fontSize = base.fontSize * size, lineHeight = base.lineHeight * size, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun CodeBlock(block: Block.Code) {
    val text = codeText(block.tokens)
    Box(Modifier.codeBlock()) {
        Text(text, style = codeStyle(), softWrap = false)
    }
}

@Composable
private fun CodeText(text: String) = Box(Modifier.codeBlock()) { Text(text, style = codeStyle(), softWrap = false) }

@Composable
private fun Modifier.codeBlock() = this
    .fillMaxWidth()
    .clip(RoundedCornerShape(4.dp))
    .background(ZulixTheme.colors.codeBlock)
    .horizontalScroll(rememberScrollState())
    .padding(horizontal = 8.dp, vertical = 6.dp)

/** The web app's code blocks: 0.825em of the base on a 1.4 line (rendered_markdown.css pre), 13.2px at 16px. */
@Composable
private fun codeStyle() = LocalTextStyle.current.copy(
    fontFamily = SourceCode, fontSize = 13.sp, lineHeight = 18.5.sp, color = ZulixTheme.colors.textStrong.copy(alpha = 0.88f))

@Composable
private fun QuoteBlock(block: Block.Quote) {
    val bar = ZulixTheme.colors.quoteBar
    Blocks(block.blocks, Modifier
        .drawBehind {
            val width = 3.dp.toPx()
            val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
            drawRect(bar, Offset(x, 0f), Size(width, size.height))
        }
        .padding(start = 12.dp))
}

@Composable
private fun ItemList(list: Block.ItemList) {
    val lastNumber = (list.start ?: 0) + list.items.lastIndex
    val markerWidth = if (list.start == null) 14.dp else (10 + 9 * lastNumber.toString().length).dp
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        list.items.forEachIndexed { index, item ->
            Row {
                Text(if (list.start == null) "•" else "${list.start!! + index}.",
                    Modifier.width(markerWidth), textAlign = TextAlign.Start, maxLines = 1)
                Blocks(item, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SpoilerBlock(block: Block.Spoiler) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val colors = ZulixTheme.colors
    Column(Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(4.dp))
        .border(1.dp, colors.divider, RoundedCornerShape(4.dp))) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = stringResource(if (isOpen) R.string.spoiler_hide else R.string.spoiler_show),
                    role = Role.Button) { isOpen = !isOpen }
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (block.header.isEmpty()) {
                Text(stringResource(R.string.spoiler), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            } else {
                Blocks(block.header, Modifier.weight(1f))
            }
            AppIcon(R.drawable.ic_chevron_down, Modifier.rotate(if (isOpen) 180f else 0f), tint = colors.textMuted)
        }
        AnimatedVisibility(isOpen) {
            Column {
                HorizontalDivider(color = colors.divider)
                Blocks(block.content, Modifier.padding(10.dp))
            }
        }
    }
}

@Composable
private fun ImageGrid(images: List<Image>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        images.forEach { ImageThumbnail(it, isAlone = images.size == 1) }
    }
}

@Composable
private fun ImageThumbnail(image: Image, isAlone: Boolean) {
    val environment = LocalContentEnvironment.current
    val ratio = if (image.width != null && image.height != null && image.height!! > 0) {
        (image.width!!.toFloat() / image.height!!).coerceIn(0.5f, 3f)
    } else {
        4 / 3f
    }
    // Size comes from the message, not the download, so nothing jumps when the image appears.
    val size = if (isAlone) Modifier.widthIn(max = (220 * ratio).dp).fillMaxWidth().aspectRatio(ratio)
        else Modifier.height(120.dp).width((120 * ratio.coerceAtMost(1.8f)).dp)
    AsyncImage(
        model = environment.absolute(image.thumbnailUrl).takeUnless { image.isLoading },
        contentDescription = image.title.ifEmpty { stringResource(R.string.image) },
        contentScale = ContentScale.Crop,
        modifier = size
            .clip(RoundedCornerShape(4.dp))
            .background(ZulixTheme.colors.code)
            .clickable { environment.onOpenImage(image) })
}

@Composable
private fun MediaRow(media: Block.Media) {
    val environment = LocalContentEnvironment.current
    Row(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ZulixTheme.colors.code)
            .clickable { environment.onOpenLink(media.url) }
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(R.drawable.ic_play_circle, tint = ZulixTheme.colors.icon)
        Text(media.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LinkPreview(preview: Block.LinkPreview) {
    val environment = LocalContentEnvironment.current
    val bar = ZulixTheme.colors.quoteBar
    Row(
        Modifier
            .drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }
            .clickable { environment.onOpenLink(preview.url) }
            .padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        preview.imageUrl?.let {
            AsyncImage(environment.absolute(it), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(4.dp)))
        }
        // As in the web app (rendered_markdown.css .message_embed_title and _description):
        // the title at 1.2em of the message text on its 1.4 line, in the link color at normal
        // weight, and the description at the message text's size, each at most two lines.
        val base = LocalTextStyle.current
        Column(Modifier.heightIn(min = 64.dp)) {
            Text(preview.title, color = ZulixTheme.colors.link,
                style = base.copy(fontSize = base.fontSize * 1.2f, lineHeight = base.lineHeight * 1.2f),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(preview.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TableView(table: Block.Table) {
    val colors = ZulixTheme.colors
    val rows = listOf(table.header) + table.rows
    val columns = rows.maxOf { it.size }.coerceAtLeast(1)
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        TableLayout(columns, Modifier.border(0.5.dp, colors.tableBorder)) {
            rows.forEachIndexed { index, row ->
                repeat(columns) { column ->
                    val cell = row.getOrNull(column)
                    Box(
                        Modifier
                            .border(0.5.dp, colors.tableBorder)
                            .then(if (index == 0) Modifier.background(colors.tableHeader) else Modifier)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        contentAlignment = when (cell?.alignment) {
                            Block.Alignment.CENTER -> Alignment.Center
                            Block.Alignment.END -> Alignment.CenterEnd
                            else -> Alignment.CenterStart
                        },
                    ) {
                        InlineText(cell?.inlines.orEmpty(), style = LocalTextStyle.current.copy(
                            fontWeight = if (index == 0) FontWeight.SemiBold else null))
                    }
                }
            }
        }
    }
}

/** Every column as wide as its widest cell, up to a limit, and every row as tall as its tallest. */
@Composable
private fun TableLayout(columns: Int, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { cells, _ ->
        val limit = 240.dp.roundToPx()
        val rows = cells.chunked(columns)
        val widths = List(columns) { column ->
            rows.maxOf { it[column].maxIntrinsicWidth(Constraints.Infinity) }.coerceAtMost(limit)
        }
        val heights = rows.map { row -> row.withIndex().maxOf { (column, cell) -> cell.minIntrinsicHeight(widths[column]) } }
        val placeables = rows.mapIndexed { y, row ->
            row.mapIndexed { x, cell -> cell.measure(Constraints.fixed(widths[x], heights[y])) }
        }
        layout(widths.sum(), heights.sum()) {
            var top = 0
            placeables.forEachIndexed { y, row ->
                var left = 0
                row.forEachIndexed { x, cell -> cell.placeRelative(left, top); left += widths[x] }
                top += heights[y]
            }
        }
    }
}
