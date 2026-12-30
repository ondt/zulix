package dev.ondt.zulix.ui.media

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.data.StripCopy
import dev.ondt.zulix.data.VideoFrame
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * The filmstrip while it's moved by itself, by a finger, a fling or a tap, rather than along with the pages. The viewer then shows
 * the picture of the item in the middle, the full one once it rests there ([isResting]), and the pager only goes there at the end
 * ([onArrive]).
 *
 * Only one of the two is ever moved. A touch on the picture ends the strip's movement at once ([touch]), so that the pager has the
 * item shown before the finger has moved, and the strip ends the pager's when it's dragged or tapped.
 *
 * Positions are in items. Its own is counted from the item the viewer opened with, which stays right while older ones are put before it.
 */
@Stable
internal class Scrubbing(private val scope: CoroutineScope) {
    private var own by mutableStateOf<Float?>(null)

    /** How far it still is from where the pager is, once that has been stopped between two items. */
    private var lean by mutableFloatStateOf(0f)

    /** The place of the item the viewer opened with among all [count] of them. */
    var origin by mutableIntStateOf(0)
    var count by mutableIntStateOf(1)

    val isRunning by derivedStateOf { own != null }

    /** Whether a finger, or the fling after it, moves it. */
    var isByHand by mutableStateOf(false)
        private set

    /** Whether it moves or is held. */
    var isMoving by mutableStateOf(false)
        private set

    /** Where it will stop, known as soon as it's let go or tapped. Before the first item and after the last one if more may be there. */
    val heading: Int? get() = ownHeading?.plus(origin)
    private var ownHeading by mutableStateOf<Int?>(null)

    /** How many empty places there are before the first item and after the last one, for those not known yet. */
    var placesBefore = 0
    var placesAfter = 0

    /** Whether it only stops at an end, as more may come there, or bounces off it. */
    var hasMoreBefore = false
    var hasMoreAfter = false

    /** Whether it rests on an empty place, until that has its item. */
    private var isWaiting = false

    /** Has the pager at the item in its next layout, and ends whatever moves it. */
    var onArrive: (index: Int) -> Unit = {}
    private var job: Job? = null
    private var isPictureTouched = false

    /** The item under a finger that has held the strip still for [REST_MILLIS]. */
    private var restsAt by mutableStateOf<Int?>(null)

    /** Whether a finger holds it still, also at an empty place, whose item may come. */
    val isResting by derivedStateOf { restsAt != null && own?.roundToInt() == restsAt }

    /** Keeps [isResting], until cancelled. A finger is never quite still, so it may move by [REST_SLACK] from where it came to rest. */
    suspend fun watchRests() {
        snapshotFlow { own.takeIf { isByHand && ownHeading == null } }
            // Compared with the last one that went through, which is where it came to rest.
            .distinctUntilChanged { from, now ->
                from != null && now != null && from.roundToInt() == now.roundToInt() && abs(now - from) <= REST_SLACK
            }
            .collectLatest {
                restsAt = null
                if (it == null) return@collectLatest
                delay(REST_MILLIS)
                restsAt = it.roundToInt()
            }
    }

    /** How it goes a little past the item it snaps to and back, or null where it stops there. */
    var bounce: FiniteAnimationSpec<Float>? = null

    /** Where it is among the items [within] with [origin] as the caller has it, and the pager at [paged]. */
    fun position(origin: Int, within: ClosedFloatingPointRange<Float>, paged: () -> Float): Float =
        own?.plus(origin) ?: (paged().coerceIn(within) + lean)

    private fun range(): ClosedFloatingPointRange<Float> {
        val first = -(origin + placesBefore).toFloat()
        return first..(count - 1 - origin + placesAfter).toFloat().coerceAtLeast(first)
    }

    /** [value] within the [range]. Where that got shorter meanwhile, as the end was found, it stays where it is until it's let go. */
    private fun kept(value: Float): Float {
        val range = range()
        val at = own ?: value
        return value.coerceIn(minOf(range.start, at), maxOf(range.endInclusive, at))
    }

    /** A finger is on the picture, or no longer is. Returns whether that stopped the strip. */
    fun touch(isDown: Boolean): Boolean {
        isPictureTouched = isDown
        return isDown && stop()
    }

    /** Ends its movement with the item in its middle, and leaves the rest to the pager. */
    fun stop(): Boolean {
        val at = own?.takeUnless { isWaiting } ?: return false
        arrive()
        if (isWaiting) return true
        val rest = at - at.roundToInt()
        lean = rest
        job = scope.launch {
            withContext(FullDuration) { animate(rest, 0f, animationSpec = SnapSpec) { value, _ -> lean = value } }
        }
        return true
    }

    private fun arrive() {
        job?.cancel()
        isMoving = false
        isByHand = false
        val at = own?.roundToInt() ?: return
        isWaiting = at + origin !in 0..<count
        if (isWaiting) {
            own = at.toFloat()
            ownHeading = at
            return
        }
        ownHeading = null
        onArrive(at + origin)
        own = null
    }

    /** More items are known, or an end: an empty place it rests on now has its item, or isn't there and it goes back to the last one. */
    fun onItemsChanged() {
        val at = own?.takeIf { isWaiting } ?: return
        val range = range()
        if (at.roundToInt() + origin in 0..<count) return arrive()
        if (at in range) return
        isWaiting = false
        isMoving = true
        ownHeading = at.coerceIn(range).roundToInt()
        job = scope.launch {
            withContext(FullDuration) { animate(at, at.coerceIn(range), animationSpec = ReturnSpec) { value, _ -> own = value } }
            arrive()
        }
    }

    /** Takes over from the pager, which is at [from]. */
    private fun take(from: Float) {
        job?.cancel()
        if (own == null) {
            onArrive(from.roundToInt())
            own = (from - origin).coerceIn(range())
            lean = 0f
        }
        ownHeading = null
        isWaiting = false
        isMoving = true
    }

    fun start(from: Float) {
        if (isPictureTouched) return
        take(from)
        isByHand = true
    }

    fun moveBy(items: Float) {
        own = own?.plus(items)?.let(::kept)
    }

    /** Let go at [velocity] items a second: it runs on and snaps to an item. */
    fun release(velocity: Float) {
        val from = own ?: return
        ownHeading = landingOf(from, velocity).roundToInt()
        job = scope.launch {
            withContext(FullDuration) {
                var speed = velocity
                if (abs(speed) > SNAP_SPEED) {
                    AnimationState(from, speed).animateDecay(exponentialDecay(FLING_FRICTION)) {
                        own = kept(value)
                        speed = this.velocity
                        if (abs(speed) <= SNAP_SPEED || own != value) cancelAnimation()
                    }
                }
                snap(speed.coerceIn(-SNAP_SPEED, SNAP_SPEED), hasMoved = own != from)
            }
            arrive()
        }
    }

    /** About where [release] ends: the fling as far as it goes, and then on to the next item. */
    private fun landingOf(from: Float, velocity: Float): Float {
        val speed = abs(velocity)
        if (speed < HELD_SPEED) return from
        val fling = exponentialDecay<Float>(FLING_FRICTION)
        val way = if (speed > SNAP_SPEED) fling.calculateTargetValue(0f, speed) - fling.calculateTargetValue(0f, SNAP_SPEED) else 0f
        return from + (way + 0.5f + minOf(speed, SNAP_SPEED) / sqrt(SNAP_STIFFNESS)) * sign(velocity)
    }

    /** Goes to the item it's heading for at [speed], which stays the one whichever way the spring swings. */
    private suspend fun snap(speed: Float, hasMoved: Boolean) {
        val at = own ?: return
        val end = at.coerceIn(range())
        if (abs(at - end) >= 1f) {
            // The end was found nearer than it went.
            ownHeading = end.roundToInt()
            return animate(at, end, animationSpec = ReturnSpec) { value, _ -> own = value }
        }
        // The least a spring needs to stop from that speed without a jolt or, without a bounce, going too far.
        val soonest = at + speed / sqrt(SNAP_STIFFNESS)
        val target = when {
            abs(speed) < HELD_SPEED -> round(at)
            speed > 0f -> ceil(soonest)
            else -> floor(soonest)
        }.coerceIn(range())
        val bounce = bounce
        // Already at the end, it only bounces off it if it came from elsewhere.
        if (at == target && (bounce == null || !hasMoved)) return
        val before = if (bounce == null || hasMoreBefore) 0f else PAST
        val after = if (bounce == null || hasMoreAfter) 0f else PAST
        animate(at, target, speed, bounce ?: SnapSpec) { value, _ ->
            val range = range()
            own = value.coerceIn(minOf(range.start - before, at), maxOf(range.endInclusive + after, at))
        }
    }

    fun goTo(index: Int, from: Float, spec: AnimationSpec<Float>) {
        if (isPictureTouched) return
        take(from)
        isByHand = false
        ownHeading = index - origin
        job = scope.launch {
            animate(own ?: return@launch, (index - origin).toFloat(), animationSpec = spec) { value, _ -> own = kept(value) }
            arrive()
        }
    }

    private object FullDuration : MotionDurationScale {
        override val scaleFactor = 1f
    }

    /**
     * How the strip runs on and stops. A fling slows down only to [SNAP_SPEED]. From there, one of any strength has only a snap of at
     * most 0.35 s left, while the rest of the decay would take 1.4 s for four more items. The spring goes on at about that speed,
     * neither slower nor faster, so a [bounce] is the larger the faster it was let go, up to about a seventh of an item.
     * As with Android's own lists, none of it follows the animation scale.
     */
    private companion object {
        /** Of Compose's exponential decay. */
        const val FLING_FRICTION = 0.6f

        /** In items a second. */
        const val SNAP_SPEED = 10f
        const val SNAP_STIFFNESS = 600f

        /** Let go more slowly, it was held, and goes to the nearest item. */
        const val HELD_SPEED = 1f

        /** The most it may go past the ends, in items: less than half, where the next one would be the one shown. */
        const val PAST = 0.4f

        /** Longer than a finger takes to turn around, and shorter than a look at a picture. */
        const val REST_MILLIS = 200L

        /** In items: about 5 dp. */
        const val REST_SLACK = 0.1f

        /** Back over empty places to the last item, without a hurry. */
        val ReturnSpec = spring(dampingRatio = 1f, stiffness = 120f, visibilityThreshold = 0.004f)

        /** Until within half a pixel. */
        val SnapSpec = spring(stiffness = SNAP_STIFFNESS, visibilityThreshold = 0.004f)
    }
}

/**
 * A row of small pictures of all the [media], at the bottom of the viewer: the one shown is in the middle, larger and with more room
 * around it, and the others are darker. As in the galleries of phones, dragging it goes through the media under the finger, a fling runs on, and a tap goes to
 * an item. While pages are swiped, it moves along ([position], in items).
 */
@Composable
internal fun Filmstrip(
    media: List<ViewerMedia>,
    keys: List<String>,
    /** Whether there may be more past each end, which has a tile of its own then. */
    older: GalleryEnd,
    newer: GalleryEnd,
    pictures: StripPictures,
    current: Int,
    position: () -> Float,
    scrubbing: Scrubbing,
    onTap: (Int) -> Unit,
    /** To try again at an end that has [stopped][GalleryEnd.STOPPED]. */
    onRetry: (older: Boolean) -> Unit,
    /** A small picture's key in Coil's memory cache, once it's loaded. */
    onPicture: (key: String, picture: MemoryCache.Key) -> Unit,
    /** The video that plays, by its key, which has no play icon then. */
    playing: String?,
    /** How far the middle of the screen is from the strip's own, in pixels, as the system's bars differ at the sides. */
    shift: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val pitch = with(density) { (Small + Gap).toPx() }
    val aside = with(density) { ((Large - Small) / 2 + CurrentGap - Gap).toPx() }
    var width by remember { mutableIntStateOf(0) }
    val latestPosition by rememberUpdatedState(position)
    val latestTap by rememberUpdatedState(onTap)
    val latestTileTap by rememberUpdatedState { index: Int ->
        val end = if (index < 0) older else newer
        if (index !in keys.indices && end == GalleryEnd.STOPPED) onRetry(index < 0) else latestTap(index)
    }
    val retry = stringResource(R.string.retry)

    // From the middle of the strip to that of the item [distance] items on.
    fun centerOf(distance: Float) = distance * pitch + distance.coerceIn(-1f, 1f) * aside

    val aroundIt = ceil((width / 2f + abs(shift)) / pitch).toInt()
    // With those not known yet, or the one that says it stopped, before the first item and after the last one.
    val all = -older.places..keys.lastIndex + newer.places
    val latestWindow by remember(all, aroundIt, position) {
        derivedStateOf {
            val middle = position().roundToInt()
            (middle - aroundIt).coerceAtLeast(all.first)..(middle + aroundIt).coerceAtMost(all.last)
        }
    }
    LaunchedEffect(pictures, media, position, aroundIt) {
        snapshotFlow {
            val middle = position().roundToInt()
            // Not for each one it passes.
            val near = if (scrubbing.isMoving) middle.floorDiv(WANT_EVERY) * WANT_EVERY else middle
            StripPictures.Place(near, scrubbing.heading, scrubbing.isMoving)
        }.collect { pictures.want(media, keys, it, aroundIt + WANT_EVERY) }
    }
    LaunchedEffect(pictures) { pictures.load() }
    // The one composed, for the layout below.
    val window = latestWindow
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(scrubbing, position) {
        var last = 0L
        // Android's tick for a selection with many choices, a light one that follows the phone's haptics setting.
        snapshotFlow { position().roundToInt() }.drop(1).collect {
            val now = System.nanoTime()
            if (!scrubbing.isByHand || now - last < TICK_GAP_NANOS) return@collect
            last = now
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    val shape = MaterialTheme.shapes.extraSmall
    val description = stringResource(R.string.media_strip)
    val place = stringResource(R.string.media_place, current + 1, media.size)
    val last = media.lastIndex
    Layout(
        content = {
            for (index in window) {
                val item = media.getOrNull(index)
                if (item == null) {
                    key(index) { EndTile(isStopped = (if (index < 0) older else newer) == GalleryEnd.STOPPED) }
                    continue
                }
                key(keys[index]) {
                    // How near the middle it is, from 0 to 1.
                    val near = { (1f - abs(index - position())).coerceAtLeast(0f) }
                    SmallPicture(item, keys[index], pictures, hasIcon = keys[index] != playing, near, onPicture)
                }
            }
        },
        modifier
            .fillMaxWidth()
            .height(FilmstripHeight)
            // With gesture navigation, a drag from the screen's edge is the strip's.
            .systemGestureExclusion()
            .onSizeChanged { width = it.width }
            .clearAndSetSemantics {
                contentDescription = description
                stateDescription = place
                progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
                setProgress { value ->
                    val to = value.roundToInt().coerceIn(0, last)
                    if (to == current) return@setProgress false
                    onTap(to)
                    true
                }
                if (older == GalleryEnd.STOPPED || newer == GalleryEnd.STOPPED) {
                    customActions = listOf(
                        CustomAccessibilityAction(retry) {
                            if (older == GalleryEnd.STOPPED) onRetry(true)
                            if (newer == GalleryEnd.STOPPED) onRetry(false)
                            true
                        },
                    )
                }
            }
            .pointerInput(pitch, aside, shift, keys, position) {
                detectTapGestures { at ->
                    val now = latestPosition()
                    val distance = at.x - size.width / 2f - shift
                    val tapped = latestWindow.minByOrNull { abs(centerOf(it - now) - distance) } ?: return@detectTapGestures
                    latestTileTap(tapped)
                }
            }
            .draggable(
                rememberDraggableState { scrubbing.moveBy(-it / pitch) },
                Orientation.Horizontal,
                startDragImmediately = scrubbing.isByHand,
                onDragStarted = { scrubbing.start(latestPosition()) },
                onDragStopped = { scrubbing.release(-it / pitch) },
            ),
    ) { measurables, constraints ->
        val first = window.first
        val side = Large.roundToPx()
        val small = Small / Large
        val corner = shape.topStart.toPx(Size(side.toFloat(), side.toFloat()), this)
        val placeables = measurables.map { it.measure(Constraints.fixed(side, side)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val now = position()
            val top = (constraints.maxHeight - side) / 2
            placeables.forEachIndexed { index, placeable ->
                val distance = first + index - now
                val x = constraints.maxWidth / 2f + shift + centerOf(distance) - side / 2f
                placeable.placeWithLayer(0, top) {
                    translationX = x
                    scaleX = lerp(small, 1f, (1f - abs(distance)).coerceAtLeast(0f))
                    scaleY = scaleX
                    // The same corners however large it is.
                    clip = true
                    this.shape = RoundedCornerShape(corner / scaleX)
                }
            }
        }
    }
}

@Composable
private fun SmallPicture(
    media: ViewerMedia,
    key: String,
    pictures: StripPictures,
    hasIcon: Boolean,
    near: () -> Float,
    onPicture: (String, MemoryCache.Key) -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            // The others are darker. In drawing, as it changes with every step of a drag.
            .drawWithContent {
                drawContent()
                val shown = near()
                if (shown < 1f) drawRect(OnPicture.behind, alpha = DIMMED * (1f - shown))
            }
            .background(OnPicture.track),
        contentAlignment = Alignment.Center,
    ) {
        val copy = if (pictures.has(key)) pictures.copyOf(key) else null
        if (copy != null) {
            StripCopyImage(copy) { pictures.dropCopy(key) }
        } else {
            SmallImage(media, pictures.has(key), ContentScale.Crop, onLoad = { onPicture(key, it) })
        }
        if (media.kind.isVideo && hasIcon) {
            Box(Modifier.size(Badge).clip(RoundedCornerShape(percent = 50)).background(OnPicture.bar), Alignment.Center) {
                AppIcon(R.drawable.ic_symbol_play_arrow_filled, size = BadgeIcon, tint = OnPicture.text)
            }
        }
    }
}

/** The [copy] at the strip's size. It's square, so it never stands in for the picture itself. */
@Composable
private fun StripCopyImage(copy: StripCopy, onError: () -> Unit) {
    val context = LocalPlatformContext.current
    val request = remember(copy) { ImageRequest.Builder(context).data(copy).crossfade(false).build() }
    AsyncImage(request, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { onError() })
}

/** Past the last item at an end: an empty one for each that may still come, or the one that says they can't and a tap tries again. */
@Composable
private fun EndTile(isStopped: Boolean) = Box(
    Modifier.fillMaxSize().background(OnPicture.track.copy(alpha = if (isStopped) OnPicture.track.alpha else EMPTY)),
    Alignment.Center,
) {
    if (isStopped) AppIcon(R.drawable.ic_symbol_refresh, size = EndIcon, tint = OnPicture.text)
}

/** The empty places past an end: more than any fling passes, or the one to try again. */
internal val GalleryEnd.places
    get() = when (this) {
        GalleryEnd.MORE -> 300
        GalleryEnd.STOPPED -> 1
        GalleryEnd.DONE -> 0
    }

/**
 * The small picture of [media], from what's kept on the phone. [StripPictures] fetches the others, and [isFetched] says when that's
 * done. Until then, what's in memory as [kept] shows.
 */
@Composable
internal fun SmallImage(
    media: ViewerMedia,
    isFetched: Boolean,
    contentScale: ContentScale,
    kept: MemoryCache.Key? = null,
    onLoad: (MemoryCache.Key) -> Unit = {},
) {
    val context = LocalPlatformContext.current
    var attempt by remember(media) { mutableIntStateOf(0) }
    var hasFailed by remember(media, attempt) { mutableStateOf(false) }
    if (hasFailed && isFetched && attempt == 0) LaunchedEffect(media) { attempt++ }
    // Coil takes the same request again for the one that failed.
    key(media, attempt) {
        val request = remember {
            media.smallPicture()?.let {
                ImageRequest.Builder(context).data(it).crossfade(false).placeholderMemoryCacheKey(kept)
                    .networkCachePolicy(CachePolicy.DISABLED).build()
            }
        }
        AsyncImage(
            request,
            contentDescription = null,
            Modifier.fillMaxSize(),
            contentScale = contentScale,
            onSuccess = { state -> state.result.memoryCacheKey?.let(onLoad) },
            onError = { hasFailed = true },
        )
    }
}

/**
 * What Coil loads as the small picture: the one messages show, but the still one of a moving image. A video has its first frame,
 * under the same key as in messages.
 */
internal fun ViewerMedia.smallPicture(): Any? = thumbnail?.let {
    if (kind == MediaKind.VIDEO) {
        VideoFrame(it)
    } else if ("-anim." in it) {
        it.replace(MovingThumbnail, "$1")
    } else {
        it
    }
}

private val MovingThumbnail = Regex("-anim(\\.[a-z]+)$")

/** After how many items a strip that moves asks for other pictures. */
private const val WANT_EVERY = 4

/** A fast fling would run the ticks into one long buzz. */
private const val TICK_GAP_NANOS = 50_000_000L

/** The small pictures, and the one of the item shown. With the gap, each has 48 dp to tap. */
private val Small = 44.dp
private val Large = 56.dp
private val Gap = 4.dp
private val CurrentGap = 8.dp

/** How dark those not shown are. */
private const val DIMMED = 0.45f
private val Badge = 24.dp
private val BadgeIcon = 16.dp

/** About 24 dp once the tile is made smaller, like all but the one in the middle. */
private val EndIcon = 32.dp

/** Of white, for a tile whose item isn't known: as dark as those not shown with nothing in them yet. */
private const val EMPTY = 0.17f

/** How large a small picture is needed at most. */
internal val StripPictureSize = Large

internal val FilmstripHeight = Large + 16.dp
