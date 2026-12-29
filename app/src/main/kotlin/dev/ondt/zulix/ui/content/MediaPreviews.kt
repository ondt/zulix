package dev.ondt.zulix.ui.content

import android.os.Build
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.network.HttpException
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.content.PreviewSource
import dev.ondt.zulix.core.content.YOUTUBE_PREVIEW_HEIGHT
import dev.ondt.zulix.core.content.YOUTUBE_PREVIEW_WIDTH
import dev.ondt.zulix.core.content.name
import dev.ondt.zulix.core.content.nextPreviewSource
import dev.ondt.zulix.core.content.previewSources
import dev.ondt.zulix.core.content.sendsLoginTo
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.data.AudioPlayback
import dev.ondt.zulix.data.UnsupportedVideoException
import dev.ondt.zulix.data.VideoFrame
import dev.ondt.zulix.data.VideoRefusedException
import dev.ondt.zulix.data.unsupportedVideos
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.MorphSpot
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.LocalFirstShown
import dev.ondt.zulix.ui.components.PictureTries
import dev.ondt.zulix.ui.components.rememberPictureTries
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.components.triedAgain
import dev.ondt.zulix.ui.components.untilShown
import dev.ondt.zulix.ui.isAtRest
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.playerLength
import dev.ondt.zulix.ui.playerTime
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.theme.MessageStyles
import dev.ondt.zulix.ui.theme.MessageTypography
import dev.ondt.zulix.ui.theme.OnPicture
import dev.ondt.zulix.ui.theme.WEB_EM
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay

/*
 * Image and video previews, link previews and audio, as the web app draws them (web/styles/
 * rendered_markdown.css, web/src/postprocess_content.ts and thumbnail.ts at 13.5). Sizes are in
 * ems of the message text, as there, so they grow with the text. Its pixel sizes are for its old
 * 14px base, so a pixel here is 1/14 of the text size.
 */
private const val WEB_PX = 1f / 14

/** One em of the web app's text beside the current text ([WEB_EM]), in dp. */
@Composable
internal fun emDp(style: TextStyle = LocalTextStyle.current): Dp {
    val size = if (style.fontSize.isSp) style.fontSize else 16.sp
    return with(LocalDensity.current) { size.toDp() } * WEB_EM
}

/** --color-background-image-thumbnail: shows through the 3px frame around each preview. */
@Composable
private fun frameColor() = ZulixTheme.colors.mediaFrame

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

/** Behind a picture an edit put in or took out, in a message's history, as behind such text. */
@Composable
private fun Image.changeColor(): Color? = when (change) {
    Inline.Style.INSERTED -> ZulixTheme.colors.inserted
    Inline.Style.DELETED -> ZulixTheme.colors.deleted
    else -> null
}

/** What a screen reader calls a picture or video named [name], with what an edit did to it, which is only a color on the screen. */
@Composable
private fun Image.described(name: String): String = when (change) {
    Inline.Style.INSERTED -> stringResource(R.string.edit_history_added, name)
    Inline.Style.DELETED -> stringResource(R.string.edit_history_removed, name)
    else -> name
}

/**
 * Why an upload can't be shown, or null when it may load another time. Once an edit has taken a
 * file out of the last message with it, the server gives it only to whoever uploaded it (403),
 * and some weeks later deletes it (404).
 */
@StringRes
private fun missingReason(result: ErrorResult, url: String, environment: ContentEnvironment): Int? =
    if (!sendsLoginTo(url, environment.realmUrl)) {
        null
    } else {
        val error = result.throwable
        when ((error as? HttpException)?.response?.code ?: (error as? VideoRefusedException)?.code) {
            403 -> R.string.upload_no_access
            404 -> R.string.upload_gone
            else -> null
        }
    }

/** In the place of a picture or video that can't be shown, in smaller letters where there's little room. */
@Composable
private fun MissingPicture(@StringRes reason: Int, modifier: Modifier) = Box(modifier.padding(4.dp), Alignment.Center) {
    Text(
        stringResource(reason),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp),
        style = MessageTypography.bodySmall.copy(fontFamily = LocalTextStyle.current.fontFamily, lineHeight = 1.25.em),
    )
}

/** Over the place of a picture that failed to load, with a tap for loading it again: that it did, or that it's loading again. */
@Composable
private fun TryAgain(tries: PictureTries, place: DpSize, em: Dp, modifier: Modifier = Modifier) {
    if (!tries.isFailed && !tries.isAgain) return
    val size = min(em * 1.5f, min(place.width, place.height))
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier, Alignment.Center) {
        if (tries.isFailed) {
            AppIcon(R.drawable.ic_symbol_refresh, size = size, tint = color)
        } else {
            WhileAwake { CircularProgressIndicator(Modifier.size(size), color = color, strokeWidth = 2.dp) }
        }
    }
}

/** What a tap on an image does that [open] shows in full. Null once it's known to be [missing]. */
private fun PictureTries.tap(missing: Int?, open: () -> Unit): (() -> Unit)? = when {
    missing != null -> null

    isFailed -> ::again

    // Not to something else close by, either.
    isAgain -> ({})

    else -> open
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
 * button. All open in the media viewer, but a site's video opens where it can play.
 */
@Composable
private fun MediaPreview(image: Image, limit: Dp, em: Dp) {
    val environment = LocalContentEnvironment.current
    val frame = em * (3 * WEB_PX)
    val box = em * (10f * environment.mediaPreviewSize / 100f)
    val minSide = em * 4
    val inner = (limit - frame * 2).coerceAtLeast(minSide)
    val isStill = image.isStill(environment)
    val url = pictureUrl(image, environment)
    var loaded by remember(url) { mutableStateOf(loadedSizes.get(url)) }
    var missing by remember(url) { mutableStateOf<Int?>(null) }
    val known = when {
        image.width != null && image.height != null -> IntSize(image.width!!, image.height!!)

        // YouTube's mqdefault.jpg is always 320x180, and its larger pictures keep that size.
        image.kind == MediaKind.YOUTUBE && (image.youTubeId != null || url.endsWith("/mqdefault.jpg")) ->
            IntSize(YOUTUBE_PREVIEW_WIDTH, YOUTUBE_PREVIEW_HEIGHT)

        else -> loaded
    }
    // A video file has no picture to size it by: the web app gives it 1.5 times the height.
    val natural = if (image.kind == MediaKind.VIDEO) {
        DpSize(min(box * 1.5f, inner), box)
    } else {
        known?.let { naturalSize(it.width, it.height, box, inner) }
    }
    val outer = natural?.let { DpSize(max(it.width, minSide), max(it.height, minSide)) } ?: DpSize(minSide, minSide)
    // As the web app hides a video its browser can't play; the link stays in the text.
    var unsupported by remember(url) { mutableStateOf(image.kind == MediaKind.VIDEO && url in unsupportedVideos) }
    if (unsupported) return
    val tries = rememberPictureTries(url)
    val description = listOfNotNull(
        image.described(image.name.ifEmpty { stringResource(if (image.kind.isVideo) R.string.video else R.string.image) }),
        if (tries.isFailed && !image.kind.isVideo) stringResource(R.string.picture_failed) else null,
    ).joinToString(". ")
    val playLabel = stringResource(R.string.play_video)
    // It grows out of its preview into the media viewer.
    val spotKey = pictureSpotKey(url)
    val spot = rememberMorphSpot(spotKey)
    val toShow = LocalPictureToShow.current?.takeIf { it.spotKey == spotKey }
    val open = {
        when (image.kind) {
            MediaKind.IMAGE, MediaKind.VIDEO -> spot.open { environment.open(image) }
            MediaKind.YOUTUBE, MediaKind.EMBED_VIDEO -> environment.onOpenVideo(image.originalUrl, false)
        }
    }
    // Videos play also without their picture.
    val tap = if (image.kind.isVideo) open.takeIf { missing == null } else tries.tap(missing, open)
    val tapLabel = when {
        image.kind.isVideo -> playLabel
        tries.isFailed -> stringResource(R.string.retry)
        else -> null
    }
    val held = { _: Offset -> if (missing == null) environment.held(image) else environment.heldMissing(image) }
    Box(Modifier.background(image.changeColor() ?: frameColor()).holds(held).wholePart().padding(frame)) {
        Box(
            Modifier
                .pictureToShow(toShow)
                .triedAgain(tries)
                .size(outer)
                .leavesLongPress()
                .tellsTouch(image, environment.onMediaTouched.takeIf { image.kind == MediaKind.IMAGE || image.kind == MediaKind.VIDEO })
                .tapArea(tap)
                .clickable(tap != null, onClickLabel = tapLabel, role = Role.Image) { tap?.invoke() }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            when {
                image.isLoading -> WhileAwake {
                    CircularProgressIndicator(
                        Modifier.size(em * 1.5f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        strokeWidth = 2.dp,
                    )
                }

                image.kind == MediaKind.VIDEO -> missing?.let { MissingPicture(it, Modifier.size(outer)) }
                    ?: key(tries.number) {
                        VideoFrameImage(url, spot, rememberLanding(toShow, spotKey), tries::onSuccess) {
                            if (it.throwable is UnsupportedVideoException) unsupported = true
                            missing = missingReason(it, url, environment)
                            if (missing == null) tries.onError(it.throwable)
                        }
                    }

                image.youTubeId != null -> LargerPicture(
                    remember(image, url) { previewSources(image, url) },
                    Modifier.size(natural ?: outer).morphSpot(spot),
                )

                else -> {
                    val context = LocalPlatformContext.current
                    val density = LocalDensity.current
                    val landing = rememberLanding(toShow, spotKey)
                    val shown = LocalFirstShown.current
                    val request = remember(url, known == null) {
                        ImageRequest.Builder(context).data(url).untilShown(shown).landing(landing).apply {
                            // Without a size from the message, load it no larger than the space, but
                            // never enlarged, so a small image's own size shows once it's here.
                            if (known == null) {
                                with(density) {
                                    size(inner.roundToPx(), box.roundToPx())
                                    precision(Precision.INEXACT)
                                }
                            }
                        }.build()
                    }
                    key(tries.number) {
                        AsyncImage(
                            request,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(natural ?: outer).morphSpot(spot),
                            onSuccess = { state ->
                                tries.onSuccess()
                                spot.cacheKey = state.result.memoryCacheKey
                                if (known == null) {
                                    val size = IntSize(state.result.image.width, state.result.image.height)
                                    loadedSizes.put(url, size)
                                    loaded = size
                                }
                            },
                            onError = {
                                missing = missingReason(it.result, url, environment)
                                if (missing == null) tries.onError(it.result.throwable)
                            },
                        )
                    }
                    missing?.let { MissingPicture(it, Modifier.size(outer)) } ?: TryAgain(tries, outer, em)
                }
            }
            if (missing == null && (image.kind.isVideo || (isStill && !tries.isFailed && !tries.isAgain))) PlayButton(em)
        }
    }
}

/**
 * For the picture the media viewer comes back to ([toShow]), the one the viewer shows, which
 * shrinks into it. Null for the others, and for a picture the viewer didn't load.
 */
@Composable
private fun rememberLanding(toShow: PictureToShow?, spotKey: String): Landing? {
    val transforms = LocalContainerTransform.current
    return remember(spotKey) { toShow?.let { Landing(transforms.pictureFor(spotKey)) } }
}

private class Landing(val picture: MemoryCache.Key?)

/**
 * The picture the viewer shrinks into stays hidden until it has landed, and Coil's crossfade only
 * starts once it's drawn: it would fade in from empty after the landing. Without the crossfade it
 * shows at once, and until it's loaded the viewer's picture stands in for it.
 */
private fun ImageRequest.Builder.landing(landing: Landing?) = apply {
    if (landing != null) {
        crossfade(false)
        landing.picture?.let { placeholderMemoryCacheKey(it) }
    }
}

/** Larger pictures that aren't there (YouTube's 1280x720 one of many videos), not asked for again this session. */
private val missingPictures = LruCache<String, Boolean>(300)

/**
 * The first of [sources] that loads, the last being the server's own picture. That one shows
 * until a larger one is here, so the preview is never empty; the larger one then replaces it at
 * once, without fading in over it.
 */
@Composable
internal fun LargerPicture(sources: List<PreviewSource>, modifier: Modifier, onShown: () -> Unit = {}) {
    val context = LocalPlatformContext.current
    val shown = LocalFirstShown.current
    val tries = rememberPictureTries(sources)
    var index by remember(sources, tries.number) {
        mutableIntStateOf(nextPreviewSource(sources, -1) { missingPictures.get(it) != null } ?: sources.lastIndex)
    }
    var hasLarger by remember(sources) { mutableStateOf(false) }
    val source = sources[index]
    val server = sources.last()
    Box(modifier.triedAgain(tries)) {
        if (!hasLarger) {
            key(tries.number) {
                AsyncImage(
                    request(server.url),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = {
                        tries.onSuccess()
                        onShown()
                    },
                    onError = {
                        tries.onError(it.result.throwable)
                        onShown()
                    },
                )
            }
        }
        if (!source.isServers) {
            val request = remember(source) { ImageRequest.Builder(context).data(source.url).untilShown(shown).crossfade(false).build() }
            AsyncImage(
                request,
                contentDescription = null,
                // YouTube's 4:3 pictures of 16:9 videos, cropped to the preview's 16:9, lose their black bars.
                contentScale = if (source.cropsToWide) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                onSuccess = {
                    hasLarger = true
                    tries.onSuccess()
                    onShown()
                },
                onError = { state ->
                    if ((state.result.throwable as? HttpException)?.response?.code == 404) missingPictures.put(source.url, true)
                    index = nextPreviewSource(sources, index) { missingPictures.get(it) != null } ?: sources.lastIndex
                },
            )
        }
    }
}

/** Coil's usual request for [data], held up while the message is on a page that's out of sight. */
@Composable
private fun request(data: Any): ImageRequest {
    val context = LocalPlatformContext.current
    val shown = LocalFirstShown.current
    return remember(data, context, shown) { ImageRequest.Builder(context).data(data).untilShown(shown).build() }
}

/** A video's first frame, letterboxed; dark until there is one, like an empty player. The viewer grows out of the frame itself. */
@Composable
private fun VideoFrameImage(url: String, spot: MorphSpot, landing: Landing?, onSuccess: () -> Unit, onError: (ErrorResult) -> Unit) {
    val context = LocalPlatformContext.current
    val shown = LocalFirstShown.current
    var size by remember(url) { mutableStateOf(loadedSizes.get(url)) }
    var hasFrame by remember(url) { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().then(if (hasFrame) Modifier else Modifier.background(OnPicture.bar)),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            remember(url, context, shown, landing) {
                ImageRequest.Builder(context).data(VideoFrame(url)).untilShown(shown).landing(landing).build()
            },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = (size?.let { Modifier.aspectRatio(it.width.toFloat() / it.height) } ?: Modifier.fillMaxSize()).morphSpot(spot),
            onSuccess = {
                val image = it.result.image
                if (size == null && image.width > 0 && image.height > 0) {
                    size = IntSize(image.width, image.height).also { frame -> loadedSizes.put(url, frame) }
                }
                spot.cacheKey = it.result.memoryCacheKey
                hasFrame = true
                onSuccess()
            },
            onError = { onError(it.result) },
        )
    }
}

/**
 * The web app's play button (web/images/play_button.svg): 32px at its 14px base, shown at 0.8
 * of that until hovered, which a phone can't, so always at 0.8.
 */
@Composable
private fun PlayButton(em: Dp) = AppIcon(R.drawable.ic_media_play_button, size = em * (PLAY_BUTTON * 0.8f), tint = Color.Unspecified)

/** The play button's full size, in em. */
private const val PLAY_BUTTON = 32 * WEB_PX

/** What the media viewer grows out of: a picture, by its thumbnail's address, or a video's own. */
private fun pictureSpotKey(thumbnailUrl: String) = "picture $thumbnailUrl"

/** As above, for [image] in a gallery or in the text. */
private fun pictureSpotKey(image: Image, environment: ContentEnvironment) = pictureSpotKey(pictureUrl(image, environment))

/** Whether messages show this moving image as a still with a play button, and only the media viewer plays it. */
private fun Image.isStill(environment: ContentEnvironment) = isAnimated && !environment.animatesImagePreviews

/**
 * The picture messages show for [image], in a gallery or in the text. The server names its
 * thumbnails by size, with "-anim" for the moving ones.
 */
private fun pictureUrl(image: Image, environment: ContentEnvironment): String = environment.absolute(
    if (image.isStill(environment)) image.thumbnailUrl.replace(Regex("-anim(\\.[a-z]+)$"), "$1") else image.thumbnailUrl,
)

/**
 * The images and videos of [messages] in their order, for the media viewer to page through, as the web app's lightbox lists those in
 * the view (lightbox.ts render_lightbox_media_list): files and the previews of video sites, but no audio, and none of the
 * [unsupported] videos, by address. Each with the [Image] it was made from.
 */
internal fun viewerMedia(
    messages: List<Message>,
    environment: ContentEnvironment,
    unsupported: Set<String> = unsupportedVideos,
): List<Pair<Image, ViewerMedia>> {
    val found = ArrayList<Pair<Image, ViewerMedia>>()
    for (message in messages) {
        message.content.blocks.forEachViewerMedia { image ->
            val picture = pictureUrl(image, environment)
            if (image.kind == MediaKind.VIDEO && picture in unsupported) return@forEachViewerMedia true
            found += image to image.toViewer(environment).copy(
                sender = message.senderName,
                spotKey = pictureSpotKey(picture),
                messageId = message.id,
                sentAt = message.sentAt.epochSecond,
            )
            true
        }
    }
    return found
}

/** For the media viewer to show this alone, without the message it's in. */
internal fun Image.toViewer(environment: ContentEnvironment) = ViewerMedia(
    originalUrl,
    name,
    source = viewerSource,
    thumbnail = pictureUrl(this, environment).takeUnless { isLoading },
    kind = kind,
    youTubeId = youTubeId,
    aspect = width?.let { w -> height?.takeIf { it > 0 }?.let { w.toFloat() / it } }?.takeIf { it > 0f },
)

/**
 * The picture the media viewer shows for this image, when it isn't the original. As the web app
 * does, an HEIC original where the phone can show one (Android 9 on) rather than the server's
 * WebP copy.
 */
internal val Image.viewerSource: String?
    get() {
        val ownsHeic = isTranscoded && originalContentType == "image/heic" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        return viewerUrl.takeIf { it != originalUrl && !ownsHeic }
    }

/** Tells of a touch at once, and of its end if it becomes a scroll or a long press ([ContentEnvironment.onMediaTouched]). */
private fun Modifier.tellsTouch(image: Image, onTouched: ((Image?) -> Unit)?): Modifier {
    onTouched ?: return this
    return pointerInput(image, onTouched) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            onTouched(image)
            var isTap = false
            try {
                isTap = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation(PointerEventPass.Initial)
                } != null
            } finally {
                if (!isTap) onTouched(null)
            }
        }
    }
}

/** Whether [message] has images or videos for the viewer. */
internal fun hasViewerMedia(message: Message): Boolean {
    var found = false
    message.content.blocks.forEachViewerMedia {
        found = true
        false
    }
    return found
}

/** Whether it's this very [image] that [message] shows: the same picture can be in two messages. */
internal fun hasThisImage(message: Message, image: Image): Boolean {
    var found = false
    message.content.blocks.forEachViewerMedia {
        found = it === image
        !found
    }
    return found
}

/** Whether the image or video with [spotKey] is in [blocks]. */
internal fun hasMediaAt(blocks: List<Block>, spotKey: String, environment: ContentEnvironment): Boolean {
    var found = false
    blocks.forEachViewerMedia { image ->
        found = pictureSpotKey(image, environment) == spotKey
        !found
    }
    return found
}

/**
 * Calls [action] on each image and video of a message's blocks, in a gallery or in the text,
 * until it returns false.
 */
private fun List<Block>.forEachViewerMedia(action: (image: Image) -> Boolean) {
    var going = true
    fun add(image: Image) {
        if (going) going = action(image)
    }
    fun inlines(list: List<Inline>) {
        for (inline in pictures(list)) add(inline.image)
    }
    fun blocks(list: List<Block>) {
        for (block in list) {
            if (!going) return
            when (block) {
                is Block.Paragraph -> inlines(block.inlines)
                is Block.Heading -> inlines(block.inlines)
                is Block.Quote -> blocks(block.blocks)
                is Block.ItemList -> block.items.forEach(::blocks)
                is Block.Spoiler -> blocks(block.header + block.content)
                is Block.Images -> block.images.forEach(::add)
                is Block.Table -> (listOf(block.header) + block.rows).forEach { row -> row.forEach { inlines(it.inlines) } }
                else -> {}
            }
        }
    }
    blocks(this)
}

/** The key of a picture in [InlineText]'s inline content. */
internal val Inline.Picture.key get() = "picture:${image.change ?: ""}:${image.thumbnailUrl}"

/** Pictures in [inlines], in links and styled text too. */
internal fun pictures(inlines: List<Inline>): List<Inline.Picture> = inlines.flatMap {
    when (it) {
        is Inline.Picture -> listOf(it)
        is Inline.Styled -> pictures(it.children)
        is Inline.Link -> pictures(it.children)
        else -> emptyList()
    }
}

/**
 * Uploaded images that run on with the text (.message-media-inline-image): in the line, with the
 * text beside them at half their height, as tall as a preview or a smaller image's own size, 2px from the text beside
 * them (none before one that starts the paragraph) and 3px from the lines above and below. There
 * is no frame. The line grows to fit, so the text holding them needs no fixed line height.
 */
@Composable
internal fun pictureContent(inlines: List<Inline>, style: TextStyle): Map<String, InlineTextContent> {
    val found = pictures(inlines)
    if (found.isEmpty()) return emptyMap()
    val environment = LocalContentEnvironment.current
    val em = emDp(style)
    // What a placeholder's em is.
    val textSize = em / WEB_EM
    val box = em * (10f * environment.mediaPreviewSize / 100f)
    // The web app lets these run past the text; here they stop short of the screen's edge.
    val limit = (LocalConfiguration.current.screenWidthDp * 0.75f).dp
    return remember(found, environment, em, textSize, box, limit) {
        found.associate { picture ->
            val image = picture.image
            val isStill = image.isStill(environment)
            val natural = naturalSize(image.width ?: 1, image.height ?: 1, box, limit)
            // A still is never smaller than its play button, as in the web app.
            val least = if (isStill) em * PLAY_BUTTON else 0.dp
            val size = DpSize(max(natural.width, least), max(natural.height, least))
            val start = if (inlines.firstOrNull() === picture) 0.dp else em * (2 * WEB_PX)
            val end = em * (2 * WEB_PX)
            val vertical = em * (3 * WEB_PX)
            val placeholder = Placeholder(
                ((size.width + start + end) / textSize).em,
                ((size.height + vertical * 2) / textSize).em,
                PlaceholderVerticalAlign.TextCenter,
            )
            picture.key to InlineTextContent(placeholder) {
                val url = pictureUrl(image, environment)
                val spotKey = pictureSpotKey(url)
                val spot = rememberMorphSpot(spotKey)
                val toShow = LocalPictureToShow.current?.takeIf { it.spotKey == spotKey }
                val landing = rememberLanding(toShow, spotKey)
                val context = LocalPlatformContext.current
                val shown = LocalFirstShown.current
                var missing by remember(url) { mutableStateOf<Int?>(null) }
                val tries = rememberPictureTries(url)
                // Words don't fit in a picture as small as an icon.
                val hasRoom = min(size.width, size.height) >= em * 3
                val open = { spot.open { environment.open(image) } }
                val tap = tries.tap(missing, open)
                val retryLabel = stringResource(R.string.retry)
                Box(
                    Modifier
                        .pictureToShow(toShow)
                        .triedAgain(tries)
                        // Opaque, as the mark of the text around it is behind this too.
                        .background(
                            image.changeColor()?.compositeOver(ZulixTheme.colors.messageBackground)
                                ?: if (missing != null || tries.isFailed || tries.isAgain) frameColor() else Color.Transparent,
                        )
                        .padding(start = start, end = end, top = vertical, bottom = vertical)
                        .holds { if (missing == null) environment.held(image) else environment.heldMissing(image) },
                ) {
                    key(tries.number) {
                        AsyncImage(
                            remember(url, image.isLoading) {
                                url.takeUnless { image.isLoading }?.let {
                                    ImageRequest.Builder(context).data(it).untilShown(shown).landing(landing).build()
                                }
                            },
                            contentDescription = listOfNotNull(
                                image.described(image.name.ifEmpty { stringResource(R.string.image) }),
                                missing?.takeUnless { hasRoom }?.let { stringResource(it) },
                                if (tries.isFailed && missing == null) stringResource(R.string.picture_failed) else null,
                            ).joinToString(". "),
                            contentScale = ContentScale.Fit,
                            onSuccess = {
                                tries.onSuccess()
                                spot.cacheKey = it.result.memoryCacheKey
                            },
                            onError = {
                                missing = missingReason(it.result, url, environment)
                                if (missing == null && !image.isLoading) tries.onError(it.result.throwable)
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .morphSpot(spot)
                                .tapArea(tap)
                                .clickable(tap != null, onClickLabel = retryLabel.takeIf { tries.isFailed }) { tap?.invoke() },
                        )
                    }
                    if (missing == null) TryAgain(tries, size, em, Modifier.fillMaxSize())
                    missing?.takeIf { hasRoom }?.let { MissingPicture(it, Modifier.fillMaxSize()) }
                    if (isStill && missing == null && !tries.isFailed && !tries.isAgain) {
                        Box(Modifier.matchParentSize(), Alignment.Center) { PlayButton(em) }
                    }
                }
            }
        }
    }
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
    val inset = quoteBarInset()
    val bar = quoteBarWidth()
    val padding = em * (5 * WEB_PX)
    val thumbnail = em * 7
    var titleLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(
        Modifier
            .wholePart()
            .quoteBar(colors.line, inset, bar)
            .padding(start = inset + bar)
            .leavesLongPress()
            .clip(MaterialTheme.shapes.small)
            .clickable { environment.onOpenLink(preview.url) }
            .padding(padding)
            .heightIn(min = thumbnail),
        horizontalArrangement = Arrangement.spacedBy(padding),
    ) {
        preview.imageUrl?.let {
            val tries = rememberPictureTries(it)
            key(tries.number) {
                AsyncImage(
                    request(environment.absolute(it)),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.triedAgain(tries).size(thumbnail),
                    onSuccess = { tries.onSuccess() },
                    onError = { tries.onError(it.result.throwable) },
                )
            }
        }
        val base = LocalTextStyle.current
        val title = base.copy(fontSize = base.fontSize * 1.2f, lineHeight = base.lineHeight * 1.2f)
        Column(Modifier.offset(y = -(em * 1.2f * 0.2976f))) {
            if (preview.title.isNotEmpty()) {
                Text(
                    AnnotatedString(preview.title).selectable(),
                    // The link's text. The rest opens it too, but isn't text of its own.
                    Modifier.holds { at -> if (titleLayout?.hasTextAt(at) == true) environment.held(preview) else null },
                    color = colors.link,
                    style = title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { titleLayout = it },
                )
            }
            if (preview.description.isNotEmpty()) {
                Text(AnnotatedString(preview.description).selectable(), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Audio, where the web app shows the browser's player and a download button
 * (templates/markdown_audio.hbs): play and pause, the time, a bar to see and change where it
 * is, and the download button, which opens the file as other uploads open.
 */
@Composable
internal fun AudioPlayer(media: Block.Media) {
    val environment = LocalContentEnvironment.current
    val context = LocalContext.current
    val playback = remember { AudioPlayback.get(context) }
    val colors = ZulixTheme.colors
    val played = MaterialTheme.colorScheme.primary
    val url = environment.absolute(media.url)
    val state by playback.state.collectAsStateWithLifecycle()
    val isThis = state.url == url
    var headerDuration by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(url) { headerDuration = playback.duration(url) ?: 0 }
    var position by remember(url) { mutableIntStateOf(0) }
    val isAtRest = isAtRest()
    LaunchedEffect(isThis, state.isPlaying, isAtRest) {
        if (!isThis) {
            position = 0
        } else if (!isAtRest) {
            while (true) {
                position = playback.position
                if (!state.isPlaying) break
                delay(200)
            }
        }
    }
    val duration = if (isThis && state.duration > 0) state.duration else headerDuration
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val small = MessageStyles.small.copy(
        fontFeatureSettings = "tnum",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.wholePart().leavesLongPress(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .widthIn(max = 320.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.messageButton)
                .semantics { contentDescription = media.title },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                if (isThis && state.isPreparing) {
                    WhileAwake { CircularProgressIndicator(Modifier.size(18.dp), color = played, strokeWidth = 2.dp) }
                } else {
                    val playing = isThis && state.isPlaying
                    AudioButton(
                        if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                        stringResource(if (playing) R.string.audio_pause else R.string.audio_play),
                        onClick = { playback.toggle(url) },
                    )
                }
            }
            // Not the message's text, and as it changes while playing, it would clear the selection.
            DisableSelection {
                Text(
                    if (isThis && state.failed) {
                        stringResource(R.string.audio_failed)
                    } else {
                        "${playerTime(position)} / ${if (duration > 0) playerLength(duration) else "-:--"}"
                    },
                    style = small,
                    maxLines = 1,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .widthIn(min = 48.dp)
                    .height(40.dp)
                    .padding(horizontal = 12.dp)
                    .pointerInput(url) {
                        detectTapGestures { tap -> playback.seek(url, tap.x / size.width) }
                    }
                    .drawBehind {
                        val height = 4.dp.toPx()
                        val top = (size.height - height) / 2
                        drawRect(small.color.copy(alpha = 0.3f), Offset(0f, top), Size(size.width, height))
                        val filled = size.width * fraction
                        val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - filled
                        drawRect(played, Offset(x, top), Size(filled, height))
                    },
            )
        }
        AudioButton(
            R.drawable.ic_download,
            stringResource(R.string.audio_download),
            onClick = { environment.onOpenLink(media.url) },
        )
    }
}

/** With a smaller icon than Material's, on a line of text. */
@Composable
private fun AudioButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) =
    IconButton(onClick) { AppIcon(icon, size = 20.dp, tint = MaterialTheme.colorScheme.primary, contentDescription = label) }
