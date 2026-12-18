package dev.ondt.zulix.ui.content

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.ui.components.AppIcon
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

/** --color-background-image-thumbnail: shows through the 3px frame around each preview. */
@Composable
private fun frameColor() = if (ZulixTheme.colors.isDark) Color.White.copy(alpha = 0.03f) else Color.Black.copy(alpha = 0.03f)

/**
 * The size the web app gives a preview of an image [width] by [height] pixels, which are dp here:
 * [box] tall, or its own size when it is shorter (a "dinky" image), and never wider than [limit].
 */
private fun naturalSize(width: Int, height: Int, box: Dp, limit: Dp): DpSize {
    var w = if (height <= box.value) width.dp else box * width.toFloat() / height.toFloat()
    var h = if (height <= box.value) height.dp else box
    if (w > limit) {
        h = h * (limit / w)
        w = limit
    }
    return DpSize(w, h)
}

/** Sizes of images the message doesn't give, once loaded, so they keep their size when scrolled back to. */
private val loadedSizes = LruCache<String, IntSize>(300)

/**
 * A gallery (.message-thumbnail-gallery): previews in rows that wrap, 5px apart, each centered
 * on its row's height.
 */
@Composable
internal fun MediaGallery(gallery: Block.Images) {
    val em = emDp()
    val gap = em * (5 * WEB_PX)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val limit = maxWidth
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            gallery.images.forEach { MediaPreview(it, limit, em) }
        }
    }
}

/**
 * One preview, as .message-media-preview-image and -video: a 3px frame on the thumbnail
 * background, square corners, the picture scaled down to fit and never cropped or enlarged, in a
 * box at least 4em square. Videos (YouTube, other sites, uploaded files) get the web app's play
 * button and open where they can play; images open in the image viewer.
 */
@Composable
private fun MediaPreview(image: Image, limit: Dp, em: Dp) {
    val environment = LocalContentEnvironment.current
    val frame = em * (3 * WEB_PX)
    val box = em * (10f * environment.mediaPreviewSize / 100f)
    val minSide = em * 4
    val inner = (limit - frame * 2).coerceAtLeast(minSide)
    // With previews set not to move (web_animate_image_previews "never"), a still with a play
    // button. The server names its thumbnails by size, with "-anim" for the moving ones.
    val isStill = image.isAnimated && !environment.animatesImagePreviews
    val url = environment.absolute(
        if (isStill) image.thumbnailUrl.replace(Regex("-anim(\\.[a-z]+)$"), "$1") else image.thumbnailUrl)
    var loaded by remember(url) { mutableStateOf(loadedSizes.get(url)) }
    val known = when {
        image.width != null && image.height != null -> IntSize(image.width!!, image.height!!)
        // YouTube's mqdefault.jpg is always 320x180.
        image.kind == MediaKind.YOUTUBE && url.endsWith("/mqdefault.jpg") -> IntSize(320, 180)
        else -> loaded
    }
    // A video file has no picture to size it by: the web app gives it 1.5 times the height.
    val natural = if (image.kind == MediaKind.VIDEO) DpSize(min(box * 1.5f, inner), box)
        else known?.let { naturalSize(it.width, it.height, box, inner) }
    val outer = natural?.let { DpSize(max(it.width, minSide), max(it.height, minSide)) } ?: DpSize(minSide, minSide)
    val description = image.title.ifEmpty { stringResource(if (image.kind.isVideo) R.string.video else R.string.image) }
    val playLabel = stringResource(R.string.play_video)
    Box(Modifier.background(frameColor()).padding(frame)) {
        Box(
            Modifier
                .size(outer)
                .clickable(onClickLabel = if (image.kind.isVideo) playLabel else null, role = Role.Image) {
                    when (image.kind) {
                        MediaKind.IMAGE -> environment.onOpenImage(image)
                        MediaKind.VIDEO -> environment.onOpenVideo(image.originalUrl, true)
                        MediaKind.YOUTUBE, MediaKind.EMBED_VIDEO -> environment.onOpenVideo(image.originalUrl, false)
                    }
                }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            when {
                image.isLoading -> CircularProgressIndicator(Modifier.size(em * 1.5f), color = ZulixTheme.colors.textMuted, strokeWidth = 2.dp)
                else -> {
                    val context = LocalPlatformContext.current
                    val density = LocalDensity.current
                    val request = remember(url, known == null) {
                        ImageRequest.Builder(context).data(url).apply {
                            // Without a size from the message, load it no larger than the space, but
                            // never enlarged, so a small image's own size shows once it's here.
                            if (known == null) with(density) {
                                size(inner.roundToPx(), box.roundToPx())
                                precision(Precision.INEXACT)
                            }
                        }.build()
                    }
                    AsyncImage(
                        request, contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.size(natural ?: outer),
                        onSuccess = { state ->
                            if (known == null) {
                                val size = IntSize(state.result.image.width, state.result.image.height)
                                loadedSizes.put(url, size)
                                loaded = size
                            }
                        })
                }
            }
            if (image.kind.isVideo || isStill) PlayButton(em)
        }
    }
}

/**
 * The web app's play button (web/images/play_button.svg): 32px at its 14px base, shown at 0.8
 * of that until hovered, which a phone can't, so always at 0.8.
 */
@Composable
private fun PlayButton(em: Dp) =
    AppIcon(R.drawable.ic_media_play_button, size = em * (32 * WEB_PX * 0.8f), tint = Color.Unspecified)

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
