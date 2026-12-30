package dev.ondt.zulix.ui.media

import android.animation.ValueAnimator
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.Image
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.data.MediaClient
import dev.ondt.zulix.data.StripCopies
import dev.ondt.zulix.data.unsupportedVideos
import dev.ondt.zulix.ui.DarkSystemBars
import dev.ondt.zulix.ui.LocalEntryMorph
import dev.ondt.zulix.ui.LocalEntryTransition
import dev.ondt.zulix.ui.LocalScreenBack
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.CenteredLoadingIndicator
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.hiddenBarsBehavior
import dev.ondt.zulix.ui.components.rememberBarEdges
import dev.ondt.zulix.ui.content.FileAction
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.file
import dev.ondt.zulix.ui.content.shareLink
import dev.ondt.zulix.ui.content.viewerMedia
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The images and videos of a view, to swipe between. Opened from a feed, it's a second view of that feed
 * ([MediaViewerViewModel]): it has those of the feed's messages, and more come at an
 * end before you get there, with a loading indicator past the end while they load.
 * Swiping takes the feed along, so that going back shows the one you were at. The web app's
 * lightbox only pages through the messages it has drawn. Each is fitted between the top
 * bar and the filmstrip above the system's navigation bar, or a notice above that when only the small preview loads.
 * An image is there
 * to zoom (up to [Zoom.MAX]) and pan; zoomed, its edges stop at the bars, so all of it can be seen, and a swipe pages on only from an edge. Fitted, a drag
 * that starts more up or down than sideways takes the picture along under the finger, shrinking it
 * a little the further it goes, while the bars fade at once and the black thins to show the
 * feed below. Let go far enough or fast enough up or down and the picture flies on from there, at
 * the finger's speed, into its place in the message; where that isn't on the screen, it goes on
 * the way it was flung, fading. Let go short of that, it springs back. Zoomed, drags only pan. A tap
 * hides the bars, the system's too, and gives the picture the whole screen; another brings them
 * back. The top bar names the image or video and who sent it, and has the lightbox's Reset zoom (while
 * zoomed), Download and Open.
 *
 * A video ([VideoPage]) plays on its page, one at a time, and ends as you leave the page. One tapped in a message plays at once.
 * While it plays, the bars hide by themselves.
 *
 * The [Filmstrip] moves with the pages, and moved by itself it goes through them fast: only the small picture of the item in its
 * middle shows then ([ScrubbedPicture]), and the page with the full one takes over where it stops. Held still under the finger, it
 * shows the full one too ([FullPictures]).
 *
 * Opened from a picture in a message, it grows out of it ([LocalEntryMorph]): the picture moves
 * and resizes between its place in the message and its place here while the black around it and
 * the bars fade, and it shows the picture already loaded for the message until its own is.
 * Going back, it shrinks into the picture of the image or video it shows then, if that's on the screen
 * below, and leaves without one otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MediaViewerScreen(
    screen: Screen.MediaViewer,
    absolute: (String) -> String,
    onBack: () -> Unit,
    onOpenExternally: (ViewerMedia) -> Unit,
    viewModel: MediaViewerViewModel =
        hiltViewModel<MediaViewerViewModel, MediaViewerViewModel.Factory>(key = screen.toString()) { it.create(screen) },
) {
    val morph = LocalEntryMorph.current
    // What it opened from, before it's told to shrink into another picture.
    val opened = remember { morph?.let { Opened(it.cacheKey, it.aspect) } }
    val environment = LocalContentEnvironment.current
    val gallery by viewModel.gallery.collectAsStateWithLifecycle()
    val status by (viewModel.status ?: remember { MutableStateFlow(ConnectionStatus.LIVE) }).collectAsStateWithLifecycle()
    val given = screen.media
    val openedItem = given.getOrNull(screen.index)
    // One that turns out not to play only leaves the next time, not from under the finger.
    val unsupported = remember { unsupportedVideos.toSet() }
    val found = remember(gallery?.messages, environment) {
        gallery?.messages?.let { viewerMedia(it, environment, unsupported).map { item -> item.second } }
    }
    // Without the feed, or where it no longer has the one opened, those it was given.
    val media = found?.takeIf { list -> list.any { it.isSameAs(openedItem) } } ?: given
    val keys = remember(media) { keysOf(media) }
    val indexes = remember(keys) { keys.withIndex().associate { it.value to it.index } }
    val openedKey = remember { keys.getOrNull(media.indexOfFirst { it.isSameAs(openedItem) }.coerceAtLeast(0)) }
    val olderEnd = gallery?.older?.takeIf { media !== given } ?: GalleryEnd.DONE
    val newerEnd = gallery?.newer?.takeIf { media !== given } ?: GalleryEnd.DONE
    val olderPages = if (olderEnd == GalleryEnd.MORE) 1 else 0
    val newerPages = if (newerEnd == GalleryEnd.MORE) 1 else 0
    val pageCount by rememberUpdatedState(olderPages + media.size + newerPages)
    val pager = rememberPagerState(initialPage = olderPages + keys.indexOf(openedKey).coerceAtLeast(0)) { pageCount }
    val scope = rememberCoroutineScope()
    val scrubbing = remember { Scrubbing(scope) }
    // By its key, as the pager only finds the page's new number in its next layout when others were put before it.
    val laidOut by remember(pager) {
        derivedStateOf { pager.layoutInfo.visiblePagesInfo.firstOrNull { it.index == pager.currentPage }?.key }
    }
    // The page the filmstrip has stopped at, until the pager's next layout has it. In between, the pager still has the one before.
    var requested by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pager) { snapshotFlow { laidOut }.collect { requested = null } }
    // Where the pager is, in items.
    val paged: () -> Int = remember(indexes, olderPages, pager) {
        {
            when (val key = requested ?: laidOut) {
                OLDER_END -> -1
                NEWER_END -> indexes.size
                else -> indexes[key] ?: (pager.currentPage - olderPages)
            }
        }
    }
    val pagedIndex by remember(paged) { derivedStateOf(paged) }
    val origin = indexes[openedKey] ?: 0
    val bounce = LocalAppMotion.current.takeIf { it != SteadyMotion }?.fastSpatialSpec<Float>()
    SideEffect {
        scrubbing.bounce = bounce
        scrubbing.origin = origin
        scrubbing.count = media.size
        scrubbing.placesBefore = if (olderEnd == GalleryEnd.MORE) olderEnd.places else 0
        scrubbing.placesAfter = if (newerEnd == GalleryEnd.MORE) newerEnd.places else 0
        scrubbing.hasMoreBefore = olderEnd != GalleryEnd.DONE
        scrubbing.hasMoreAfter = newerEnd != GalleryEnd.DONE
    }
    LaunchedEffect(media.size, origin, olderEnd, newerEnd) { scrubbing.onItemsChanged() }
    // Where the filmstrip is, in items. Before the first and after the last one, it's on an empty place.
    val position: () -> Float = remember(paged, origin, olderPages, newerPages) {
        {
            scrubbing.position(origin, -olderPages.toFloat()..indexes.size.coerceAtLeast(1) - 1f + newerPages) {
                paged() + pager.currentPageOffsetFraction
            }
        }
    }
    val scrubbed by remember(position) { derivedStateOf { if (scrubbing.isRunning) position().roundToInt() else null } }
    val current = scrubbed ?: pagedIndex
    val item = media.getOrNull(current)
    val currentKey = keys.getOrNull(current)
    // Going back from a place whose item isn't known yet, the feed goes to the one next to it.
    val nearest = media.getOrNull(current.coerceIn(0, media.lastIndex.coerceAtLeast(0)))
    val zooms = remember { mutableStateMapOf<String, Zoom>() }
    val places = remember { HashMap<String, Place>() }
    val aspects = remember { mutableStateMapOf<String, Float>() }
    // Each page's picture once loaded, in Coil's memory cache.
    val pictures = remember { mutableStateMapOf<String, MemoryCache.Key>() }
    // Pages with something to see on them.
    val ready = remember { mutableStateMapOf<String, Unit>() }
    // And those that show their full picture.
    val complete = remember { mutableStateMapOf<String, Unit>() }
    // The item the filmstrip has stopped at, whose picture stays over its page until that shows as much.
    var arrived by remember { mutableStateOf<String?>(null) }
    // For the top bar, which would recompose in each frame of a pinch if it read the zoom itself.
    val isZoomed by remember(currentKey) { derivedStateOf { (currentKey?.let(zooms::get)?.scale ?: Zoom.MIN) > Zoom.MIN } }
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
    val currentKeyNow by rememberUpdatedState(currentKey)
    // The filmstrip may go on at once from where it stopped. Until it rests, full pictures would take the network from its small ones.
    var hasRested by remember { mutableStateOf(true) }
    LaunchedEffect(scrubbing.isRunning) {
        if (scrubbing.isRunning) {
            hasRested = false
        } else {
            delay(FULL_AFTER)
            hasRested = true
        }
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
    val stripSide = with(LocalDensity.current) { StripPictureSize.roundToPx() }
    val stripPictures =
        remember(imageLoader, stripSide) {
            StripPictures(platformContext, imageLoader, StripCopies.get(platformContext), viewModel.owner.account, stripSide)
        }
    val fullPictures = remember(imageLoader) { FullPictures(platformContext, imageLoader) }
    val fullUrl = { shown: ViewerMedia -> absolute(shown.source ?: shown.url) }
    val isPageReady = { key: String ->
        key in ready && (key in complete || indexes[key]?.let { fullPictures.has(fullUrl(media[it])) } != true)
    }
    // The room of a page between the bars, which are always there while the filmstrip is moved.
    var room by remember { mutableStateOf(IntSize.Zero) }
    // The item the filmstrip has rested at under the finger. Its full picture loads until another one is shown, also once it's let go.
    var heldKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(scrubbing) { scrubbing.watchRests() }
    LaunchedEffect(scrubbing.isResting, currentKey) {
        if (scrubbing.isResting) {
            heldKey = currentKey
        } else if (heldKey != currentKey) {
            heldKey = null
        }
    }
    LaunchedEffect(heldKey) {
        val held = indexes[heldKey ?: return@LaunchedEffect]?.let(media::get) ?: return@LaunchedEffect
        val url = fullUrl(held)
        fullPictures.load(held, url, room)
        // The next rest tries again.
        if (!fullPictures.has(url)) heldKey = null
    }
    LaunchedEffect(stripPictures, heldKey, fullPictures.loading) {
        stripPictures.loadedElsewhere = heldKey.takeIf { fullPictures.loading != null }
    }
    LaunchedEffect(status, stripPictures) { if (status == ConnectionStatus.LIVE) stripPictures.retry() }
    LaunchedEffect(settledKey, media) {
        val at = keys.indexOf(settledKey).takeIf { it >= 0 } ?: return@LaunchedEffect
        for (distance in 1..PREFETCH_THUMBNAILS) {
            for (index in listOf(at + distance * direction, at - distance * direction)) {
                val near = media.getOrNull(index)?.takeIf { it.kind != MediaKind.VIDEO } ?: continue
                val thumbnail = near.thumbnail ?: continue
                val request = ImageRequest.Builder(platformContext).data(absolute(thumbnail)).build()
                // The filmstrip fetches the same one.
                launch {
                    snapshotFlow { stripPictures.hasWhole(keys[index]) }.first { it }
                    imageLoader.enqueue(request)
                }
            }
        }
    }
    // A page swiped away is fitted again.
    LaunchedEffect(settledKey) { zooms.keys.filter { it != settledKey }.forEach(zooms::remove) }

    val playback = viewModel { VideoPlayback(platformContext.applicationContext, MediaClient.get(platformContext).client) }
    val transition = LocalEntryTransition.current
    var playsAtOnce by rememberSaveable { mutableStateOf(openedItem?.kind == MediaKind.VIDEO && !playback.hasStarted) }
    if (playsAtOnce) {
        LaunchedEffect(Unit) {
            // Starting a player takes longer than a frame.
            snapshotFlow { transition == null || transition.currentState == transition.targetState }.first { it }
            if (openedItem != null && openedKey != null && openedKey == currentKeyNow &&
                !playback.hasStarted
            ) {
                playback.start(openedKey, absolute(openedItem.url))
            }
            playsAtOnce = false
        }
    }
    // It pauses as its page leaves the middle, and ends once another one has its place.
    LaunchedEffect(currentKey) { if (playback.key != currentKey) playback.pause() }
    LaunchedEffect(settledKey) { if (playback.key != null && playback.key != settledKey) playback.stop() }
    VideoWindow(playback)

    // The feed follows: once you swiped away from the one opened, it's to show the one you're at.
    var moved by rememberSaveable { mutableStateOf(false) }
    val screenBack = LocalScreenBack.current
    var isLeaving by remember { mutableStateOf(false) }
    val isGoing = { isLeaving || transition?.targetState == EnterExitState.PostExit }
    LaunchedEffect(settledKey) {
        if (settledKey != null && settledKey != openedKey) moved = true
        // Going back has told the feed already, and it may be showing.
        if (!moved || isGoing()) return@LaunchedEffect
        val settled = media.getOrNull(pager.settledPage - olderPages) ?: return@LaunchedEffect
        if (viewModel.follow(settled)) screenBack?.outdateBelow?.invoke(true)
        // Going there builds other messages, which takes longer than a frame. So it does that now, while nothing moves, and
        // not as the viewer closes.
        delay(FEED_AFTER)
        snapshotFlow { pager.isScrollInProgress || scrubbing.isRunning }.first { !it }
        viewModel.awaitFollowed()
        screenBack?.beforeBack?.invoke()
    }
    // Going back shrinks into the picture of the one shown.
    val shrinkIntoShown = {
        if (morph != null && (item == null || currentKey == null)) {
            morph.shrinksInto(NoSpot, 1f, null)
        } else if (morph != null && item != null && currentKey != null) {
            if (currentKey == openedKey && !moved) {
                morph.shrinksInto(null, 0f, null)
            } else {
                morph.shrinksInto(item.spotKey ?: NoSpot, aspects[currentKey] ?: 1f, pictures[currentKey])
            }
        }
    }
    // Whichever way it goes back, also while the filmstrip or the pages still move: the feed goes to the one shown at that moment,
    // before it shows.
    val bringFeed by rememberUpdatedState {
        scrubbing.stop()
        val isNew = nearest != null && viewModel.follow(nearest, scroll = moved || currentKey != openedKey, leaving = true)
        if (isNew) screenBack?.outdateBelow?.invoke(false)
        shrinkIntoShown()
    }
    DisposableEffect(screenBack) {
        val beforeLeaving: suspend () -> Unit = {
            // Another back may come while it's already on its way out.
            if (transition?.targetState != EnterExitState.PostExit) {
                bringFeed()
                viewModel.awaitFollowed()
            }
        }
        screenBack?.beforeLeaving = beforeLeaving
        onDispose { if (screenBack?.beforeLeaving === beforeLeaving) screenBack.beforeLeaving = null }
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
    DisposableEffect(morph) { onDispose { morph?.closesByDrag(false) } }

    val back = {
        if (!isLeaving) {
            isLeaving = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                screenBack?.prepare()
                onBack()
            }
        }
    }
    // A drag shows the feed below by going back, which only counts once it's let go to close.
    val isClosing = morph != null && morph.isRunning && !morph.isOpening && (!isDragBack || isDragClosing)
    LaunchedEffect(isClosing) {
        if (!isClosing) return@LaunchedEffect
        playback.pause()
        scrubbing.stop()
        // The page is what shrinks.
        arrived = null
    }
    // Until it's done opening, a drag doesn't close it.
    var hasOpened by remember { mutableStateOf(morph?.isRunning != true) }
    if (!hasOpened) {
        LaunchedEffect(morph) {
            snapshotFlow { morph?.isRunning == true }.first { !it }
            hasOpened = true
        }
    }

    // More near an end, before the filmstrip gets there: where it will stop counts as soon as it's let go.
    val need by rememberUpdatedState {
        if (isGoing()) return@rememberUpdatedState MediaViewerViewModel.Need.None
        val at = scrubbing.heading ?: current
        val isUsed = moved || scrubbing.isRunning
        val ahead = if (isUsed) ITEMS_AHEAD else IDLE_ITEMS_AHEAD
        MediaViewerViewModel.Need(
            before = minOf(at, current) < ahead,
            after = media.lastIndex - maxOf(at, current) < ahead,
            isUrgentBefore = isUsed || current < NEXT_IS_END,
            isUrgentAfter = isUsed || media.lastIndex - current < NEXT_IS_END,
        )
    }
    LaunchedEffect(viewModel) { viewModel.keepAhead { need() } }

    LaunchedEffect(morph, currentKey, aspects[currentKey], pictures[currentKey]) { shrinkIntoShown() }

    val barLayer = rememberGraphicsLayer()
    val stripLayer = rememberGraphicsLayer()
    var barsHidden by rememberSaveable { mutableStateOf(false) }
    // Hidden by the video that plays, not by a tap.
    var hidByThemselves by rememberSaveable { mutableStateOf(false) }
    val isHeld = playback.seeksTo != null || playback.choosesSpeed || scrubbing.isRunning
    LaunchedEffect(barsHidden, playback.isPlaying, playback.speed, playback.landscape, isHeld) {
        if (barsHidden || !playback.isPlaying || isHeld) return@LaunchedEffect
        delay(BARS_MILLIS)
        barsHidden = true
        hidByThemselves = true
    }
    // They're back for another item, at the video's end, and with what to do about one that won't play.
    LaunchedEffect(playback.hasEnded, playback.failed, playback.key != null && playback.key == currentKey) {
        val plays = playback.key != null && playback.key == currentKey && !playback.hasEnded
        if (playback.failed || (hidByThemselves && !plays)) {
            barsHidden = false
            hidByThemselves = false
        }
    }
    val motion = MaterialTheme.motionScheme
    // 1 with the bars, 0 without. Read only in layout and drawing, so the screen isn't composed
    // again for every frame of it.
    val bars = animateFloatAsState(if (barsHidden) 0f else 1f, motion.defaultSpatialSpec(), label = "bars")
    // The bars' room whether they show or not, so it doesn't change as the system's come and go.
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    // Back to the screen below with its system bars and their colors, already on the way there.
    if (!isClosing) DarkSystemBars()
    SystemBarsHidden(barsHidden && !isClosing)

    val barHeight = titleBarHeight(hasSender = item?.sender != null)
    val density = LocalDensity.current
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
                if (isDragBack) {
                    screenBack?.endDrag(goesBack = true)
                } else {
                    bringFeed()
                    onBack()
                }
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

    val hasStrip = media.size > 1
    val stripHeight = if (hasStrip) FilmstripHeight else 0.dp
    val onTap = {
        barsHidden = !barsHidden
        hidByThemselves = false
    }
    val latestTap by rememberUpdatedState(onTap)
    val frameWith = { bottomBar: Dp ->
        ViewerFrame(
            morph = morph,
            bars = bars,
            barsFade = { (1f - dragged() / BAR_FADE).coerceIn(0f, 1f) },
            insets = insets,
            topBar = barHeight,
            bottomBar = bottomBar,
            drag = drag,
            onTap = onTap,
        )
    }
    val latestIndexes by rememberUpdatedState(indexes)
    val latestKeys by rememberUpdatedState(keys)
    val olderOffset by rememberUpdatedState(olderPages)
    scrubbing.onArrive = { index ->
        // Before the next layout, so that a swipe that begins now already moves this page.
        if (pager.isScrollInProgress || paged() != index) {
            requested = latestKeys.getOrNull(index)?.takeIf { it != laidOut }
            pager.requestScrollToPage(olderOffset + index)
        }
        arrived = latestKeys.getOrNull(index)?.takeIf { !isPageReady(it) }
    }
    LaunchedEffect(arrived) {
        val key = arrived ?: return@LaunchedEffect
        withTimeoutOrNull(ARRIVE_MILLIS) { snapshotFlow { isPageReady(key) || key !in latestIndexes }.first { it } }
        repeat(2) { withFrameNanos {} }
        arrived = null
    }

    val isOnBarEdge = rememberBarEdges()
    val hasStopped = remember { booleanArrayOf(false) }
    val gestures = ViewerGestures(
        onTouch = { isDown -> hasStopped[0] = scrubbing.touch(isDown) },
        isPaging = { pager.isScrollInProgress },
        ownerOf = { from, pan ->
            val zoom = currentKey?.let(zooms::get) ?: Zoom()
            val place = currentKey?.let(places::get)
            when {
                isLeaving || isClosing || (barsHidden && isOnBarEdge(from, screenSize)) -> GestureOwner.NOBODY

                // An empty place has no page to swipe.
                currentKey == null && scrubbing.isRunning ->
                    if (abs(pan.y) > abs(pan.x) && drag.canStart()) GestureOwner.CLOSE else GestureOwner.NOBODY

                abs(pan.x) > abs(pan.y) && (place == null || zoom.leavesSideways(place.room.toSize(), place.picture, pan)) ->
                    GestureOwner.PAGER

                currentKey == null -> GestureOwner.NOBODY

                zoom.scale > Zoom.MIN -> GestureOwner.ZOOM

                drag.canStart() -> GestureOwner.CLOSE

                else -> GestureOwner.NOBODY
            }
        },
        zoomer = zoomer@{
            val key = currentKey?.takeIf { item?.kind == MediaKind.IMAGE } ?: return@zoomer null
            // A page the filmstrip was just stopped at is only there in the next frame, and a quick pinch may be over by then.
            val place = places.getOrPut(key) { Place() }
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

    // The small pictures of the strip, in Coil's memory cache.
    val smallPictures = remember { mutableStateMapOf<String, MemoryCache.Key>() }
    // Whether the strip has left the page it was at: until then, that stays.
    var hasLeft by remember { mutableStateOf(false) }
    LaunchedEffect(scrubbing, paged) {
        snapshotFlow { scrubbed?.let { it != paged() } }.collect {
            if (it == null) {
                hasLeft = false
            } else if (it) {
                hasLeft = true
            }
        }
    }
    val hasScrubbed = { hasLeft && scrubbing.isRunning }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { screenSize = it }
            // Thinning with a drag, so the feed below shows through.
            .drawBehind {
                val open = if (isDragClosing) closing.value.coerceIn(0f, 1f) else morph?.progress ?: 1f
                drawRect(OnPicture.behind, alpha = 1f - (1f - open * fade()) * belowShown())
            },
    ) {
        HorizontalPager(
            pager,
            // Before the pager's own handling, so it sees only what's left to it.
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = if (hasScrubbed()) 0f else 1f }
                .pointerInput(Unit) { detectViewerGestures { latestGestures } }
                .pointerInput(Unit) {
                    detectStoppingTaps(
                        { hasStopped[0] },
                        onTap = { latestTap() },
                        onDoubleTap = { places[currentKeyNow]?.onDoubleTap?.invoke(it) },
                    )
                },
            pageSpacing = PageSpacing,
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
            val shown = media.getOrNull(index)
            val key = keys.getOrNull(index)
            if (shown == null || key == null) {
                LoadingPlace(frameWith(stripHeight))
                return@HorizontalPager
            }
            val distance = index - pagedIndex
            val place = places.getOrPut(key) { Place() }
            // Where the strip only comes while a page shows, as more is found, it comes over it: nothing you look at moves.
            var stripRoom by remember { mutableStateOf(stripHeight) }
            if (distance != 0 || barsHidden || scrubbed != null) SideEffect { stripRoom = stripHeight }
            val frame = frameWith(stripRoom)
            // Read while drawing: the pager doesn't compose its pages again for this.
            val isCurrent = { pager.currentPage == page }
            val fallbackAspect = opened?.aspect?.takeIf { key == openedKey }
            DisposableEffect(key) {
                onDispose {
                    ready -= key
                    complete -= key
                }
            }
            // Not under the small picture, where the page would still say that it's loading.
            Box(Modifier.graphicsLayer { alpha = if (arrived == key) 0f else 1f }) {
                if (shown.kind.isVideo) {
                    VideoPage(
                        media = shown,
                        pageKey = key,
                        place = place,
                        playback = playback,
                        isCurrent = isCurrent,
                        frame = frame,
                        barsShown = !barsHidden,
                        startsSoon = playsAtOnce && key == openedKey,
                        fallbackAspect = fallbackAspect,
                        onPlay = {
                            if (shown.kind == MediaKind.VIDEO) {
                                playback.start(key, absolute(shown.url))
                            } else {
                                environment.onOpenVideo(shown.url, false)
                            }
                        },
                        onOpenExternally = { onOpenExternally(shown) },
                        onAspect = { aspects[key] = it },
                        onPicture = { pictures[key] = it },
                        onReady = {
                            ready[key] = Unit
                            complete[key] = Unit
                        },
                    )
                } else {
                    val url = fullUrl(shown)
                    val awaitsFull = fullPictures.loading == url
                    ImagePage(
                        place = place,
                        url = url,
                        // Without a thumbnail, it's the same file, not to be loaded twice. One that shows already stays.
                        thumbnail = shown.thumbnail?.let(absolute)?.takeIf { !awaitsFull || it != url || key in ready },
                        // At once if it was loaded before, as it's in memory or on the disk. A moving one would play while it's held.
                        loadsFull = (hasRested && !awaitsFull && (distance == 0 || distance == direction)) ||
                            (distance == 0 && fullPictures.has(url) && !(scrubbing.isRunning && fullPictures.isStillOfMoving(url))),
                        awaitsFull = awaitsFull,
                        isSettled = key == settledKey,
                        isWaiting = status != ConnectionStatus.LIVE,
                        title = shown.title,
                        placeholder = opened?.cacheKey?.takeIf { key == openedKey },
                        fallbackAspect = fallbackAspect,
                        zoom = { zooms[key] ?: Zoom() },
                        onZoom = { setZoom(key, it) },
                        onAnimateZoom = { animateZoom(key, it) },
                        isCurrent = isCurrent,
                        frame = frame,
                        onAspect = { aspects[key] = it },
                        onPicture = { pictures[key] = it },
                        onFull = {
                            fullPictures.add(url, it)
                            complete[key] = Unit
                        },
                        onReady = { ready[key] = Unit },
                    )
                }
            }
        }
        val overlaid = if (hasScrubbed()) currentKey else arrived
        val overlaidIndex = indexes[overlaid]
        if (overlaidIndex != null) {
            // Not with every other one that arrives.
            val small by remember(overlaid) { derivedStateOf { smallPictures[overlaid] } }
            val overlaidUrl = fullUrl(media[overlaidIndex])
            val full by remember(overlaidUrl) { derivedStateOf { fullPictures.of(overlaidUrl) } }
            ScrubbedPicture(media[overlaidIndex], small, full, stripPictures.hasWhole(keys[overlaidIndex]), frameWith(stripHeight)) {
                // Along with its page, once that can be swiped or dragged.
                if (scrubbing.isRunning) 0f else pager.getOffsetDistanceInPages(olderPages + overlaidIndex)
            }
        }
        if (hasStrip) Box(Modifier.fillMaxSize().room(frameWith(stripHeight), null, { 1f }).onSizeChanged { room = it })
        if (item == null && hasScrubbed()) LoadingPlace(frameWith(stripHeight))
        TopAppBar(
            title = {
                Column {
                    if (item != null) {
                        Text(
                            item.title.ifEmpty { stringResource(if (item.kind.isVideo) R.string.video else R.string.image) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    item?.sender?.let { SentLine(it, item.sentAt) }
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
                    isZoomed,
                    enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec()),
                    exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()),
                ) {
                    ViewerButton(
                        R.drawable.ic_symbol_zoom_in_map,
                        stringResource(R.string.reset_zoom),
                        { currentKey?.let { animateZoom(it, Zoom()) } },
                    )
                }
                if (item != null) {
                    // Before the others, so that they keep their places.
                    if (playback.hasPicture && !playback.failed && playback.key == currentKey &&
                        FloatingVideo.isPossible(platformContext)
                    ) {
                        ViewerButton(
                            R.drawable.ic_symbol_picture_in_picture_alt,
                            stringResource(R.string.picture_in_picture),
                            {
                                val size = playback.videoSize
                                playback.takeIf { FloatingVideo.isAllowed(platformContext) }?.handOver()?.let {
                                    val shown = Screen.MediaViewer(listOf(item), feed = screen.feed)
                                    FloatingVideo.open(
                                        platformContext,
                                        FloatingVideo.Playing(it, absolute(item.url), size, shown, viewModel.owner),
                                    )
                                    back()
                                }
                            },
                        )
                    }
                    // A site's video, such as YouTube's, has no file, only its link.
                    val file = environment.file(item.url, item.title, isPicture = item.kind == MediaKind.IMAGE).takeIf { item.isFile }
                    if (FileDownloads.canSave && file != null) {
                        ViewerButton(
                            R.drawable.ic_symbol_download,
                            stringResource(R.string.audio_download),
                            { environment.onFile(file, FileAction.SAVE) },
                        )
                    }
                    ViewerButton(
                        R.drawable.ic_symbol_share,
                        stringResource(if (file != null) R.string.file_share else R.string.link_share),
                        { if (file != null) environment.onFile(file, FileAction.SHARE) else shareLink(platformContext, item.url) },
                    )
                    ViewerButton(
                        R.drawable.ic_symbol_open_in_new,
                        stringResource(if (item.kind == MediaKind.VIDEO) R.string.open_in_other_app else R.string.open_in_browser),
                        { onOpenExternally(item) },
                    )
                }
            },
            windowInsets = insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = OnPicture.bar,
                titleContentColor = OnPicture.text,
                navigationIconContentColor = OnPicture.text,
                actionIconContentColor = OnPicture.text,
            ),
        )
        // The video's controls and the filmstrip, as one bar.
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    val shown = bars.value
                    translationY = size.height * (1f - shown)
                    alpha = shown.coerceIn(0f, 1f) * (1f - dragged() / BAR_FADE).coerceIn(0f, 1f)
                }
                .fadingWith(morph, stripLayer)
                .background(if (hasStrip || playback.key != null) OnPicture.bar else Color.Transparent)
                .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        ) {
            if (playback.key != null && !playback.failed) PlaybackControls(playback)
            if (hasStrip) {
                Filmstrip(
                    media,
                    keys,
                    olderEnd,
                    newerEnd,
                    stripPictures,
                    current.coerceIn(0, media.lastIndex),
                    position,
                    scrubbing,
                    onTap = { index ->
                        if (index in media.indices && abs(index - paged()) == 1 && !scrubbing.isRunning && !pager.isScrollInProgress) {
                            scope.launch { pager.animateScrollToPage(olderOffset + index) }
                        } else if (index != current) {
                            scrubbing.goTo(index, position(), zoomSpec)
                        }
                    },
                    onRetry = viewModel::retry,
                    onPicture = { key, picture -> smallPictures[key] = picture },
                    playing = playback.key.takeIf { !playback.failed },
                    shift = with(LocalDensity.current) {
                        (insets.getRight(this, LayoutDirection.Ltr) - insets.getLeft(this, LayoutDirection.Ltr)) / 2f
                    },
                )
            }
        }
    }
}

/**
 * The picture of the [media] in the middle of the filmstrip while that's moved, as large as its page will have it: the small one, or
 * the [full] one if that's in memory. What's in memory of the small one ([kept]) shows at once. It's [pagesAway] from the middle.
 */
@Composable
private fun ScrubbedPicture(
    media: ViewerMedia,
    kept: MemoryCache.Key?,
    full: Image?,
    isFetched: Boolean,
    frame: ViewerFrame,
    pagesAway: () -> Float,
) {
    val layer = Modifier.graphicsLayer {
        val shown = Zoom().dragged(frame.drag)
        scaleX = shown.scale
        scaleY = shown.scale
        translationX = shown.offset.x + pagesAway() * (size.width + PageSpacing.toPx())
        translationY = shown.offset.y
        alpha = frame.drag.alpha()
    }
    Box(Modifier.fillMaxSize().then(layer).room(frame, null, { frame.bars.value }), Alignment.Center) {
        if (full != null) {
            val context = LocalPlatformContext.current
            Image(
                remember(full) { full.asPainter(context) },
                contentDescription = null,
                Modifier.fillMaxSize(),
                contentScale = WholePixelFit,
            )
        } else {
            // As large as the picture will be.
            if (kept == null && media.aspect != null) {
                Box(Modifier.aspectRatio(media.aspect).background(OnPicture.track.copy(alpha = 0.15f)))
            }
            SmallImage(media, isFetched, WholePixelFit, kept)
        }
        if (media.kind.isVideo) PlayMark()
    }
}

private val PageSpacing = 16.dp

/** What the viewer opened from: the picture in Coil's memory cache, and its width over its height. */
private class Opened(val cacheKey: MemoryCache.Key?, val aspect: Float)

/** A spot no picture has, to leave without shrinking into one. */
private object NoSpot

/** How many small pictures ahead, each way, are fetched before they're swiped to. */
private const val PREFETCH_THUMBNAILS = 3

/** How far up or down, of the screen's height, a picture is let go to close the viewer. */
private const val DISMISS_DISTANCE = 0.15f

/** Or how fast. */
private val DISMISS_VELOCITY = 1000.dp

/** How long the black takes to thin to where the drag has it, once there's something below it. */
private const val REVEAL_MILLIS = 100

/** From when the filmstrip has stopped until the full picture is loaded. */
private const val FULL_AFTER = 300L

/** From when a page has settled until the feed below goes to its message. */
private const val FEED_AFTER = 300L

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

/** How long the bars stay over a video that plays. */
private const val BARS_MILLIS = 3000L

/** The longest the filmstrip's picture stands in for a page that doesn't show as much yet. */
private const val ARRIVE_MILLIS = 1000L

/** How many items there are to be on each side of the one shown, or of where the filmstrip will stop: more than a fast fling passes. */
private const val ITEMS_AHEAD = 50

/** The same until the viewer is used for more than the item it opened with: two screens of the filmstrip. */
private const val IDLE_ITEMS_AHEAD = 16

/** So near an end, more are looked for as far as it takes, even before anything was swiped. */
private const val NEXT_IS_END = 3

private const val OLDER_END = "older end"
private const val NEWER_END = "newer end"

/** An image or a video that can be saved and shared, not a video's page. */
private val ViewerMedia.isFile get() = kind == MediaKind.IMAGE || kind == MediaKind.VIDEO

/** Whether this is [other], the same picture or video in the same message. */
private fun ViewerMedia.isSameAs(other: ViewerMedia?) =
    other != null && messageId == other.messageId && spotKey == other.spotKey && url == other.url

/** Keys for the pager that stay with each item as more come at the ends: its message and its place there. */
private fun keysOf(media: List<ViewerMedia>): List<String> {
    val seen = HashMap<Any?, Int>()
    return media.map { item ->
        val owner: Any? = item.messageId ?: item.url
        val n = seen.merge(owner, 1, Int::plus)!! - 1
        "$owner/$n"
    }
}

/** In place of an item that isn't known yet, past the last one at an end. */
@Composable
private fun LoadingPlace(frame: ViewerFrame) = Box(
    Modifier.fillMaxSize().graphicsLayer {
        val shown = Zoom().dragged(frame.drag)
        translationX = shown.offset.x
        translationY = shown.offset.y
        alpha = frame.drag.alpha()
    }.room(frame, null, { frame.bars.value }),
    Alignment.Center,
) { CenteredLoadingIndicator(Modifier.loadingSemantics(), OnPicture.text) }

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
