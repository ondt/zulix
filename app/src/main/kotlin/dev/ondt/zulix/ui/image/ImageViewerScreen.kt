package dev.ondt.zulix.ui.image

import android.animation.ValueAnimator
import android.content.ClipData
import android.graphics.RectF
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntSize
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DownloadProgress
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.DarkSystemBars
import dev.ondt.zulix.ui.EntryMorph
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.LocalScreenBack
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.SpotPlace
import dev.ondt.zulix.ui.ViewerImage
import dev.ondt.zulix.ui.components.hiddenBarsBehavior
import dev.ondt.zulix.ui.components.rememberBarEdges
import dev.ondt.zulix.ui.content.FileAction
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.file
import dev.ondt.zulix.ui.content.viewerImages
import dev.ondt.zulix.ui.home.loadingSemantics
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The images of a view, to swipe between. Opened from a feed, it's a second view of that feed
 * ([ImageViewerViewModel]): its images are those of the feed's messages, and more come at an
 * end as you near it, with a quiet line on a page of its own past the end while they load.
 * Swiping takes the feed along, so that going back shows the image you were at. The web app's
 * lightbox only pages through the messages it has drawn. Each image is fitted between the top
 * bar and the system's navigation bar, or a notice above it when only the small preview loads,
 * to zoom (up to [Zoom.MAX]) and pan; zoomed, its edges stop at the bars, so all of it can be seen, and a swipe pages on only from an edge. Fitted, a drag
 * that starts more up or down than sideways takes the picture along under the finger, shrinking it
 * a little the further it goes, while the top bar fades at once and the black thins to show the
 * feed below. Let go far enough or fast enough up or down and the picture flies on from there, at
 * the finger's speed, into its place in the message; where that isn't on the screen, it goes on
 * the way it was flung, fading. Let go short of that, it springs back. Zoomed, drags only pan. A tap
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
    val places = remember { HashMap<String, Place>() }
    val aspects = remember { mutableStateMapOf<String, Float>() }
    // Each page's picture once loaded, in Coil's memory cache.
    val pictures = remember { mutableStateMapOf<String, MemoryCache.Key>() }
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
    // Which way the last swipe went: 1 to the next page, -1 to the one before.
    var direction by remember { mutableIntStateOf(1) }
    var lastSettled by remember { mutableStateOf(settledKey) }
    LaunchedEffect(settledKey) {
        val from = keys.indexOf(lastSettled)
        val to = keys.indexOf(settledKey)
        if (from >= 0 && to >= 0 && from != to) direction = if (to > from) 1 else -1
        lastSettled = settledKey
    }
    // The small pictures of the pages around, so a swipe rarely meets an empty page. The full
    // pictures only for the page shown and the next one the swipes are heading to.
    val imageLoader = LocalPlatformContext.current.let { context -> remember(context) { SingletonImageLoader.get(context) } }
    val platformContext = LocalPlatformContext.current
    LaunchedEffect(settledKey, images) {
        val at = keys.indexOf(settledKey).takeIf { it >= 0 } ?: return@LaunchedEffect
        for (distance in 1..PREFETCH_THUMBNAILS) {
            for (index in listOf(at + distance * direction, at - distance * direction)) {
                val thumbnail = images.getOrNull(index)?.thumbnail ?: continue
                imageLoader.enqueue(ImageRequest.Builder(platformContext).data(absolute(thumbnail)).build())
            }
        }
    }
    // A page swiped away is fitted again.
    LaunchedEffect(settledKey) { zooms.keys.filter { it != settledKey }.forEach(zooms::remove) }

    // The feed follows: once you swiped away from the image opened, it's to show the one you're at.
    var moved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settledKey) {
        if (settledKey != null && settledKey != openedKey) moved = true
        if (moved) images.getOrNull(pager.settledPage - olderPages)?.let(viewModel::follow)
    }
    // A fitted picture dragged to close: where the finger took it, and how big the screen is,
    // which the fading and shrinking go by.
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var screenSize by remember { mutableStateOf(IntSize(1, 1)) }
    val dragAnimation = remember { arrayOfNulls<Job>(1) }
    val dragged = { dragOffset.getDistance() / screenSize.height.coerceAtLeast(1) }
    val fade = { (1f - dragged() / DRAG_FADE).coerceIn(0f, 1f) }
    val dragScale = { (1f - DRAG_SHRINK * dragged() / DISMISS_DISTANCE).coerceAtLeast(MIN_DRAG_SCALE) }
    // Let go to close: from 1 where it was let go to 0 in its place below, or gone without one.
    val closing = remember { Animatable(1f) }
    var isDragClosing by remember { mutableStateOf(false) }
    // Whether it has a place below to go to, once that's known.
    var closesIntoSpot by remember { mutableStateOf<Boolean?>(null) }
    // Whether going back has started for the drag, which shows the feed below.
    var isDragBack by remember { mutableStateOf(false) }
    // The feed below shows a few frames after a drag starts, which may be after it's let go: the black stays until then, and thins after.
    val hasBelow = { !isDragBack || morph?.isRunning != false }
    val reveal = animateFloatAsState(if (hasBelow()) 1f else 0f, if (hasBelow()) tween(REVEAL_MILLIS) else snap(), label = "feed below")
    val belowShown = { if (hasBelow()) reveal.value else 0f }
    val screenBack = LocalScreenBack.current
    DisposableEffect(morph) { onDispose { morph?.closesByDrag(false) } }

    // Going back, the feed is at the image shown, even where it opened elsewhere for more images.
    // It's told before it shows again, as it scrolls there only as it comes back.
    val back = {
        image?.let { viewModel.follow(it, scroll = moved) }
        onBack()
    }
    // A drag shows the feed below by going back, which only counts once it's let go to close.
    val isClosing = morph != null && morph.isRunning && !morph.isOpening && (!isDragBack || isDragClosing)
    // Going back some other way, such as Android's back: the feed is to have the image's message.
    LaunchedEffect(isClosing) { if (isClosing) image?.let { viewModel.follow(it, scroll = false) } }
    // Until it's done opening, a drag doesn't close it.
    var hasOpened by remember { mutableStateOf(morph?.isRunning != true) }
    if (!hasOpened) {
        LaunchedEffect(morph) {
            snapshotFlow { morph?.isRunning == true }.first { !it }
            hasOpened = true
        }
    }

    // More images near an end, early enough that the next one is usually there.
    val imageCount by rememberUpdatedState(images.size)
    val olderOffset by rememberUpdatedState(olderPages)
    val nearOldest by remember { derivedStateOf { pager.currentPage - olderOffset < EXTEND_MARGIN } }
    val nearNewest by remember { derivedStateOf { pager.currentPage - olderOffset >= imageCount - EXTEND_MARGIN } }
    LaunchedEffect(nearOldest, keys.firstOrNull(), status) { if (nearOldest) viewModel.extend(older = true) }
    LaunchedEffect(nearNewest, keys.lastOrNull(), status) { if (nearNewest) viewModel.extend(older = false) }

    // Going back shrinks into the picture of the image shown.
    LaunchedEffect(morph, currentKey, aspects[currentKey], pictures[currentKey]) {
        if (morph == null || image == null || currentKey == null) return@LaunchedEffect
        if (currentKey == openedKey && !moved) {
            morph.shrinksInto(null, 0f, null)
        } else {
            morph.shrinksInto(image.spotKey ?: NoSpot, aspects[currentKey] ?: 1f, pictures[currentKey])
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
    // Back to the screen below with its system bars and their colors, already on the way there.
    if (!isClosing) DarkSystemBars()
    SystemBarsHidden(barsHidden && !isClosing)

    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val saved = stringResource(R.string.image_saved)
    val notSaved = stringResource(R.string.image_save_failed)

    val barHeight = titleBarHeight(hasSender = image?.sender != null)
    val density = LocalDensity.current
    var isLeaving by remember { mutableStateOf(false) }
    val drag = DragToClose(
        offset = { dragOffset },
        scale = dragScale,
        alpha = { if (isDragClosing && closesIntoSpot == false) closing.value.coerceIn(0f, 1f) else 1f },
        // Where it was let go until it's known where it goes: never the transition's own progress.
        intoSpot = {
            if (!isDragClosing) {
                null
            } else if (closesIntoSpot == true) {
                closing.value.coerceAtLeast(0f)
            } else {
                1f
            }
        },
        // A drag let go short may still be springing back, going back still under way below:
        // a new one takes it from there.
        canStart = { hasOpened && !isLeaving && !isClosing },
        onStart = {
            dragAnimation[0]?.cancel()
            // Still going back from the drag before, while it springs back.
            if (!isDragBack) {
                image?.let { viewModel.follow(it, scroll = moved) }
                morph?.closesByDrag(true)
                isDragBack = screenBack?.startDrag() == true
                if (!isDragBack) morph?.closesByDrag(false)
            }
        },
        onMove = { dragOffset += it },
        onEnd = { velocity, cancelled ->
            val far = abs(dragOffset.y) > screenSize.height * DISMISS_DISTANCE
            val fast = abs(velocity.y) > with(density) { DISMISS_VELOCITY.toPx() } && velocity.y * dragOffset.y > 0f
            if (isLeaving) {
                // Already on the way.
            } else if (!cancelled && dragOffset != Offset.Zero && (far || fast)) {
                isLeaving = true
                if (ValueAnimator.areAnimatorsEnabled()) isDragClosing = true
                if (isDragBack) screenBack?.endDrag(goesBack = true) else onBack()
                if (isDragClosing) {
                    dragAnimation[0] = scope.launch {
                        // Carried on by the finger's speed until its place below is known.
                        val carried = AnimationState(Offset.VectorConverter, dragOffset, velocity)
                        val carrying = launch { carried.animateDecay(exponentialDecay(CARRY_FRICTION)) { dragOffset = value } }
                        val spot = morph?.awaitSpotRect()
                        carrying.cancel()
                        val pace = carried.velocity
                        closesIntoSpot = spot != null
                        if (spot != null) {
                            // On the line from here to there, at the finger's speed along it.
                            val toSpot = spot.center - (screenSize.center.toOffset() + dragOffset)
                            val length = toSpot.getDistanceSquared().coerceAtLeast(1f)
                            val speed = -(pace.x * toSpot.x + pace.y * toSpot.y) / length
                            closing.animateTo(0f, CloseSpring, initialVelocity = speed.coerceIn(-MAX_CLOSE_SPEED, MAX_CLOSE_SPEED))
                        } else {
                            val direction =
                                (if (pace.getDistance() > 0f) pace else dragOffset).let { it / it.getDistance().coerceAtLeast(1f) }
                            launch { closing.animateTo(0f, tween(ScreenMotion.DRAG_CLOSE_MILLIS - 100)) }
                            animate(
                                Offset.VectorConverter,
                                dragOffset,
                                dragOffset + direction * (screenSize.height * AWAY_DISTANCE),
                                initialVelocity = pace,
                                animationSpec = CloseSpring.let { spring(it.dampingRatio, it.stiffness) },
                            ) { value, _ -> dragOffset = value }
                        }
                    }
                }
            } else {
                // Back to fitted at the finger's speed, the feed below staying until it's there.
                dragAnimation[0] = scope.launch {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        animate(Offset.VectorConverter, dragOffset, Offset.Zero, initialVelocity = velocity, animationSpec = SpringBack) {
                                value,
                                _,
                            ->
                            dragOffset = value
                        }
                    }
                    dragOffset = Offset.Zero
                    if (isDragBack) {
                        isDragBack = false
                        screenBack?.endDrag(goesBack = false)
                        morph?.closesByDrag(false)
                    }
                }
            }
        },
    )

    val isOnBarEdge = rememberBarEdges()
    val gestures = ViewerGestures(
        isPaging = { pager.isScrollInProgress },
        ownerOf = { from, pan ->
            val zoom = currentKey?.let(zooms::get) ?: Zoom()
            val place = currentKey?.let(places::get)
            when {
                isLeaving || isClosing || (barsHidden && isOnBarEdge(from, screenSize)) -> GestureOwner.NOBODY

                abs(pan.x) > abs(pan.y) && (place == null || zoom.leavesSideways(place.room.toSize(), place.picture, pan)) ->
                    GestureOwner.PAGER

                currentKey == null -> GestureOwner.NOBODY

                zoom.scale > Zoom.MIN -> GestureOwner.ZOOM

                drag.canStart() -> GestureOwner.CLOSE

                else -> GestureOwner.NOBODY
            }
        },
        zoomer = zoomer@{
            val key = currentKey ?: return@zoomer null
            val place = places[key] ?: return@zoomer null
            PageZoom(
                isZoomed = { (zooms[key]?.scale ?: Zoom.MIN) > Zoom.MIN },
                onZoom = { centroid, pan, change ->
                    val zoom = zooms[key] ?: Zoom()
                    setZoom(key, zoom.transformed(place.room.toSize(), place.picture, centroid - place.origin, pan, change))
                },
            )
        },
        drag = drag,
    )
    val latestGestures by rememberUpdatedState(gestures)

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { screenSize = it }
            // Thinning with a drag, so the feed below shows through.
            .drawBehind {
                val open = if (isDragClosing) closing.value.coerceIn(0f, 1f) else morph?.progress ?: 1f
                drawRect(Color.Black, alpha = 1f - (1f - open * fade()) * belowShown())
            },
    ) {
        HorizontalPager(
            pager,
            // Before the pager's own handling, so it sees only what's left to it.
            Modifier.fillMaxSize().pointerInput(Unit) { detectViewerGestures { latestGestures } },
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
            val distance = index - current
            ImagePage(
                place = places.getOrPut(key) { Place() },
                url = absolute(shown.source ?: shown.url),
                thumbnail = shown.thumbnail?.let(absolute),
                loadsFull = distance == 0 || distance == direction,
                isSettled = key == settledKey,
                isWaiting = status != ConnectionStatus.LIVE,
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
                barsFade = { (1f - dragged() / BAR_FADE).coerceIn(0f, 1f) },
                insets = insets,
                titleBarHeight = barHeight,
                onTap = { barsHidden = !barsHidden },
                onAspect = { aspects[key] = it },
                onPicture = { pictures[key] = it },
                drag = drag,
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
                    image?.sender?.let { SentLine(it, image.sentAt) }
                }
            },
            expandedHeight = barHeight,
            modifier = Modifier
                .graphicsLayer {
                    val shown = bars.value
                    translationY = -size.height * (1f - shown)
                    // Out of the way as soon as a drag starts.
                    alpha = shown.coerceIn(0f, 1f) * (1f - dragged() / BAR_FADE).coerceIn(0f, 1f)
                }
                .fadingWith(morph, barLayer),
            navigationIcon = { ViewerButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), back) },
            actions = {
                // The lightbox's Reset zoom, while there's a zoom to reset; a double tap does the same.
                AnimatedVisibility(
                    (currentKey?.let(zooms::get)?.scale ?: Zoom.MIN) > Zoom.MIN,
                    enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                    exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                ) {
                    ViewerButton(
                        R.drawable.ic_symbol_zoom_in_map,
                        stringResource(R.string.reset_zoom),
                        { currentKey?.let { animateZoom(it, Zoom()) } },
                    )
                }
                if (FileDownloads.canSave && image != null) {
                    ViewerButton(R.drawable.ic_symbol_download, stringResource(R.string.audio_download), {
                        scope.launch {
                            val done = try {
                                FileDownloads.save(context, absolute(image.url), image.title)
                                true
                            } catch (_: IOException) {
                                false
                            }
                            snackbar.showSnackbar(if (done) saved else notSaved)
                        }
                    })
                }
                if (image != null) {
                    ViewerButton(
                        R.drawable.ic_symbol_share,
                        stringResource(R.string.file_share),
                        { environment.onFile(environment.file(image.url, image.title, isPicture = true), FileAction.SHARE) },
                    )
                    ViewerButton(
                        R.drawable.ic_symbol_open_in_new,
                        stringResource(R.string.open_in_browser),
                        { onOpenExternally(image) },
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
    place: Place,
    url: String,
    /** The feed's small picture, shown until the full one is loaded. */
    thumbnail: String?,
    /** Whether to load the full picture yet: once it's asked for, it goes on loading. */
    loadsFull: Boolean,
    /** Whether the pager rests at it, rather than at another page or on the way from here to one. */
    isSettled: Boolean,
    /** Whether the server is out of reach. */
    isWaiting: Boolean,
    title: String,
    placeholder: MemoryCache.Key?,
    fallbackAspect: Float?,
    zoom: Zoom,
    onZoom: (Zoom) -> Unit,
    onAnimateZoom: (Zoom) -> Unit,
    morph: EntryMorph?,
    isCurrent: () -> Boolean,
    bars: State<Float>,
    /** How much of the bars a drag to close leaves: they fade at once as it starts. */
    barsFade: () -> Float,
    insets: WindowInsets,
    titleBarHeight: Dp,
    onTap: () -> Unit,
    onAspect: (Float) -> Unit,
    /** The picture's key in Coil's memory cache, once it's loaded. */
    onPicture: (MemoryCache.Key) -> Unit,
    /** The drag to close, which moves the picture while it's the page shown. */
    drag: DragToClose,
) {
    val room = place.room
    val context = LocalPlatformContext.current
    val description = title.ifEmpty { stringResource(R.string.image) }
    var wantsFull by remember(url) { mutableStateOf(loadsFull) }
    LaunchedEffect(loadsFull) { if (loadsFull) wantsFull = true }
    val request = remember(url, placeholder, thumbnail, wantsFull) {
        if (!wantsFull) return@remember null
        ImageRequest.Builder(context).data(url).apply {
            placeholder?.let { placeholderMemoryCacheKey(it) }
            // Over the small picture, which goes as soon as this one is there.
            if (thumbnail != null) crossfade(false)
        }.build()
    }
    var state by remember(request) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val thumbnailRequest = remember(thumbnail) {
        thumbnail?.let { ImageRequest.Builder(context).data(it).crossfade(false).build() }
    }
    var thumbnailState by remember(thumbnailRequest) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val full = (state as? AsyncImagePainter.State.Success)?.result
    val hasFull = full != null
    val sharp = rememberSharpPicture(url, full, zoom, place, isSettled)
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
    val latest by rememberUpdatedState(zoom)
    val picture by rememberUpdatedState(pictureSize)
    SideEffect { place.picture = pictureSize }
    // The limits change when the picture's own size arrives after a zoom on the fallback, and as
    // the bars come and go.
    LaunchedEffect(pictureSize, room) {
        val kept = latest.within(room.toSize(), pictureSize)
        if (kept != latest) onZoom(kept)
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = description }
                // On the whole page, so the bars' room takes taps too, moved into the room's pixels
                // below. Before the zoom, so they come in the screen's pixels, as the zoom moves the
                // picture by. Drags and pinches are the whole viewer's ([detectViewerGestures]).
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { onAnimateZoom(latest.toggled(room.toSize(), picture, it - place.origin)) },
                    )
                }
                .layout { measurable, constraints ->
                    val shown = bars.value.coerceIn(0f, 1f)
                    val left = (insets.getLeft(this, layoutDirection) * shown).roundToInt()
                    val top = ((insets.getTop(this) + titleBarHeight.toPx()) * shown).roundToInt()
                    val right = (insets.getRight(this, layoutDirection) * shown).roundToInt()
                    // The notice's room holds the navigation bar's too.
                    val bottom = (maxOf(insets.getBottom(this).toFloat(), noticeRoom.value) * shown).roundToInt()
                    place.page = IntSize(constraints.maxWidth, constraints.maxHeight)
                    val width = (constraints.maxWidth - left - right).coerceAtLeast(0)
                    val height = (constraints.maxHeight - top - bottom).coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        place.origin = Offset(left.toFloat(), top.toFloat())
                        placeable.place(left, top)
                    }
                }
                .onPlaced { place.coordinates = it }
                .onSizeChanged { place.room = it }
                .drawWithContent {
                    val moving = morph?.takeIf { isCurrent() }?.let { morph ->
                        val progress = drag.intoSpot() ?: morph.progress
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
                    val shown = zoom.dragged(drag)
                    val zoomed = Rect(shown.onScreen(fitted.topLeft, this.size), fitted.size * shown.scale)
                    val now = lerp(moving.spot.whole, zoomed, moving.progress)
                    val scaleX = now.width / zoomed.width
                    val scaleY = now.height / zoomed.height
                    with(moving.spot) {
                        drawPart(now, moving.progress) {
                            withTransform({
                                translate(now.left - zoomed.left * scaleX, now.top - zoomed.top * scaleY)
                                this.scale(scaleX, scaleY, Offset.Zero)
                            }) { this@drawWithContent.drawContent() }
                        }
                    }
                }
                .graphicsLayer {
                    val shown = if (isCurrent()) zoom.dragged(drag) else zoom
                    scaleX = shown.scale
                    scaleY = shown.scale
                    translationX = shown.offset.x
                    translationY = shown.offset.y
                    alpha = if (isCurrent()) drag.alpha() else 1f
                },
        ) {
            if (thumbnailRequest != null && !hasFull) {
                AsyncImage(
                    model = thumbnailRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    onState = { thumbnailState = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    onState = {
                        state = it
                        if (it is AsyncImagePainter.State.Success) it.result.memoryCacheKey?.let(onPicture)
                    },
                    modifier = Modifier.fillMaxSize().drawWithContent {
                        // Scaled far down, as on the way into the message, the sharp one would flicker.
                        val isShrinking = morph?.isRunning == true
                        if (sharp == null || zoom.scale <= Zoom.MIN || isShrinking) return@drawWithContent drawContent()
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
        // Something to see: the full picture, the small one, or the message's while loading.
        val isDrawn = hasFull || hasThumbnail || state.painter != null
        val error = (state as? AsyncImagePainter.State.Error)?.result
        val realmUrl = LocalContentEnvironment.current.realmUrl
        val refusal = remember(error, realmUrl) { error?.let { uploadRefusal(it, realmUrl) } }
        val isGone = refusal == 404
        // The full picture taking a while over the small one is worth a line only after a moment.
        var isLate by remember(request) { mutableStateOf(false) }
        LaunchedEffect(request) {
            delay(STATUS_DELAY_MILLIS)
            isLate = true
        }
        val bytes by remember(url) { DownloadProgress.watch(url) }.collectAsState(null)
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
                        color = Color.White,
                        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                        textAlign = TextAlign.Center,
                    )
                    // These say all there is to say; the status and path only for the unexpected.
                    if (refusal == null) FailureCause(remember(error) { failureCause(error) })
                }
            }

            error != null -> Notice(
                insets = insets,
                bars = bars,
                fade = barsFade,
                room = noticeRoom,
                morph = morph,
                onHeight = { noticeHeight = it },
            ) {
                Text(
                    stringResource(if (isGone) R.string.image_preview_gone else R.string.image_full_failed),
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                    textAlign = TextAlign.Center,
                )
                if (!isGone) FailureCause(remember(error) { failureCause(error) })
            }

            hasFull -> {}

            else -> {
                if (!isDrawn) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) }
                if (request != null && (!isDrawn || isLate) && !isMoving) {
                    StatusLine(insets) {
                        Text(
                            loadingText(bytes, isWaiting = isWaiting && bytes == null, full = isDrawn),
                            Modifier.loadingSemantics(),
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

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
private fun rememberSharpPicture(url: String, full: SuccessResult?, zoom: Zoom, place: Place, isSettled: Boolean): Sharp? {
    val context = LocalPlatformContext.current
    val isZoomed = zoom.scale > Zoom.MIN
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
            snapshotFlow { latestZoom to place.visible(latestZoom, parts.size) }.conflate().collect { (at, visible) ->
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

/** A quiet line near the bottom, as the startup's progress lines are, above Android's buttons. */
@Composable
private fun StatusLine(insets: WindowInsets, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(insets).padding(horizontal = 16.dp, vertical = 24.dp), Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/**
 * A notice under the picture, in a band of its own at the bottom above Android's buttons: the
 * picture is fitted above it ([onHeight] gives the band's height for that, [room] is the height
 * kept for it as it grows), so only a zoomed picture goes under it, as under the top bar. It
 * comes and goes with the bars, and fades with a drag to close and with the screen's transform.
 */
@Composable
private fun BoxScope.Notice(
    insets: WindowInsets,
    bars: State<Float>,
    fade: () -> Float,
    room: State<Float>,
    morph: EntryMorph?,
    onHeight: (Int) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val latestOnHeight by rememberUpdatedState(onHeight)
    DisposableEffect(Unit) { onDispose { latestOnHeight(0) } }
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .graphicsLayer {
                val shown = bars.value.coerceIn(0f, 1f)
                translationY = size.height * (1f - shown)
                // Fades in as its room opens up, so it never sits on the picture.
                val opened = if (size.height > 0f) (room.value / size.height).coerceIn(0f, 1f) else 0f
                alpha = shown * fade() * opened
            }
            .fadingWith(morph, layer)
            .background(Color.Black.copy(alpha = 0.5f))
            .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** What's loading, and how much of it has arrived, with no middle dots. */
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

/** What a gesture does, from the first finger down to the last one up. */
private enum class GestureOwner {
    /** Not yet known: the fingers haven't moved far enough, and there's one. */
    UNDECIDED,

    /** Swipes between the pages: the pager's own handling, which sees the touches untouched. */
    PAGER,

    /** Zooms and pans the picture shown. */
    ZOOM,

    /** Drags the picture to close the viewer. */
    CLOSE,

    /** Nothing, such as a drag up or down while closing is not possible, or one that shows Android's hidden bars. */
    NOBODY,
}

/** The zoom of one page, for a gesture that zooms it. */
private class PageZoom(val isZoomed: () -> Boolean, val onZoom: (centroid: Offset, pan: Offset, zoom: Float) -> Unit)

/** What [detectViewerGestures] needs of the viewer, as it is when it's asked. */
private class ViewerGestures(
    /** Whether the pager is moving, as it is while it settles on a page. */
    val isPaging: () -> Boolean,
    /** Who takes a drag of one finger that started at [from] and has gone [pan] so far; never [GestureOwner.UNDECIDED]. */
    val ownerOf: (from: Offset, pan: Offset) -> GestureOwner,
    /** The zoom of the page shown, or null on a page without a picture. */
    val zoomer: () -> PageZoom?,
    val drag: DragToClose,
)

/**
 * The viewer's drags and pinches. Each gesture has one owner, decided once, and only the owner
 * moves anything:
 * - A touch while the pager still moves is the pager's: it catches the page.
 * - Two fingers, whenever the second lands, are the zoom's to the end, even when one lifts first.
 *   A drag to close under way springs back, and a swipe between pages under way settles back on
 *   the page shown. It zooms only once the fingers have pinched or (zoomed) moved past the touch
 *   slop, so landing them never nudges a fitted picture.
 * - One finger past the touch slop goes to [ViewerGestures.ownerOf]: sideways it's the pager's,
 *   on a zoomed picture only where the drag starts at the edge it moves away from. Zoomed,
 *   anything else pans, stopping at the edges. Fitted, up or down closes.
 * All but the pager's take every change of every finger before the pager sees them, also those
 * of fingers that didn't move, so the pager never starts a drag of its own on them.
 */
private suspend fun PointerInputScope.detectViewerGestures(gestures: () -> ViewerGestures) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val slop = viewConfiguration.touchSlop
    var owner = if (gestures().isPaging()) GestureOwner.PAGER else GestureOwner.UNDECIDED
    var drag: DragToClose? = null
    var zoom: PageZoom? = null
    // Before the slop is passed.
    var panned = Offset.Zero
    var pinched = 1f
    var isTransforming = false
    val velocity = VelocityTracker()
    velocity.addPosition(down.uptimeMillis, down.position)
    var ended = false
    try {
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pan = event.calculatePan()
            val change = event.calculateZoom()
            event.changes.firstOrNull { it.id == down.id }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
            if (event.changes.count { it.pressed } > 1 && owner != GestureOwner.ZOOM) {
                drag?.onEnd(Offset.Zero, true)
                drag = null
                owner = GestureOwner.ZOOM
                zoom = gestures().zoomer()
                panned = Offset.Zero
            } else if (owner == GestureOwner.UNDECIDED) {
                panned += pan
                if (panned.getDistance() > slop) {
                    val current = gestures()
                    owner = current.ownerOf(down.position, panned)
                    if (owner == GestureOwner.ZOOM) {
                        zoom = current.zoomer()
                        isTransforming = true
                    } else if (owner == GestureOwner.CLOSE) {
                        drag = current.drag.also { it.onStart() }
                    }
                }
            }
            when (owner) {
                GestureOwner.ZOOM -> {
                    val target = zoom
                    if (!isTransforming && target != null) {
                        pinched *= change
                        panned += pan
                        isTransforming = abs(1 - pinched) * event.calculateCentroidSize(useCurrent = false) > slop ||
                            (target.isZoomed() && panned.getDistance() > slop)
                    }
                    if (isTransforming && target != null && (change != 1f || pan != Offset.Zero)) {
                        target.onZoom(event.calculateCentroid(useCurrent = false), pan, change)
                    }
                }

                GestureOwner.CLOSE -> if (pan != Offset.Zero) drag?.onMove(pan)

                GestureOwner.PAGER, GestureOwner.UNDECIDED, GestureOwner.NOBODY -> Unit
            }
            if (owner != GestureOwner.PAGER && owner != GestureOwner.UNDECIDED) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        ended = true
    } finally {
        // Also when the gesture is cut short, so the picture never stays half dragged.
        drag?.onEnd(if (ended) velocity.calculateVelocity().let { Offset(it.x, it.y) } else Offset.Zero, !ended)
    }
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
        color = Color.White.copy(alpha = 0.7f),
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

/** What the viewer opened from: the picture in Coil's memory cache, and its width over its height. */
private class Opened(val cacheKey: MemoryCache.Key?, val aspect: Float)

/** A spot no picture has, to leave without shrinking into one. */
private object NoSpot

/** How many small pictures ahead, each way, are fetched before they're swiped to. */
private const val PREFETCH_THUMBNAILS = 3

/** How long the full picture may take over the small one before a line says it's loading. */
private const val STATUS_DELAY_MILLIS = 500L

/** The most pixels Coil lets a bitmap's side have. A picture this large takes 64 MB. */
private const val MAX_WHOLE_SIDE = 4096

/** Android refuses to draw a larger bitmap, and throws. Only a 16-bit picture gets there. */
private const val MAX_DRAWN_BYTES = 100L * 1024 * 1024

/** How far up or down, of the screen's height, a picture is let go to close the viewer. */
private const val DISMISS_DISTANCE = 0.15f

/** Or how fast. */
private val DISMISS_VELOCITY = 1000.dp

/** How long the black takes to thin to where the drag has it, once there's something below it. */
private const val REVEAL_MILLIS = 100

/** Of the screen's height, how far a picture is dragged for the black to be gone. */
private const val DRAG_FADE = 0.4f

/** And for the top bar, which goes almost at once. */
private const val BAR_FADE = 0.05f

/** How much a picture dragged to [DISMISS_DISTANCE] shrinks, and how small it gets at most. */
private const val DRAG_SHRINK = 0.15f
private const val MIN_DRAG_SCALE = 0.8f

/** Of the screen's height, how far a picture let go without a place below goes on as it fades. */
private const val AWAY_DISTANCE = 0.3f

/** Into its place below, settling well within [ScreenMotion.DRAG_CLOSE_MILLIS]. */
private val CloseSpring = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 600f)

/** How fast a picture let go to close slows down until its place is known, about as [CloseSpring] slows it down after that. */
private const val CARRY_FRICTION = 6f

/** The most the finger's speed may add to the flight, in its progress per second. */
private const val MAX_CLOSE_SPEED = 8f

/** Back to fitted when let go short. */
private val SpringBack = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = Offset(0.5f, 0.5f))

/**
 * A fitted picture dragged to close the viewer: where the finger took it ([offset]) and how
 * small it got, how it fades once let go without a place below, and once let go into its place,
 * how far it still is from there, 1 to 0 ([intoSpot]).
 */
private class DragToClose(
    val offset: () -> Offset,
    val scale: () -> Float,
    val alpha: () -> Float,
    val intoSpot: () -> Float?,
    val canStart: () -> Boolean,
    val onStart: () -> Unit,
    val onMove: (Offset) -> Unit,
    val onEnd: (velocity: Offset, cancelled: Boolean) -> Unit,
)

/** This zoom with the drag to close on top, which only a fitted picture has. */
private fun Zoom.dragged(drag: DragToClose): Zoom {
    val offset = drag.offset()
    if (offset == Offset.Zero) return this
    return Zoom(scale * drag.scale(), this.offset + offset)
}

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
 * Hides the system bars while [hidden], as [hiddenBarsBehavior] says. Leaving the screen brings them back.
 */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    // Over a sheet, the viewer is in a window of its own.
    val window = (view.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    val behavior = hiddenBarsBehavior()
    LaunchedEffect(controller, hidden, behavior) {
        controller.systemBarsBehavior = behavior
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
 * found in, its top left corner on the page and its size, for the gestures, the page's size, and the
 * fitted picture's size in it.
 */
private class Place {
    var coordinates: LayoutCoordinates? = null
    var origin by mutableStateOf(Offset.Zero)
    var room by mutableStateOf(IntSize.Zero)
    var page by mutableStateOf(IntSize.Zero)
    var picture = Size.Zero
}

private class Morphed(val spot: SpotPlace, val aspect: Float, val progress: Float)
