package dev.ondt.zulix.ui.media

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.generateDecayAnimationSpec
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import dev.ondt.zulix.data.VideoFrame
import dev.ondt.zulix.ui.ViewerMedia
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.theme.OnPicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The filmstrip while it's moved by itself, by a finger, a fling or a tap, rather than along with the pages. The viewer then shows
 * the small picture of the item in the middle, and the pager only goes there at the end ([onArrive]).
 *
 * Positions are in items. Its own is counted from the item the viewer opened with, which stays right while older ones are put before it.
 */
@Stable
internal class Scrubbing(private val scope: CoroutineScope) {
    private var own by mutableStateOf<Float?>(null)

    /** The place of the item the viewer opened with among all [count] of them. */
    var origin by mutableIntStateOf(0)
    var count by mutableIntStateOf(1)

    /** Until the pager is there too. */
    val isRunning by derivedStateOf { own != null }

    /** Whether a finger, or the fling after it, moves it. */
    var isByHand by mutableStateOf(false)
        private set

    /** Whether it moves or is held. */
    var isMoving by mutableStateOf(false)
        private set

    /** Brings the pager to the item, and returns once its page can be seen. */
    var onArrive: suspend (index: Int) -> Unit = {}
    private var job: Job? = null

    /** Where it is with [origin] as the caller has it, or null while it follows the pager. */
    fun position(origin: Int): Float? = own?.plus(origin)

    private fun range() = -origin.toFloat()..(count - 1 - origin).toFloat().coerceAtLeast(-origin.toFloat())

    fun start(from: Float) {
        job?.cancel()
        if (own == null) own = (from - origin).coerceIn(range())
        isByHand = true
        isMoving = true
    }

    fun moveBy(items: Float) {
        own = own?.plus(items)?.coerceIn(range())
    }

    /** Let go at [velocity] items a second: it runs on and stops with an item in the middle. */
    fun release(velocity: Float) = run {
        val from = own ?: return@run
        val carried = from + (FlingDecay.getTargetValue(0f, velocity))
        val target = carried.coerceIn(range()).roundToInt().toFloat()
        val way = target - from
        if (abs(way) >= 1f && sign(way) == sign(velocity)) {
            // The speed that ends exactly there, which differs little from the finger's.
            val exact = way * FLING_FRICTION * DECAY_FRICTION + sign(way) * FLING_END
            // As with Android's own lists, flings don't follow the animation scale.
            withContext(FullDuration) {
                AnimationState(from, exact).animateDecay(FlingDecay.generateDecayAnimationSpec<Float>()) { own = value }
            }
        } else {
            animate(from, target, velocity, SnapSpec) { value, _ -> own = value.coerceIn(range()) }
        }
        own = target
    }

    fun goTo(index: Int, from: Float, spec: AnimationSpec<Float>) {
        isByHand = false
        run {
            val start = own ?: (from - origin)
            val target = (index - origin).toFloat()
            animate(start, target, animationSpec = spec) { value, _ -> own = value.coerceIn(range()) }
            own = target
        }
    }

    private fun run(move: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            isMoving = true
            move()
            isMoving = false
            isByHand = false
            own?.let { onArrive(it.roundToInt() + origin) }
            own = null
        }
    }

    private object FullDuration : MotionDurationScale {
        override val scaleFactor = 1f
    }

    private companion object {
        /** The friction of Compose's exponential decay, and how much of it the strip has. */
        const val DECAY_FRICTION = 4.2f
        const val FLING_FRICTION = 0.6f

        /** In items a second, how slow a fling is at its end. */
        const val FLING_END = 0.3f
        val FlingDecay = FloatExponentialDecaySpec(FLING_FRICTION, FLING_END)
        val SnapSpec = spring<Float>(stiffness = 600f)
    }
}

/**
 * A row of small pictures of all the [media], at the bottom of the viewer: the one shown is in the middle, larger, outlined and with more room
 * around it, and the others are darker. As in the galleries of phones, dragging it goes through the media under the finger, a fling runs on, and a tap goes to
 * an item. While pages are swiped, it moves along ([position], in items).
 */
@Composable
internal fun Filmstrip(
    media: List<ViewerMedia>,
    keys: List<String>,
    current: Int,
    position: () -> Float,
    scrubbing: Scrubbing,
    onTap: (Int) -> Unit,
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

    // From the middle of the strip to that of the item [distance] items on.
    fun centerOf(distance: Float) = distance * pitch + distance.coerceIn(-1f, 1f) * aside

    val aroundIt = ceil((width / 2f + abs(shift)) / pitch).toInt()
    val latestWindow by remember(keys, aroundIt, position) {
        derivedStateOf {
            val middle = position().roundToInt()
            (middle - aroundIt).coerceAtLeast(0)..(middle + aroundIt).coerceAtMost(keys.lastIndex)
        }
    }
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
    val description = stringResource(R.string.media_strip)
    val place = stringResource(R.string.media_place, current + 1, media.size)
    val last = media.lastIndex
    Layout(
        content = {
            for (index in window) {
                val item = media[index]
                key(keys[index]) {
                    // How near the middle it is, from 0 to 1.
                    val near = { (1f - abs(index - position())).coerceAtLeast(0f) }
                    SmallPicture(item, keys[index], scrubbing.isMoving, hasIcon = keys[index] != playing, near, onPicture)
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
            }
            .pointerInput(pitch, aside, shift, keys, position) {
                detectTapGestures { at ->
                    val now = latestPosition()
                    val distance = at.x - size.width / 2f - shift
                    latestWindow.minByOrNull { abs(centerOf(it - now) - distance) }?.let(latestTap)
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
                }
            }
        }
    }
}

@Composable
private fun SmallPicture(
    media: ViewerMedia,
    key: String,
    isWaiting: Boolean,
    hasIcon: Boolean,
    near: () -> Float,
    onPicture: (String, MemoryCache.Key) -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            // The one shown has an outline, and the others are darker. In drawing, as it changes with every step of a drag.
            .drawWithContent {
                drawContent()
                val shown = near()
                val corner = Corner.toPx()
                if (shown < 1f) drawRoundRect(OnPicture.behind, cornerRadius = CornerRadius(corner), alpha = DIMMED * (1f - shown))
                if (shown > 0f) {
                    val out = (OutlineGap + Outline / 2).toPx()
                    drawRoundRect(
                        OnPicture.text,
                        topLeft = Offset(-out, -out),
                        size = Size(size.width + 2 * out, size.height + 2 * out),
                        cornerRadius = CornerRadius(corner + out),
                        style = Stroke(Outline.toPx()),
                        alpha = shown,
                    )
                }
            }
            .clip(RoundedCornerShape(Corner))
            .background(OnPicture.track),
        contentAlignment = Alignment.Center,
    ) {
        SmallImage(media, isWaiting, ContentScale.Crop, onLoad = { onPicture(key, it) })
        if (media.kind.isVideo && hasIcon) {
            Box(Modifier.size(Badge).clip(RoundedCornerShape(percent = 50)).background(OnPicture.bar), Alignment.Center) {
                AppIcon(R.drawable.ic_symbol_play_arrow_filled, size = BadgeIcon, tint = OnPicture.text)
            }
        }
    }
}

/**
 * The small picture of [media]. While it [isWaiting], as the strip runs past, no video is read for its frame: only a frame kept from
 * before shows, and the others follow once the strip stops. What's in memory as [kept] shows at once.
 */
@Composable
internal fun SmallImage(
    media: ViewerMedia,
    isWaiting: Boolean,
    contentScale: ContentScale,
    kept: MemoryCache.Key? = null,
    onLoad: (MemoryCache.Key) -> Unit = {},
) {
    val context = LocalPlatformContext.current
    var attempt by remember(media) { mutableIntStateOf(0) }
    var hasFailed by remember(media, attempt) { mutableStateOf(false) }
    if (hasFailed && !isWaiting && attempt == 0) LaunchedEffect(media) { attempt++ }
    // Coil takes requests that differ only in their policy for the same one.
    key(media, attempt) {
        val request = remember {
            media.smallPicture()?.let {
                ImageRequest.Builder(context).data(it).crossfade(false).placeholderMemoryCacheKey(kept).apply {
                    if (isWaiting && media.kind == MediaKind.VIDEO) networkCachePolicy(CachePolicy.DISABLED)
                }.build()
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
    if (kind == MediaKind.VIDEO) VideoFrame(it) else it.replace(MovingThumbnail, "$1")
}

private val MovingThumbnail = Regex("-anim(\\.[a-z]+)$")

/** A fast fling would run the ticks into one long buzz. */
private const val TICK_GAP_NANOS = 50_000_000L

/** The small pictures, and the one of the item shown. With the gap, each has 48 dp to tap. */
private val Small = 44.dp
private val Large = 56.dp
private val Gap = 4.dp
private val CurrentGap = 12.dp
private val Corner = 8.dp
private val Outline = 2.dp
private val OutlineGap = 2.dp

/** How dark those not shown are. */
private const val DIMMED = 0.45f
private val Badge = 24.dp
private val BadgeIcon = 16.dp

internal val FilmstripHeight = Large + 16.dp
