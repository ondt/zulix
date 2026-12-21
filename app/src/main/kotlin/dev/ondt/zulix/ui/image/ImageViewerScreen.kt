package dev.ondt.zulix.ui.image

import android.animation.ValueAnimator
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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.data.ImageDownloads
import dev.ondt.zulix.ui.DarkSystemBars
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ViewerImage
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.viewerImages
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The images of a view, to swipe between. Opened from a feed, it's a second view of that feed
 * ([ImageViewerViewModel]): its images are those of the feed's messages, and more come at an
 * end as you near it, with a quiet line on a page of its own past the end while they load.
 * Swiping takes the feed along, so that going back shows the image you were at. The web app's
 * lightbox only pages through the messages it has drawn. Each image is fitted between the top
 * bar and the system's navigation bar, to zoom (up to [Zoom.MAX]) and pan; zoomed, its edges stop
 * at the bars, so all of it can be seen, and a swipe pages on only from an edge. Fitted, a drag
 * that starts more up or down than sideways moves the picture with the finger while the black and
 * the bars fade; let go far enough or fast enough that way and the viewer closes, shrinking the
 * picture from there into its place below, else it springs back. Zoomed, drags only pan. A tap
 * hides the bars, the system's too, and gives the picture the whole screen; another brings them
 * back. The top bar names the image and who sent it, and has the lightbox's Reset zoom (while
 * zoomed), Download and Open.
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
    screen: Screen.ImageViewer,
    absolute: (String) -> String,
    onBack: () -> Unit,
    onOpenExternally: (ViewerImage) -> Unit,
    viewModel: ImageViewerViewModel =
        hiltViewModel<ImageViewerViewModel, ImageViewerViewModel.Factory>(key = screen.toString()) { it.create(screen) },
) {
    val morph = LocalEntryMorph.current
    // What it opened from, before it's told to shrink into another picture.
    val opened = remember { morph?.let { Opened(it.cacheKey, it.aspect) } }
    val environment = LocalContentEnvironment.current
    val gallery by viewModel.gallery.collectAsStateWithLifecycle()
    val status by (viewModel.status ?: remember { MutableStateFlow(ConnectionStatus.LIVE) }).collectAsStateWithLifecycle()
    val given = screen.images
    val openedImage = given.getOrNull(screen.index)
    val found =
        remember(gallery?.messages, environment) { gallery?.messages?.let { viewerImages(it, environment).map { image -> image.second } } }
    // Without the feed, or where it no longer has the image opened, the images it was given.
    val images = found?.takeIf { list -> list.any { it.isSameAs(openedImage) } } ?: given
    val keys = remember(images) { keysOf(images) }
    val openedKey = remember { keys.getOrNull(images.indexOfFirst { it.isSameAs(openedImage) }.coerceAtLeast(0)) }
    val olderPages = if (images !== given && gallery?.older == GalleryEnd.MORE) 1 else 0
    val newerPages = if (images !== given && gallery?.newer == GalleryEnd.MORE) 1 else 0
    val pageCount by rememberUpdatedState(olderPages + images.size + newerPages)
    val pager = rememberPagerState(initialPage = olderPages + keys.indexOf(openedKey).coerceAtLeast(0)) { pageCount }
    val current = pager.currentPage - olderPages
    val image = images.getOrNull(current)
    val currentKey = keys.getOrNull(current)
    val zooms = remember { mutableStateMapOf<String, Zoom>() }
    val aspects = remember { mutableStateMapOf<String, Float>() }
    val scope = rememberCoroutineScope()
    val zoomSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val zooming = remember { arrayOfNulls<Job>(1) }
    val setZoom = { key: String, zoom: Zoom ->
        zooming[0]?.cancel()
        zooms[key] = zoom
    }
    val animateZoom = { key: String, target: Zoom ->
        zooming[0]?.cancel()
        val from = zooms[key] ?: Zoom()
        zooming[0] = scope.launch { animate(0f, 1f, animationSpec = zoomSpec) { fraction, _ -> zooms[key] = from.lerp(target, fraction) } }
    }
    val settledKey = keys.getOrNull(pager.settledPage - olderPages)
    // A page swiped away is fitted again.
    LaunchedEffect(settledKey) { zooms.keys.filter { it != settledKey }.forEach(zooms::remove) }

    // The feed follows: once you swiped away from the image opened, it's to show the one you're at.
    var moved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settledKey) {
        if (settledKey != null && settledKey != openedKey) moved = true
        if (moved) images.getOrNull(pager.settledPage - olderPages)?.messageId?.let(viewModel::follow)
    }
    // A fitted picture dragged up or down, to close: how far, and the room it fades over.
    var dragY by remember { mutableFloatStateOf(0f) }
    var screenHeight by remember { mutableIntStateOf(1) }
    val springBack = remember { arrayOfNulls<Job>(1) }
    val fade = { (1f - abs(dragY) / (screenHeight * DISMISS_FADE)).coerceIn(0f, 1f) }

    // Going back, the feed is at the image shown, even where it opened elsewhere for more images.
    val back = {
        image?.messageId?.let { viewModel.follow(it, scroll = moved) }
        onBack()
    }
    val isClosing = morph != null && morph.isRunning && !morph.isOpening
    LaunchedEffect(isClosing) { if (isClosing) image?.messageId?.let { viewModel.follow(it, scroll = moved) } }

    // More images near an end, early enough that the next one is usually there.
    val imageCount by rememberUpdatedState(images.size)
    val olderOffset by rememberUpdatedState(olderPages)
    val nearOldest by remember { derivedStateOf { pager.currentPage - olderOffset < EXTEND_MARGIN } }
    val nearNewest by remember { derivedStateOf { pager.currentPage - olderOffset >= imageCount - EXTEND_MARGIN } }
    LaunchedEffect(nearOldest, keys.firstOrNull(), status) { if (nearOldest) viewModel.extend(older = true) }
    LaunchedEffect(nearNewest, keys.lastOrNull(), status) { if (nearNewest) viewModel.extend(older = false) }

    // Going back shrinks into the picture of the image shown.
    LaunchedEffect(morph, currentKey, aspects[currentKey]) {
        if (morph == null || image == null || currentKey == null) return@LaunchedEffect
        if (currentKey == openedKey && !moved) {
            morph.shrinksInto(null, 0f)
        } else {
            morph.shrinksInto(image.spotKey ?: NoSpot, aspects[currentKey] ?: 1f)
        }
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
    SystemBarsHidden(barsHidden && !isClosing)

    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val saved = stringResource(R.string.image_saved)
    val notSaved = stringResource(R.string.image_save_failed)
    // The count shows only once both ends are known, so that it doesn't change under you.
    val isCounted = images.size > 1 && (images === given || (gallery?.older == GalleryEnd.DONE && gallery?.newer == GalleryEnd.DONE))

    val density = LocalDensity.current
    var isLeaving by remember { mutableStateOf(false) }
    val onDragEnd = { velocity: Float, cancelled: Boolean ->
        val far = abs(dragY) > screenHeight * DISMISS_DISTANCE
        val fast = abs(velocity) > with(density) { DISMISS_VELOCITY.toPx() } && velocity * dragY > 0f
        when {
            isLeaving -> {}

            !cancelled && dragY != 0f && (far || fast) -> {
                isLeaving = true
                back()
            }

            !ValueAnimator.areAnimatorsEnabled() -> dragY = 0f

            else -> springBack[0] = scope.launch { animate(dragY, 0f, animationSpec = zoomSpec) { value, _ -> dragY = value } }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { screenHeight = it.height.coerceAtLeast(1) }
            .drawBehind { drawRect(Color.Black, alpha = (morph?.progress ?: 1f) * fade()) },
    ) {
        HorizontalPager(
            pager,
            Modifier.fillMaxSize(),
            pageSpacing = 16.dp,
            beyondViewportPageCount = 1,
            key = { page ->
                when (val index = page - olderPages) {
                    in keys.indices -> keys[index]
                    -1 -> OLDER_END
                    else -> NEWER_END
                }
            },
        ) { page ->
            val index = page - olderPages
            val shown = images.getOrNull(index)
            val key = keys.getOrNull(index)
            if (shown == null || key == null) {
                EndPage(older = index < 0)
                return@HorizontalPager
            }
            ImagePage(
                url = absolute(shown.url),
                title = shown.title,
                placeholder = opened?.cacheKey?.takeIf { key == openedKey },
                fallbackAspect = opened?.aspect?.takeIf { key == openedKey },
                zoom = zooms[key] ?: Zoom(),
                onZoom = { setZoom(key, it) },
                onAnimateZoom = { animateZoom(key, it) },
                morph = morph,
                // Read while drawing: the pager doesn't compose its pages again for this.
                isCurrent = { pager.currentPage == page },
                bars = bars,
                insets = insets,
                onTap = { barsHidden = !barsHidden },
                onAspect = { aspects[key] = it },
                dragY = { if (pager.currentPage == page) dragY else 0f },
                onDrag = {
                    springBack[0]?.cancel()
                    dragY += it
                },
                onDragEnd = onDragEnd,
            )
        }
        TopAppBar(
            title = {
                Column {
                    if (image !=
                        null
                    ) {
                        Text(image.title.ifEmpty { stringResource(R.string.image) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val sender = image?.sender
                    val under = when {
                        image == null -> null

                        isCounted && sender != null -> stringResource(
                            R.string.image_sender_position,
                            sender,
                            current + 1,
                            images.size,
                        )

                        isCounted -> stringResource(R.string.image_position, current + 1, images.size)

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
                    alpha = shown.coerceIn(0f, 1f) * fade()
                }
                .fadingWith(morph, barLayer),
            navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), back, tint = Color.White) },
            actions = {
                // The lightbox's Reset zoom, while there's a zoom to reset; a double tap does the same.
                AnimatedVisibility(
                    (currentKey?.let(zooms::get)?.scale ?: Zoom.MIN) > Zoom.MIN,
                    enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                    exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                ) {
                    AppIconButton(
                        R.drawable.ic_zoom_in_map,
                        stringResource(R.string.reset_zoom),
                        { currentKey?.let { animateZoom(it, Zoom()) } },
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
                if (image != null) {
                    AppIconButton(
                        R.drawable.ic_external_link,
                        stringResource(R.string.open_in_browser),
                        { onOpenExternally(image) },
                        tint = Color.White,
                    )
                }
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
    /** How far the picture is dragged up or down to close, read while drawing. */
    dragY: () -> Float,
    onDrag: (Float) -> Unit,
    /** The drag to close ended, this fast up or down, in pixels per second, or was cut short. */
    onDragEnd: (velocity: Float, cancelled: Boolean) -> Unit,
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
                        // Only fitted: zoomed, a drag pans, at an edge too.
                        closes = { pan -> latest.scale <= Zoom.MIN && abs(pan.y) > abs(pan.x) },
                        onClosing = onDrag,
                        onClosingEnd = onDragEnd,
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
                    val zoomed = Rect(zoom.onScreen(fitted.topLeft, this.size) + Offset(0f, dragY()), fitted.size * zoom.scale)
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
                    translationY = zoom.offset.y + dragY()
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
 * an edge. One that [closes] takes instead moves the picture up or down to close the viewer, and
 * stays that way to the end. Two fingers zooming always belong here.
 */
private suspend fun PointerInputScope.detectZoomAndPan(
    owns: (pan: Offset) -> Boolean,
    closes: (pan: Offset) -> Boolean,
    onClosing: (dy: Float) -> Unit,
    onClosingEnd: (velocity: Float, cancelled: Boolean) -> Unit,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val slop = viewConfiguration.touchSlop
    var zoomed = 1f
    var panned = Offset.Zero
    var decided = false
    var owned = false
    var closing = false
    val velocity = VelocityTracker()
    velocity.addPosition(down.uptimeMillis, down.position)
    var ended = false
    try {
        do {
            val event = awaitPointerEvent()
            // The pager took it, or a tap.
            if (event.changes.any { it.isConsumed }) break
            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            event.changes.firstOrNull { it.id == down.id }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
            if (!owned && !closing) {
                zoomed *= zoom
                panned += pan
                val fingers = event.changes.count { it.pressed }
                if (fingers > 1 && abs(1 - zoomed) * event.calculateCentroidSize(useCurrent = false) > slop) {
                    owned = true
                } else if (!decided && panned.getDistance() > slop) {
                    decided = true
                    closing = fingers == 1 && closes(panned)
                    owned = !closing && owns(panned)
                }
            }
            if (closing) {
                if (pan.y != 0f) onClosing(pan.y)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else if (owned) {
                if (zoom != 1f || pan != Offset.Zero) onGesture(event.calculateCentroid(useCurrent = false), pan, zoom)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
        ended = true
    } finally {
        // Also when the gesture is cut short, so the picture never stays half dragged.
        if (closing) onClosingEnd(if (ended) velocity.calculateVelocity().y else 0f, !ended)
    }
}

/** What the viewer opened from: the picture in Coil's memory cache, and its width over its height. */
private class Opened(val cacheKey: MemoryCache.Key?, val aspect: Float)

/** A spot no picture has, to leave without shrinking into one. */
private object NoSpot

/** How far up or down, of the screen's height, a picture is let go to close the viewer. */
private const val DISMISS_DISTANCE = 0.15f

/** Or how fast. */
private val DISMISS_VELOCITY = 1000.dp

/** Of the screen's height, how far a picture is dragged for the black and the bars to be gone. */
private const val DISMISS_FADE = 0.5f

/** How many images from an end more are brought there. */
private const val EXTEND_MARGIN = 3

private const val OLDER_END = "older end"
private const val NEWER_END = "newer end"

/** Whether this is [other], the image of the same picture in the same message. */
private fun ViewerImage.isSameAs(other: ViewerImage?) =
    other != null && messageId == other.messageId && spotKey == other.spotKey && url == other.url

/** Keys for the pager that stay with each image as more come at the ends: its message and its place there. */
private fun keysOf(images: List<ViewerImage>): List<String> {
    val seen = HashMap<Any?, Int>()
    return images.map { image ->
        val owner: Any? = image.messageId ?: image.url
        val n = seen.merge(owner, 1, Int::plus)!! - 1
        "$owner/$n"
    }
}

/** Past an end where more images may come: a quiet line while they load. */
@Composable
private fun EndPage(older: Boolean) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Text(
        stringResource(if (older) R.string.loading_older_images else R.string.loading_newer_images),
        style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = 0.7f),
        textAlign = TextAlign.Center,
    )
}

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
