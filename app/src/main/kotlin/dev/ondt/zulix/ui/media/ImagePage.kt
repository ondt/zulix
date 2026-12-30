package dev.ondt.zulix.ui.media

import android.content.ClipData
import android.graphics.RectF
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntSize
import androidx.compose.ui.unit.toSize
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.sendsLoginTo
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DownloadProgress
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.components.CenteredLoadingIndicator
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.file
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

/**
 * One image in the viewer.
 */
@Composable
internal fun ImagePage(
    place: Place,
    url: String,
    /** The feed's small picture, shown until the full one is loaded. */
    thumbnail: String?,
    /** Whether to load the full picture now. A download under way ends with it, unless it's almost done. */
    loadsFull: Boolean,
    /** Whether it's being loaded already, for the filmstrip that was held here, so that the page only waits for it. */
    awaitsFull: Boolean,
    /** Whether the pager rests at it, rather than at another page or on the way from here to one. */
    isSettled: Boolean,
    /** Whether the server is out of reach. */
    isWaiting: Boolean,
    title: String,
    placeholder: MemoryCache.Key?,
    fallbackAspect: Float?,
    /** Not for reading in composition, as it changes in each frame of a pinch. */
    zoom: () -> Zoom,
    onZoom: (Zoom) -> Unit,
    onAnimateZoom: (Zoom) -> Unit,
    isCurrent: () -> Boolean,
    frame: ViewerFrame,
    onAspect: (Float) -> Unit,
    /** The picture's key in Coil's memory cache, once it's loaded. */
    onPicture: (MemoryCache.Key) -> Unit,
    /** The full picture shows. */
    onFull: (SuccessResult) -> Unit,
    /** Something shows now, or never will. */
    onReady: () -> Unit,
) {
    val morph = frame.morph
    val room = place.room
    val context = LocalPlatformContext.current
    val description = title.ifEmpty { stringResource(R.string.image) }
    var wantsFull by remember(url) { mutableStateOf(loadsFull) }
    // How often it was tried again after a failure, by hand or as the connection came back.
    var attempt by remember(url) { mutableIntStateOf(0) }
    val request = remember(url, placeholder, thumbnail, wantsFull, attempt) {
        if (!wantsFull) return@remember null
        ImageRequest.Builder(context).data(url).apply {
            placeholder?.let { placeholderMemoryCacheKey(it) }
            // Over the small picture, which goes as soon as this one is there.
            if (thumbnail != null) crossfade(false)
        }.build()
    }
    var state by remember(request) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val thumbnailRequest = remember(thumbnail, attempt) {
        thumbnail?.let { ImageRequest.Builder(context).data(it).crossfade(false).build() }
    }
    var thumbnailState by remember(thumbnailRequest) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val full = (state as? AsyncImagePainter.State.Success)?.result
    LaunchedEffect(url, isWaiting) {
        if (!isWaiting && (state is AsyncImagePainter.State.Error || thumbnailState is AsyncImagePainter.State.Error)) attempt++
    }
    val hasFull = full != null
    val bytes by remember(url) { DownloadProgress.watch(url) }.collectAsState(null)
    LaunchedEffect(loadsFull) {
        if (loadsFull) {
            wantsFull = true
        } else if (!hasFull && bytes?.isAlmostDone != true) {
            wantsFull = false
        }
    }
    val latestZoom by rememberUpdatedState(zoom)
    val isZoomed by remember { derivedStateOf { latestZoom().scale > Zoom.MIN } }
    val sharp = rememberSharpPicture(url, full, zoom, isZoomed, place, isSettled)
    val hasThumbnail = thumbnailState is AsyncImagePainter.State.Success
    // Until the picture's own size is known, the small picture's, the one it grows from, then the whole room.
    val intrinsic = (state.painter ?: thumbnailState.painter)?.intrinsicSize?.takeIf { it.isSpecified }
        ?: fallbackAspect?.takeIf { it > 0f }?.let { Size(it, 1f) } ?: Size.Unspecified
    LaunchedEffect(intrinsic) { if (intrinsic.isSpecified && intrinsic.height > 0f) onAspect(intrinsic.width / intrinsic.height) }
    val pictureSize = fit(intrinsic, room.toSize()).size
    // The notice's height under the picture, 0 without one, and the room kept for it, which
    // grows and shrinks with it so the picture doesn't jump.
    var noticeHeight by remember(url) { mutableIntStateOf(0) }
    val noticeRoom = animateFloatAsState(
        noticeHeight.toFloat(),
        MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "notice",
    )
    val picture by rememberUpdatedState(pictureSize)
    SideEffect { place.picture = pictureSize }
    // The limits change when the picture's own size arrives after a zoom on the fallback, and as
    // the bars come and go.
    LaunchedEffect(pictureSize, room) {
        val now = latestZoom()
        val kept = now.within(room.toSize(), pictureSize)
        if (kept != now) onZoom(kept)
    }

    Box(Modifier.fillMaxSize()) {
        PagePicture(
            frame,
            place,
            description,
            zoom,
            isCurrent,
            onDoubleTap = { onAnimateZoom(latestZoom().toggled(room.toSize(), picture, it - place.origin)) },
            notice = { noticeRoom.value },
        ) {
            // Coil takes the same request again for the one that failed.
            key(attempt) {
                if (thumbnailRequest != null && !hasFull) {
                    AsyncImage(
                        model = thumbnailRequest,
                        contentDescription = null,
                        contentScale = WholePixelFit,
                        onState = { thumbnailState = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (request != null) {
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = WholePixelFit,
                        onState = {
                            state = it
                            if (it is AsyncImagePainter.State.Success) {
                                it.result.memoryCacheKey?.let(onPicture)
                                onFull(it.result)
                            }
                        },
                        modifier = Modifier.fillMaxSize().drawWithContent {
                            // Scaled far down, as on the way into the message, the sharp one would flicker.
                            val isShrinking = morph?.isRunning == true
                            if (sharp == null || !isZoomed || isShrinking) return@drawWithContent drawContent()
                            // Exactly where the picture it replaces is drawn, rounded as Coil does: half
                            // a pixel here is 8 at the largest zoom.
                            val fitted = fit(intrinsic, size).size
                            val at = Alignment.Center.align(fitted.roundToIntSize(), size.roundToIntSize(), layoutDirection)
                            when (sharp) {
                                is Sharp.Whole -> translate(at.x.toFloat(), at.y.toFloat()) { with(sharp.painter) { draw(fitted) } }

                                is Sharp.Part -> translate(at.x.toFloat(), at.y.toFloat()) {
                                    with(sharp.part) {
                                        drawOver(fitted) {
                                            translate(-at.x.toFloat(), -at.y.toFloat()) { this@drawWithContent.drawContent() }
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
        // Something to see: the full picture, the small one, or the message's while loading.
        val isDrawn = hasFull || hasThumbnail || state.painter != null
        val error = (state as? AsyncImagePainter.State.Error)?.result
        val realmUrl = LocalContentEnvironment.current.realmUrl
        val refusal = remember(error, realmUrl) { error?.let { uploadRefusal(it, realmUrl) } }
        val isGone = refusal == 404
        val latestOnReady by rememberUpdatedState(onReady)
        LaunchedEffect(isDrawn || error != null) { if (isDrawn || error != null) latestOnReady() }
        // The full picture taking a while over the small one is worth a line only after a moment.
        var isLate by remember(request, awaitsFull) { mutableStateOf(false) }
        LaunchedEffect(request, awaitsFull) {
            delay(STATUS_DELAY_MILLIS)
            isLate = true
        }
        val isMoving = morph?.isRunning == true
        when {
            error != null && !isDrawn -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(
                            when (refusal) {
                                404 -> R.string.image_gone
                                403 -> R.string.upload_no_access
                                else -> R.string.image_failed
                            },
                        ),
                        Modifier.padding(horizontal = 32.dp),
                        color = OnPicture.text,
                        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                        textAlign = TextAlign.Center,
                    )
                    // These say all there is to say; the status and path only for the unexpected.
                    if (refusal == null) {
                        FailureCause(remember(error) { failureCause(error) })
                        TextButton({ attempt++ }) { Text(stringResource(R.string.retry), color = OnPicture.text) }
                    }
                }
            }

            error != null -> Notice(
                frame,
                room = noticeRoom,
                onHeight = { noticeHeight = it },
            ) {
                Text(
                    stringResource(if (isGone) R.string.image_preview_gone else R.string.image_full_failed),
                    color = OnPicture.quietText,
                    style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                    textAlign = TextAlign.Center,
                )
                if (!isGone) FailureCause(remember(error) { failureCause(error) })
            }

            hasFull -> {}

            else -> {
                val isLoading = !isDrawn && !isMoving
                if (isLoading) Box(Modifier.fillMaxSize(), Alignment.Center) { CenteredLoadingIndicator(color = OnPicture.text) }
                if ((request != null || awaitsFull) && (!isDrawn || isLate) && !isMoving) {
                    StatusLine(frame) {
                        Text(
                            loadingText(bytes, isWaiting = isWaiting && bytes == null, full = isDrawn),
                            Modifier.loadingSemantics(),
                            color = OnPicture.quietText,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            // The second one is empty until something arrives, so that the first stays in place.
                            minLines = 2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Whether a page that's left lets the download end rather than having all of it again later. */
private val DownloadProgress.Bytes.isAlmostDone get() = total != null && received >= 0.8f * total

/** What a zoomed page shows in more detail than the picture fitted to the screen: all of it, or a part. */
private sealed interface Sharp {
    class Whole(val painter: Painter) : Sharp

    class Part(val part: PicturePart) : Sharp
}

/**
 * The picture at [url] in more detail, to zoom into, or null for the one fitted to the screen
 * ([full]) to stay. It's loaded only once you zoom in and goes when the pager leaves the page, and
 * Coil's memory cache doesn't keep it. Its file is in Coil's disk cache by then.
 *
 * A picture of up to [MAX_WHOLE_SIDE] on a side is loaded whole, so that it's sharp wherever it's
 * moved. Of a larger one, only the part on the screen is, again and again as you move, one decode at
 * a time and always for where you're then ([PictureParts]).
 *
 * One Android decodes no parts of is loaded whole, scaled down to that size by Coil. If it can't be
 * loaded, or it was no larger, the fitted one stays. So does a moving one, which would start over and
 * is drawn sharp anyway.
 */
@Composable
private fun rememberSharpPicture(
    url: String,
    full: SuccessResult?,
    zoom: () -> Zoom,
    isZoomed: Boolean,
    place: Place,
    isSettled: Boolean,
): Sharp? {
    val context = LocalPlatformContext.current
    val latestZoom by rememberUpdatedState(zoom)
    // Kept when zoomed out again, until the page is left.
    var isWanted by remember(url, isSettled) { mutableStateOf(false) }
    LaunchedEffect(url, isSettled, isZoomed) { if (isSettled && isZoomed) isWanted = true }
    val loads = isWanted && full != null && full.isSampled && full.image is BitmapImage
    var sharp by remember(url, loads) { mutableStateOf<Sharp?>(null) }
    LaunchedEffect(url, loads) {
        if (!loads) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val parts = PictureParts.open(loader, url)
        try {
            if (parts == null || maxOf(parts.size.width, parts.size.height) <= MAX_WHOLE_SIDE) {
                sharp = loadWhole(context, loader, url)
                // A 16-bit one may be too large to draw whole.
                if (sharp != null || parts == null) return@LaunchedEffect
            }
            var part: PicturePart? = null
            snapshotFlow { latestZoom().let { it to place.visible(it, parts.size) } }.conflate().collect { (at, visible) ->
                val density = visible.width() / place.page.width
                if (sharp is Sharp.Whole || at.scale <= Zoom.MIN || part?.covers(visible, density) == true) return@collect
                val next = withContext(PictureParts.thread) { runCatching { parts.decode(visible, density) }.getOrNull() }
                val last = part
                if (next == null) {
                    if (last == null) sharp = loadWhole(context, loader, url)
                    return@collect
                }
                part = next
                sharp = Sharp.Part(next)
                // The last one may still be on its way to the screen.
                repeat(2) { withFrameNanos {} }
                last?.recycle()
            }
        } finally {
            if (parts != null) withContext(NonCancellable + PictureParts.thread) { parts.close() }
        }
    }
    return sharp
}

private suspend fun loadWhole(context: PlatformContext, loader: ImageLoader, url: String): Sharp.Whole? {
    val request = ImageRequest.Builder(context).data(url).size(coil3.size.Size.ORIGINAL).memoryCachePolicy(CachePolicy.DISABLED).build()
    val image = (loader.execute(request) as? SuccessResult)?.image
    return image?.takeIf { it.size <= MAX_DRAWN_BYTES }?.let { Sharp.Whole(it.asPainter(context)) }
}

/** What the page shows of a picture of [size] at [zoom], in the picture's pixels: also what's under the bars. */
private fun Place.visible(zoom: Zoom, size: Size): RectF {
    val room = room.toSize()
    val fitted = fit(size, room)
    val perPixel = size.width / (fitted.width * zoom.scale)
    val corner = zoom.onScreen(fitted.topLeft, room) + origin
    return RectF(-corner.x, -corner.y, page.width - corner.x, page.height - corner.y).apply {
        set(left * perPixel, top * perPixel, right * perPixel, bottom * perPixel)
    }
}

/** What's loading, and how much of it has arrived, on a line below. */
@Composable
private fun loadingText(bytes: DownloadProgress.Bytes?, isWaiting: Boolean, full: Boolean): String {
    if (isWaiting) return stringResource(R.string.image_waiting_network)
    val context = LocalContext.current
    val received = bytes?.received?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
    val total = bytes?.total?.let { Formatter.formatShortFileSize(context, it) }
    return when {
        received != null && total != null ->
            stringResource(if (full) R.string.image_loading_full_of else R.string.image_loading_of, received, total)

        received != null -> stringResource(if (full) R.string.image_loading_full_received else R.string.image_loading_received, received)

        else -> stringResource(if (full) R.string.image_loading_full else R.string.image_loading)
    }
}

/** 404 when [result] is an upload your own server no longer has, 403 when it's one you may not see, or null. */
private fun uploadRefusal(result: ErrorResult, realmUrl: String): Int? = (result.throwable as? HttpException)?.response?.code?.takeIf {
    (it == 404 || it == 403) && (result.request.data as? String)?.let { url -> sendsLoginTo(url, realmUrl) } == true
}

/**
 * Why an image didn't load, small and grey under the error, to report from a phone without adb. Only
 * with [DebugOption.IMAGE_ERRORS] on. A long press copies it.
 */
@Composable
private fun FailureCause(cause: String) {
    if (DebugOption.IMAGE_ERRORS !in LocalDebugOptions.current) return
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    Text(
        cause,
        Modifier
            .padding(horizontal = 32.dp, vertical = 8.dp)
            .pointerInput(cause) {
                detectTapGestures(onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(cause, cause))) }
                    // Android 13 and later show that something was copied themselves.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                })
            },
        style = MaterialTheme.typography.bodySmall,
        color = OnPicture.quietText,
        textAlign = TextAlign.Center,
    )
}

/**
 * The cause of [result] over the address's path, on two lines: "HTTP 404" and
 * "/user_uploads/2/ab/x.png", or the exception's class and message instead of the status
 * ("UnknownHostException: Unable to resolve host …"). Only the path: its query may carry a signed
 * token. Never headers.
 */
private fun failureCause(result: ErrorResult): String {
    val error = result.throwable
    val cause = if (error is HttpException) {
        "HTTP ${error.response.code}"
    } else {
        val message = error.message?.lineSequence()?.firstOrNull()?.replace(Regex("""\?\S*"""), "")?.take(200)
        listOfNotNull(error::class.java.simpleName, message?.takeIf { it.isNotBlank() }).joinToString(": ")
    }
    val path = (result.request.data as? String)?.let { runCatching { URI(it).rawPath }.getOrNull() }
    return listOfNotNull(cause, path?.takeIf { it.isNotEmpty() }).joinToString("\n")
}

/** How long the full picture may take over the small one before a line says it's loading. */
private const val STATUS_DELAY_MILLIS = 500L

/** The most pixels Coil lets a bitmap's side have. A picture this large takes 64 MB. */
private const val MAX_WHOLE_SIDE = 4096

/** Android refuses to draw a larger bitmap, and throws. Only a 16-bit picture gets there. */
private const val MAX_DRAWN_BYTES = 100L * 1024 * 1024
