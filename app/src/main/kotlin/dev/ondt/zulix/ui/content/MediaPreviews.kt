package dev.ondt.zulix.ui.content

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.ui.theme.ZulixTheme

/*
 * Image and video previews, link previews and audio, as the web app draws them (web/styles/
 * rendered_markdown.css, web/src/postprocess_content.ts and thumbnail.ts at 13.5). Sizes are in
 * ems of the message text, as there, so they grow with the text. Its pixel sizes are for its old
 * 14px base, so a pixel here is 1/14 of the text size.
 */
private const val WEB_PX = 1f / 14

/** One em of the current text, in dp. */
@Composable
private fun emDp(style: TextStyle = LocalTextStyle.current): Dp {
    val size = if (style.fontSize.isSp) style.fontSize else 16.sp
    return with(LocalDensity.current) { size.toDp() }
}

/**
 * A link preview (.message_embed): the blockquote's bar 3.5px in, 5px padding, a 7em square
 * picture filled without rounding, 5px from the text, and the title at 1.2em in the link color,
 * pulled up 5px, over the description, each at most two lines.
 */
@Composable
internal fun LinkPreview(preview: Block.LinkPreview) {
    val environment = LocalContentEnvironment.current
    val colors = ZulixTheme.colors
    val em = emDp()
    val inset = em * 0.2188f
    val bar = em * (4 * WEB_PX)
    val padding = em * (5 * WEB_PX)
    val thumbnail = em * 7
    val barColor = colors.quoteBar
    Row(
        Modifier
            .padding(start = inset)
            .drawBehind {
                val width = bar.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
                drawRect(barColor, Offset(x, 0f), Size(width, size.height))
            }
            .padding(start = bar)
            .clickable { environment.onOpenLink(preview.url) }
            .padding(padding)
            .heightIn(min = thumbnail),
        horizontalArrangement = Arrangement.spacedBy(padding),
    ) {
        preview.imageUrl?.let {
            AsyncImage(environment.absolute(it), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(thumbnail))
        }
        val base = LocalTextStyle.current
        val title = base.copy(fontSize = base.fontSize * 1.2f, lineHeight = base.lineHeight * 1.2f)
        Column(Modifier.offset(y = -(em * 1.2f * 0.2976f))) {
            if (preview.title.isNotEmpty()) {
                Text(preview.title, color = colors.link, style = title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (preview.description.isNotEmpty()) {
                Text(preview.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
