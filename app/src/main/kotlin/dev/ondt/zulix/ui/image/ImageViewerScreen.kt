package dev.ondt.zulix.ui.image

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.data.ImageDownloads
import dev.ondt.zulix.ui.DarkSystemBars
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.ViewerImage
import dev.ondt.zulix.ui.components.AppIconButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The images of a view, to swipe between, as the web app's lightbox pages through every image in
 * the view. Each is fitted between the top bar and the system's navigation bar, to zoom (up to
 * [Zoom.MAX]) and pan; zoomed, its edges stop at the bars, so all of it can be seen, and a swipe
 * pages on only from an edge. A tap hides the bars, the system's too, and gives the picture the
 * whole screen; another brings them back. The top bar names the image and who sent it, and has
 * the lightbox's Reset zoom (while zoomed), Download and Open.
 *
 * Opened from a picture in a message, it grows out of it ([LocalEntryMorph]): the picture moves
 * and resizes between its place in the message and its place here while the black around it and
 * the title bar fade, and it shows the picture already loaded for the message until its own is.
 * Going back, it shrinks into the picture of the image it shows then, if that's on the screen
 * below, and leaves without one otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImageViewerScreen(
    images: List<ViewerImage>,
    index: Int,
    absolute: (String) -> String,
    onBack: () -> Unit,
    onOpenExternally: (ViewerImage) -> Unit,
) {
    val morph = LocalEntryMorph.current
    // What it opened from, before it's told to shrink into another picture.
    val opened = remember { morph?.let { Opened(it.cacheKey, it.aspect) } }
    val start = index.coerceIn(0, (images.size - 1).coerceAtLeast(0))
    val pager = rememberPagerState(initialPage = start) { images.size }
    val current = pager.currentPage
    val image = images.getOrNull(current)
    val zooms = remember { mutableStateMapOf<Int, Zoom>() }
    val aspects = remember { mutableStateMapOf<Int, Float>() }
    val scope = rememberCoroutineScope()
    val zoomSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val zooming = remember { arrayOfNulls<Job>(1) }
    val setZoom = { page: Int, zoom: Zoom ->
        zooming[0]?.cancel()
        zooms[page] = zoom
    }
    val animateZoom = { page: Int, target: Zoom ->
        zooming[0]?.cancel()
        val from = zooms[page] ?: Zoom()
        zooming[0] = scope.launch { animate(0f, 1f, animationSpec = zoomSpec) { fraction, _ -> zooms[page] = from.lerp(target, fraction) } }
    }
    // A page swiped away is fitted again.
    LaunchedEffect(pager.settledPage) { zooms.keys.filter { it != pager.settledPage }.forEach(zooms::remove) }
    // Going back shrinks into the picture of the image shown.
    LaunchedEffect(morph, current, aspects[current]) {
        if (morph == null || image == null) return@LaunchedEffect
        if (current == start) morph.shrinksInto(null, 0f) else morph.shrinksInto(image.spotKey ?: NoSpot, aspects[current] ?: 1f)
    }

    val barLayer = rememberGraphicsLayer()
    var barsHidden by rememberSaveable { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    // 1 with the bars, 0 without. Read only in layout and drawing, so the screen isn't composed
    // again for every frame of it.
    val bars = animateFloatAsState(if (barsHidden) 0f else 1f, motion.defaultSpatialSpec(), label = "bars")
    // The bars' room whether they show or not, so it doesn't change as the system's come and go.
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    DarkSystemBars()
    // Back to the screen below with its system bars, already on the way there.
    SystemBarsHidden(barsHidden && !(morph != null && morph.isRunning && !morph.isOpening))

    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val saved = stringResource(R.string.image_saved)
    val notSaved = stringResource(R.string.image_save_failed)

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = morph?.progress ?: 1f) }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 16.dp, beyondViewportPageCount = 1) { page ->
            val shown = images[page]
            ImagePage(
                url = absolute(shown.url),
                title = shown.title,
                placeholder = opened?.cacheKey?.takeIf { page == start },
                fallbackAspect = opened?.aspect?.takeIf { page == start },
                zoom = zooms[page] ?: Zoom(),
                onZoom = { setZoom(page, it) },
                onAnimateZoom = { animateZoom(page, it) },
                morph = morph,
                // Read while drawing: the pager doesn't compose its pages again for this.
                isCurrent = { pager.currentPage == page },
                bars = bars,
                insets = insets,
                onTap = { barsHidden = !barsHidden },
                onAspect = { aspects[page] = it },
            )
        }
        TopAppBar(
            title = {
                Column {
                    Text(image?.title?.ifEmpty { null } ?: stringResource(R.string.image), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sender = image?.sender
                    val under = when {
                        images.size > 1 && sender != null -> stringResource(
                            R.string.image_sender_position,
                            sender,
                            current + 1,
                            images.size,
                        )

                        images.size > 1 -> stringResource(R.string.image_position, current + 1, images.size)

                        else -> sender
                    }
                    if (under != null) {
                        Text(
                            under,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            modifier = Modifier
                .graphicsLayer {
                    val shown = bars.value
                    translationY = -size.height * (1f - shown)
                    alpha = shown.coerceIn(0f, 1f)
                }
                .fadingWith(morph, barLayer),
            navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack, tint = Color.White) },
            actions = {
                // The lightbox's Reset zoom, while there's a zoom to reset; a double tap does the same.
                AnimatedVisibility(
                    (zooms[current]?.scale ?: Zoom.MIN) > Zoom.MIN,
                    enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                    exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                ) {
                    AppIconButton(
                        R.drawable.ic_zoom_in_map,
                        stringResource(R.string.reset_zoom),
                        { animateZoom(current, Zoom()) },
                        tint = Color.White,
                    )
                }
                if (ImageDownloads.canSave && image != null) {
                    AppIconButton(R.drawable.ic_download, stringResource(R.string.audio_download), {
                        scope.launch {
                            val done = ImageDownloads.save(context, absolute(image.url), image.title)
                            snackbar.showSnackbar(if (done) saved else notSaved)
                        }
                    }, tint = Color.White)
                }
                AppIconButton(
                    R.drawable.ic_external_link,
                    stringResource(R.string.open_in_browser),
                    { image?.let(onOpenExternally) },
                    tint = Color.White,
                )
            },
            windowInsets = insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Black.copy(alpha = 0.5f),
                titleContentColor = Color.White,
                navigationIconContentColor = Color.White,
                actionIconContentColor = Color.White,
            ),
        )
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        )
    }
}

/**
 * One image, fitted into the room the bars leave ([bars] of [insets] and the top bar), zoomed by
 * [zoom]. It moves with [morph], the screen's transform, while it's the page shown ([isCurrent]).
 */
@Composable
private fun ImagePage(
    url: String,
    title: String,
    placeholder: MemoryCache.Key?,
    fallbackAspect: Float?,
    zoom: Zoom,
    onZoom: (Zoom) -> Unit,
    onAnimateZoom: (Zoom) -> Unit,
    morph: EntryMorph?,
    isCurrent: () -> Boolean,
    bars: State<Float>,
    insets: WindowInsets,
    onTap: () -> Unit,
    onAspect: (Float) -> Unit,
) {
    var room by remember { mutableStateOf(IntSize.Zero) }
    val place = remember { Place() }
    val context = LocalPlatformContext.current
    val request = remember(url, placeholder) {
        ImageRequest.Builder(context).data(url).apply { placeholder?.let { placeholderMemoryCacheKey(it) } }.build()
    }
    var state by remember(request) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    // Until the picture's own size is known, the one it grows from, then the whole room.
    val intrinsic = state.painter?.intrinsicSize?.takeIf { it.isSpecified }
        ?: fallbackAspect?.takeIf { it > 0f }?.let { Size(it, 1f) } ?: Size.Unspecified
    LaunchedEffect(intrinsic) { if (intrinsic.isSpecified && intrinsic.height > 0f) onAspect(intrinsic.width / intrinsic.height) }
    val pictureSize = fit(intrinsic, room.toSize()).size
    val latest by rememberUpdatedState(zoom)
    val picture by rememberUpdatedState(pictureSize)
    // The limits change when the picture's own size arrives after a zoom on the fallback, and as
    // the bars come and go.
    LaunchedEffect(pictureSize, room) {
        val kept = latest.within(room.toSize(), pictureSize)
        if (kept != latest) onZoom(kept)
    }

    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = title.ifEmpty { stringResource(R.string.image) },
            contentScale = ContentScale.Fit,
            onState = { state = it },
            modifier = Modifier
                .fillMaxSize()
                // On the whole page, so the bars' room takes gestures too, moved into the room's
                // pixels below. Before the zoom, so they come in the screen's pixels, as the zoom
                // moves the picture by: it stays under the fingers.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { onAnimateZoom(latest.toggled(room.toSize(), picture, it - place.origin)) },
                    )
                }
                .pointerInput(Unit) {
                    detectZoomAndPan(
                        owns = { pan -> !latest.leavesSideways(room.toSize(), picture, pan) },
                        onGesture = { centroid, pan, change ->
                            onZoom(latest.transformed(room.toSize(), picture, centroid - place.origin, pan, change))
                        },
                    )
                }
                .layout { measurable, constraints ->
                    val shown = bars.value.coerceIn(0f, 1f)
                    val left = (insets.getLeft(this, layoutDirection) * shown).roundToInt()
                    val top = ((insets.getTop(this) + TopAppBarDefaults.TopAppBarExpandedHeight.toPx()) * shown).roundToInt()
                    val right = (insets.getRight(this, layoutDirection) * shown).roundToInt()
                    val bottom = (insets.getBottom(this) * shown).roundToInt()
                    val width = (constraints.maxWidth - left - right).coerceAtLeast(0)
                    val height = (constraints.maxHeight - top - bottom).coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        place.origin = Offset(left.toFloat(), top.toFloat())
                        placeable.place(left, top)
                    }
                }
                .onPlaced { place.coordinates = it }
                .onSizeChanged { room = it }
                .drawWithContent {
                    val moving = morph?.takeIf { isCurrent() }?.let { morph ->
                        val progress = morph.progress
                        val coordinates = place.coordinates
                        if (progress >= 1f || coordinates == null) {
                            null
                        } else {
                            morph.spotIn(coordinates)?.let { spot -> Morphed(spot, morph.aspect, progress) }
                        }
                    }
                    if (moving == null) return@drawWithContent drawContent()
                    // Where the picture is with the zoom below, and where it's drawn instead.
                    val fitted = fit(Size(moving.aspect, 1f), this.size)
                    val zoomed = Rect(zoom.onScreen(fitted.topLeft, this.size), fitted.size * zoom.scale)
                    val now = lerp(moving.spot, zoomed, moving.progress)
                    val scaleX = now.width / zoomed.width
                    val scaleY = now.height / zoomed.height
                    withTransform({
                        translate(now.left - zoomed.left * scaleX, now.top - zoomed.top * scaleY)
                        this.scale(scaleX, scaleY, Offset.Zero)
                    }) { this@drawWithContent.drawContent() }
                }
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
        )
        when (val shown = state) {
            // With the message's picture to show while loading, that's enough.
            is AsyncImagePainter.State.Loading -> if (shown.painter == null) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) }
            }

            is AsyncImagePainter.State.Error ->
                Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.image_failed), color = Color.White) }

            else -> {}
        }
    }
}

/**
 * Pinches and drags, as detectTransformGestures has them, but a drag past the touch slop that
 * [owns] turns down is left to the pager around: that's how a page is swiped away, fitted or from
 * an edge. Two fingers zooming always belong here.
 */
private suspend fun PointerInputScope.detectZoomAndPan(
    owns: (pan: Offset) -> Boolean,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    val slop = viewConfiguration.touchSlop
    var zoomed = 1f
    var panned = Offset.Zero
    var decided = false
    var owned = false
    do {
        val event = awaitPointerEvent()
        // The pager took it, or a tap.
        if (event.changes.any { it.isConsumed }) break
        val zoom = event.calculateZoom()
        val pan = event.calculatePan()
        if (!owned) {
            zoomed *= zoom
            panned += pan
            val fingers = event.changes.count { it.pressed }
            if (fingers > 1 && abs(1 - zoomed) * event.calculateCentroidSize(useCurrent = false) > slop) {
                owned = true
            } else if (!decided && panned.getDistance() > slop) {
                decided = true
                owned = owns(panned)
            }
        }
        if (owned) {
            if (zoom != 1f || pan != Offset.Zero) onGesture(event.calculateCentroid(useCurrent = false), pan, zoom)
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
}

/** What the viewer opened from: the picture in Coil's memory cache, and its width over its height. */
private class Opened(val cacheKey: MemoryCache.Key?, val aspect: Float)

/** A spot no picture has, to leave without shrinking into one. */
private object NoSpot

/**
 * Hides the system bars while [hidden]; a swipe from the edge shows them for a moment. Leaving
 * the screen brings them back.
 */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(controller, hidden) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(controller) {
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/**
 * Fades with how open the viewer is. In drawing, as that's when the transform knows whether it
 * has a picture to grow from.
 */
private fun Modifier.fadingWith(morph: EntryMorph?, layer: GraphicsLayer) = if (morph == null) {
    this
} else {
    drawWithContent {
        val alpha = morph.progress
        if (alpha >= 1f) return@drawWithContent drawContent()
        layer.record { this@drawWithContent.drawContent() }
        layer.alpha = alpha
        drawLayer(layer)
    }
}

/**
 * The picture's room on its page: its place, inside the back gesture's layer, for the spot to be
 * found in, and its top left corner on the screen, for the gestures.
 */
private class Place {
    var coordinates: LayoutCoordinates? = null
    var origin = Offset.Zero
}

private class Morphed(val spot: Rect, val aspect: Float, val progress: Float)
