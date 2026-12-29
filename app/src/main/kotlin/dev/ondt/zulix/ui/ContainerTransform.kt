package dev.ondt.zulix.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import androidx.compose.ui.util.lerp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import coil3.memory.MemoryCache
import dev.ondt.zulix.ui.theme.Veil
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/*
 * Material's container transform, for a screen that opens out of something on the screen below:
 * the New message button grows into the new conversation, a picture in a message grows into the
 * media viewer, and going back shrinks them into it again.
 *
 * The values are those of Material Components for Android's MaterialContainerTransform with the
 * Material 3 theme (see ScreenMotion's container transform region). Compose's shared elements
 * (SharedTransitionLayout, sharedBounds) aren't used: they draw what they share in an overlay
 * above everything, outside the layers of the screen it's on, so a back gesture couldn't shrink
 * it with the screen ([ScreenBack]), and the way back would jump from the shrunk screen to full
 * size first. Here the screen draws the transform itself, inside the gesture's layer, so it starts
 * from wherever the gesture left it.
 *
 * How it fits together:
 * - Something a screen can open from remembers a [MorphSpot] and calls [MorphSpot.open] around
 *   its navigation. The spot keeps its place in the window, and for a container its drawing.
 * - The screen opened gets an [Opening] for as long as it's in the back stack, and its entry
 *   carries its key in its metadata ([ContainerTransform.metadata]), so [ScreenStack]
 *   can tell it opens from a spot ([ContainerTransform.opens]) and hold both screens still
 *   ([ScreenMotion.Container]) while [ContainerTransform.decorator] draws the transform.
 * - Going back, the spot is looked for again once the screen below is laid out. If it's gone
 *   (scrolled away, the feed changed), the screen leaves as it would without one.
 */

/** How a spot looks as a container: a button's color, corners and elevation. */
@Immutable
internal data class ContainerLook(val color: Color, val shape: Shape, val elevation: Dp)

/**
 * A floating action button as a container: Material's FAB color and shape (both defaults of
 * FloatingActionButton, and the same in SmallExtendedFloatingActionButton) and its resting elevation, level 3.
 */
@Composable
internal fun fabLook() = ContainerLook(
    FloatingActionButtonDefaults.containerColor,
    FloatingActionButtonDefaults.shape,
    elevation = 6.dp,
)

/** Where a screen was opened from, kept while the screen is in the back stack. */
@Immutable
internal class Opening(
    val key: Any,
    /** Where the spot was in the window, to tell two spots with the same key apart on the way back. */
    val near: Rect,
    /** Null for a picture, which the screen moves itself ([EntryMorph.spotIn]). */
    val look: ContainerLook?,
    /** The picture the spot showed, in Coil's memory cache, for the screen to show until its own is loaded. */
    val cacheKey: MemoryCache.Key?,
    /** The spot's width over its height, all of it, also where some of it is cut off. */
    val aspect: Float,
)

/** Fades out the bottom of what's in it into the background, for a [MorphSpot] there to know how it looks. */
@Stable
internal class EdgeFade(
    /** The height of the fade, in pixels. */
    val height: Float,
    /** How much of the background covers the very edge, 0 for no fade now. */
    val strength: () -> Float,
) {
    /** What ends at the edge. */
    var coordinates: LayoutCoordinates? = null
}

/** The fade over what's being composed, or null. */
internal val LocalEdgeFade = staticCompositionLocalOf<EdgeFade?> { null }

/** Where a picture is and how much of it shows, in the space of the screen that moves it ([EntryMorph.spotIn]). */
@Immutable
internal class SpotPlace(
    /** All of the picture, also what's cut off. */
    val whole: Rect,
    /** The part that isn't cut off, by "Show more", the edge of the feed or anything else that clips. */
    private val visible: Rect,
    /** Where a fade over it starts and ends, and how much it covers at its end ([EdgeFade.strength]). */
    private val fadeTop: Float,
    private val fadeBottom: Float,
    private val fadeStrength: Float,
    /** How round the spot's corners are, in pixels. The whole picture's are square. */
    private val corner: Float,
) {
    /**
     * Draws the picture moved to [now] by [draw], [progress] of the way from here (0) to the whole
     * picture (1): cut off and faded here as in the message, with the rest coming out on the way.
     */
    fun DrawScope.drawPart(now: Rect, progress: Float, draw: DrawScope.() -> Unit) {
        val left = 1f - progress.coerceIn(0f, 1f)
        val isFaded = fadeStrength > 0f && fadeTop < visible.bottom
        if (left == 0f || (visible == whole && !isFaded && corner == 0f) || whole.isEmpty) return draw()
        val scaleX = now.width / whole.width
        val scaleY = now.height / whole.height
        val part = Rect(
            now.left + (visible.left - whole.left) * scaleX * left,
            now.top + (visible.top - whole.top) * scaleY * left,
            now.right - (whole.right - visible.right) * scaleX * left,
            now.bottom - (whole.bottom - visible.bottom) * scaleY * left,
        )
        if (corner > 0f) {
            val outline = Path().apply { addRoundRect(RoundRect(part, CornerRadius(corner * scaleX * left))) }
            return clipPath(outline) { draw() }
        }
        clipRect(part.left, part.top, part.right, part.bottom) {
            if (!isFaded) return@clipRect draw()
            // The picture gives way to what's behind it, which looks just like the background over it.
            // The fade stays at the edge where it's cut off, so the rest never gets see-through.
            val canvas = drawContext.canvas
            canvas.saveLayer(part, Paint())
            draw()
            val fade = Brush.verticalGradient(
                0f to Color.Transparent,
                1f to Color.Black.copy(alpha = fadeStrength * left),
                startY = part.bottom + fadeTop - visible.bottom,
                endY = part.bottom + fadeBottom - visible.bottom,
            )
            drawRect(fade, part.topLeft, part.size, blendMode = BlendMode.DstOut)
            canvas.restore()
        }
    }
}

/**
 * Something on a screen that another screen can open out of. See [rememberMorphSpot] and
 * [morphSpot].
 */
@Stable
internal class MorphSpot internal constructor(internal val key: Any, internal val transforms: ContainerTransform) {
    internal var coordinates: LayoutCoordinates? = null
    internal var look: ContainerLook? = null

    /** The spot's drawing, for a container to show it while it grows. */
    internal var layer: GraphicsLayer? = null

    /** The fade over it, if any. */
    internal var fade: EdgeFade? = null

    /** The screen or tab it's on, which may be at rest and not show. */
    internal var place: Place? = null

    /** For a picture: its key in Coil's memory cache, once shown. */
    var cacheKey: MemoryCache.Key? = null

    /** For a picture with round corners and no fade over it: how round, in pixels. */
    var corner = 0f

    internal val placed: LayoutCoordinates? get() = coordinates?.takeIf { it.isAttached }

    /** Placed, and not all of it out of sight (a list clips what's scrolled away). */
    internal val showing: LayoutCoordinates? get() = placed?.takeIf { place?.isShown != false && !it.boundsInRoot().isEmpty }

    /** Navigates with [navigate]: the screen it opens grows out of this spot. */
    fun open(navigate: () -> Unit) = transforms.openFrom(this, navigate)
}

/**
 * A spot for screens to open from, by [key], which a screen below can find again on the way
 * back. A [look] makes it a container (a button), whose drawing grows into the screen; without
 * one it's a picture, which the screen moves itself.
 */
@Composable
internal fun rememberMorphSpot(key: Any, look: ContainerLook? = null): MorphSpot {
    val transforms = LocalContainerTransform.current
    val fade = LocalEdgeFade.current
    val place = LocalPlace.current
    val spot = remember(transforms, key) { MorphSpot(key, transforms) }
    val layer = if (look != null) rememberGraphicsLayer() else null
    SideEffect {
        spot.look = look
        spot.layer = layer
        spot.fade = fade
        spot.place = place
    }
    DisposableEffect(transforms, spot) {
        transforms.add(spot)
        onDispose {
            transforms.remove(spot)
            spot.coordinates = null
        }
    }
    return spot
}

/** Where [spot] is. It's hidden while the screen that opened from it grows out of it or shrinks back. */
internal fun Modifier.morphSpot(spot: MorphSpot): Modifier = this
    .onGloballyPositioned { spot.coordinates = it }
    .drawWithContent {
        val layer = spot.layer?.takeUnless { it.isReleased }
        layer?.record { this@drawWithContent.drawContent() }
        if (spot.isHidden()) return@drawWithContent
        if (layer != null) drawLayer(layer) else drawContent()
    }

private fun MorphSpot.isHidden() = transforms.isHidden(this)

/** The app's spots and the screens opened from them. */
@Stable
internal class ContainerTransform {
    private val spots = mutableListOf<MorphSpot>()
    private var pending: Opening? = null
    private val opened = mutableStateMapOf<Any, Opening>()

    /** The screen whose transition is running as a container transform, if any. */
    private var morphing by mutableStateOf<Any?>(null)

    /** Those of the screens there are now, by screen. A spot is hidden only while one of them moves it. */
    private val morphs = mutableStateMapOf<Any, EntryMorph>()

    /**
     * The screen being dragged closed ([EntryMorph.closesByDrag]), which then moves itself all the
     * way: the transform only holds both screens for [ScreenMotion.DRAG_CLOSE_MILLIS].
     */
    internal var dragClosing: Any? = null

    internal fun add(spot: MorphSpot) {
        spots += spot
    }
    internal fun remove(spot: MorphSpot) {
        spots -= spot
    }

    internal fun openFrom(spot: MorphSpot, navigate: () -> Unit) {
        val coordinates = spot.placed
        pending = coordinates?.let {
            val size = it.size
            val aspect = if (size.height > 0) size.width.toFloat() / size.height else 1f
            Opening(spot.key, it.boundsInRoot(), spot.look, spot.cacheKey, aspect)
        }
        try {
            navigate()
        } finally {
            pending = null
        }
    }

    /**
     * Call just before [screen] goes on top of [backStack]: it opens from the spot it was opened
     * from, if any, and screens no longer in the back stack forget theirs.
     */
    fun willNavigate(screen: Any, backStack: List<Any>) {
        val kept = backStack.toSet()
        opened.keys.filter { it !in kept }.forEach { opened.remove(it) }
        pending?.let { opened[screen] = it }
        pending = null
    }

    internal fun openingOf(screen: Any?): Opening? = screen?.let { opened[it] }

    /**
     * The picture a screen shows that will shrink into the spot with [key], in Coil's memory
     * cache: for the spot to show until its own is loaded, so the picture lands on itself.
     */
    internal fun pictureFor(key: Any): MemoryCache.Key? = opened.values.lastOrNull { it.key == key }?.cacheKey

    /** [screen], still in the back stack, now goes back to the spot of [opening]. */
    internal fun reopen(screen: Any, opening: Opening) {
        if (screen in opened) opened[screen] = opening
    }

    /**
     * At the start of a transition with [entry] on top: whether its screen opens from a spot, which makes the transition a container transform
     * that this draws. Other transitions of that screen (such as being covered by another) are
     * left to [ScreenStack].
     */
    fun opens(entry: NavEntry<*>): Boolean {
        val screen = entry.metadata[SCREEN]
        val opens = openingOf(screen) != null
        morphing = if (opens) screen else null
        return opens
    }

    internal fun isMorphing(screen: Any) = morphing == screen

    /** The spot [opening] grows from or shrinks to: of those showing with its key, the nearest to where it was. */
    internal fun spotFor(opening: Opening): MorphSpot? = spots
        .filter { it.key == opening.key && it.showing != null }
        .minByOrNull { (it.placed!!.boundsInRoot().center - opening.near.center).getDistanceSquared() }

    internal fun isHidden(spot: MorphSpot): Boolean {
        val morph = morphing?.let { morphs[it] } ?: return false
        return morph.opening.key == spot.key && morph.isRunning && morph.spot() === spot
    }

    /**
     * Draws the transform for screens opened from a spot, and gives every screen's spots the
     * screen's transition. Goes inside [ScreenBack.decorator], so a back gesture shrinks what
     * this draws.
     */
    fun <T : Any> decorator(back: ScreenBack): NavEntryDecorator<T> = NavEntryDecorator { entry ->
        val transition = checkNotNull(LocalEntryTransition.current) { "Not on a screen" }
        val screen = entry.metadata[SCREEN]
        val opening = remember { openingOf(screen) }
        if (screen == null) return@NavEntryDecorator entry.Content()
        val morph = if (opening != null) rememberMorph(screen, opening, transition, back) else null
        // The content has the same place in the composition with and without a morph: what it saves is found by that place, and once
        // the phone turns, there's no morph anymore.
        Box(if (morph != null) morphing(screen, opening, morph) else Modifier, propagateMinConstraints = true) {
            CompositionLocalProvider(LocalEntryMorph provides morph) { entry.Content() }
        }
    }

    @Composable
    private fun rememberMorph(screen: Any, opening: Opening, transition: Transition<EnterExitState>, back: ScreenBack): EntryMorph {
        val open = transition.animateFloat(
            transitionSpec = {
                if (dragClosing == screen && targetState != EnterExitState.Visible) {
                    tween(ScreenMotion.DRAG_CLOSE_MILLIS, easing = LinearEasing)
                } else {
                    ScreenMotion.containerSpec(opening = targetState == EnterExitState.Visible)
                }
            },
            label = "container transform",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        val morph = remember(opening, transition) { EntryMorph(screen, opening, this, transition, open, back) }
        DisposableEffect(morph) {
            morphs[screen] = morph
            onDispose { if (morphs[screen] === morph) morphs -= screen }
        }
        return morph
    }

    @Composable
    private fun morphing(screen: Any, opening: Opening?, morph: EntryMorph): Modifier {
        val content = rememberGraphicsLayer()
        val origin = rememberGraphicsLayer()
        val container = rememberGraphicsLayer()
        return Modifier
            .onPlaced { morph.coordinates = it }
            .drawWithContent {
                val mode = morph.resolve()
                // A picture's screen moves the picture itself, reading what resolve() found, and
                // one dragged closed leaves on its own, spot or not.
                if (mode == Mode.STILL || (mode == Mode.MORPH && opening?.look == null) || dragClosing == screen) {
                    return@drawWithContent drawContent()
                }
                content.record { this@drawWithContent.drawContent() }
                if (mode == Mode.WITHOUT_SPOT) {
                    drawWithoutSpot(content, morph.raw)
                } else {
                    drawContainer(morph, opening!!.look!!, content, origin, container)
                }
            }
    }

    companion object {
        private const val SCREEN = "dev.ondt.zulix.ui.screen"

        /** The metadata of an entry for [screen] that can open from a spot. */
        fun metadata(screen: Any): Map<String, Any> = mapOf(SCREEN to screen)
    }
}

/**
 * A screen's side of the transform, for the screen to move its own picture: see
 * [LocalEntryMorph].
 */
@Stable
internal class EntryMorph internal constructor(
    private val screen: Any,
    private val first: Opening,
    private val transforms: ContainerTransform,
    private val transition: Transition<EnterExitState>,
    private val open: State<Float>,
    private val back: ScreenBack,
) {
    /** Where the screen opened from, or the picture it shows now if that changed ([shrinksInto]). */
    internal var opening by mutableStateOf(first)
        private set

    /** The screen's place, inside the back gesture's layer. */
    internal var coordinates: LayoutCoordinates? = null
    private var resolvedFor: EnterExitState? = null
    private var mode = Mode.STILL

    /** Whether the way back started with a back gesture, which veils the screen below itself. */
    internal var afterGesture = false
        private set

    /**
     * Whether the screen is on its way in or out. A back gesture let go early leaves its own
     * transition with a stale current state ([EnterExitState.PostExit] on the way back to
     * [EnterExitState.Visible]) once ScreenStack's transition has snapped back; that counts as done.
     */
    internal val isRunning: Boolean get() {
        if (transition.currentState == transition.targetState) return false
        val parent = transition.parentTransition ?: return true
        return transition.targetState != EnterExitState.Visible || parent.currentState != parent.targetState
    }
    internal val isOpening get() = transition.targetState == EnterExitState.Visible

    /** The transform's eased progress: 1 open, 0 at the spot. */
    internal val raw get() = open.value

    /** The picture the spot showed, in Coil's memory cache. */
    val cacheKey: MemoryCache.Key? get() = opening.cacheKey

    /** The spot's width over its height ([Opening.aspect]). */
    val aspect: Float get() = opening.aspect

    /**
     * How open the screen is, eased: 1 when open, 0 at the spot. 1 throughout when there's no
     * spot to go to, as the whole screen then leaves.
     *
     * Only for drawing. What reads it may be drawn before the screen around it, so this decides on the spot itself. It always
     * reads the animation as well: without a state read, a picture would never be drawn again.
     */
    val progress: Float get() {
        val value = open.value
        return if (resolve() == Mode.MORPH) value else 1f
    }

    /**
     * For a screen that shows another picture than the one it opened from: going back, it
     * shrinks into the spot with [key] instead, a picture [aspect] wide over its height, or leaves
     * without one if none is showing. A null [key] goes back to the spot it opened from.
     * [cacheKey] is the picture shown, once loaded, for the spot to show until it has its own.
     */
    fun shrinksInto(key: Any?, aspect: Float, cacheKey: MemoryCache.Key?) {
        val target = if (key == null) first else Opening(key, first.near, look = null, cacheKey = cacheKey, aspect = aspect)
        if (target.key == opening.key && target.aspect == opening.aspect && target.cacheKey == opening.cacheKey) return
        opening = target
        transforms.reopen(screen, target)
    }

    /** Where the spot is, in the space of [coordinates] (the screen's own), or null without one. */
    fun spotIn(coordinates: LayoutCoordinates): SpotPlace? {
        if (mode != Mode.MORPH || !coordinates.isAttached) return null
        val spot = transforms.spotFor(opening) ?: return null
        val placed = spot.placed ?: return null
        val whole = coordinates.localBoundingBoxOf(placed, clipBounds = false)
        val visible = coordinates.localBoundingBoxOf(placed, clipBounds = true).takeUnless { it.isEmpty } ?: whole
        val fade = spot.fade
        val faded = fade?.coordinates?.takeIf { it.isAttached }?.let {
            coordinates.localBoundingBoxOf(it, clipBounds = false) to it.size.height
        }
        if (fade == null || faded == null) return SpotPlace(whole, visible, 0f, 0f, 0f, spot.corner)
        val (box, height) = faded
        // Smaller here than there when a back gesture has shrunk the screen, or the other way round.
        val scale = if (height > 0) box.height / height else 1f
        return SpotPlace(whole, visible, box.bottom - fade.height * scale, box.bottom, fade.strength(), spot.corner)
    }

    internal fun spot() = transforms.spotFor(opening)

    /**
     * Where the spot is in the screen, or null without one to go back to. It waits until going back has started, which takes
     * a few frames where the screen below has to be brought up to date first. If the spot is only being laid out by then, it waits
     * for that too, up to [SPOT_LIMIT]: a screen that moves itself there ([closesByDrag]) can still head for it.
     */
    suspend fun awaitSpotRect(): Rect? {
        while (resolvedFor != EnterExitState.PostExit) withFrameNanos {}
        if (mode == Mode.WITHOUT_SPOT && transforms.dragClosing == screen) {
            withTimeoutOrNull(SPOT_LIMIT) {
                while (spot()?.placed == null || coordinates?.isAttached != true) withFrameNanos {}
                mode = Mode.MORPH
            }
        }
        return coordinates?.let(::spotIn)?.whole
    }

    /**
     * The screen is being dragged closed, or no longer: it then moves itself into the spot, or
     * away without one, and the transform only holds both screens meanwhile. Call before going
     * back starts.
     */
    fun closesByDrag(drag: Boolean) {
        if (drag) {
            transforms.dragClosing = screen
        } else if (transforms.dragClosing == screen) {
            transforms.dragClosing = null
        }
    }

    /**
     * Once per transition, when everything is laid out (so in drawing): whether it's a container
     * transform, and whether the spot is there. The answer stays for the whole transition, so a
     * spot that shows up halfway doesn't make it jump.
     */
    internal fun resolve(): Mode {
        if (!isRunning) {
            resolvedFor = null
            mode = Mode.STILL
        } else if (resolvedFor != transition.targetState) {
            resolvedFor = transition.targetState
            mode = when {
                !transforms.isMorphing(screen) -> Mode.STILL
                spot() == null || coordinates?.isAttached != true -> Mode.WITHOUT_SPOT
                else -> Mode.MORPH
            }
            afterGesture = back.veil > 0f
        }
        return mode
    }

    private companion object {
        val SPOT_LIMIT = 100.milliseconds
    }
}

internal enum class Mode {
    /** Drawn as it is: no transition, or one that ScreenStack draws. */
    STILL,

    /** Growing out of the spot or shrinking into it. */
    MORPH,

    /** A container transform without the spot, which falls back to the shared axis. */
    WITHOUT_SPOT,
}

/** The transition of the screen around, for its spots. */
internal val LocalEntryTransition = staticCompositionLocalOf<Transition<EnterExitState>?> { null }

/** The transform of the screen around, when it was opened from a spot. */
internal val LocalEntryMorph = staticCompositionLocalOf<EntryMorph?> { null }

/** The app's spots and screens opened from them. */
internal val LocalContainerTransform = staticCompositionLocalOf { ContainerTransform() }

/**
 * Without the spot to go to, the screen leaves (or comes) as the shared axis has it: a fifth of
 * the width to the right, fading.
 */
private fun DrawScope.drawWithoutSpot(content: GraphicsLayer, progress: Float) {
    content.alpha = progress
    translate(left = size.width * ScreenMotion.SLIDE_FRACTION * (1f - progress)) { drawLayer(content) }
}

/**
 * MaterialContainerTransform's drawing, in its fade mode "in" and fit mode "auto": the container
 * moves (its top center on a straight line) and resizes between the spot and the screen, its
 * corners and elevation change from the spot's to the screen's, and both its contents are drawn
 * scaled to its width (or height), the incoming one fading in over the other. A scrim darkens
 * the screen below as the container opens.
 */
private fun ContentDrawScope.drawContainer(
    morph: EntryMorph,
    look: ContainerLook,
    content: GraphicsLayer,
    origin: GraphicsLayer,
    container: GraphicsLayer,
) {
    val own = morph.coordinates
    val spot = morph.spot()
    val spotCoordinates = spot?.placed
    if (own == null || spotCoordinates == null || !own.isAttached) return drawWithoutSpot(content, morph.raw)
    val spotRect = own.localBoundingBoxOf(spotCoordinates, clipBounds = false)
    val screen = Rect(Offset.Zero, size)
    val entering = morph.isOpening
    val p = morph.raw
    val q = if (entering) p else 1f - p
    val frame = ContainerFrame.of(if (entering) spotRect else screen, if (entering) screen else spotRect, q, entering)
    val spotNow = if (entering) frame.from else frame.to
    val screenNow = if (entering) frame.to else frame.from
    val spotCorner = (look.shape as? CornerBasedShape)?.topStart?.toPx(spotNow.size, this) ?: 0f
    val corner = if (entering) lerp(spotCorner, 0f, frame.shape) else lerp(0f, spotCorner, frame.shape)
    val spotElevation = look.elevation.toPx()
    val elevation = if (entering) lerp(spotElevation, 0f, q) else lerp(0f, spotElevation, q)

    // The scrim follows how open the container is. After a back gesture, the gesture's own veil
    // is already over the screen below, fading as it goes.
    if (!morph.afterGesture) drawRect(Veil, alpha = p)

    fun DrawScope.drawSpot(alpha: Float) {
        drawRect(look.color, frame.mask.topLeft, frame.mask.size, alpha = alpha)
        val drawing = spot.layer?.takeUnless { it.isReleased } ?: return
        val drawn = drawing.size
        if (drawn.width <= 0 || drawn.height <= 0) return
        origin.record(drawn) { drawLayer(drawing) }
        origin.alpha = alpha
        withTransform({
            translate(spotNow.left, spotNow.top)
            scale(spotNow.width / drawn.width, spotNow.height / drawn.height, Offset.Zero)
        }) { drawLayer(origin) }
    }

    fun DrawScope.drawScreen(alpha: Float) {
        content.alpha = alpha
        withTransform({
            translate(screenNow.left, screenNow.top)
            scale(screenNow.width / size.width, screenNow.height / size.height, Offset.Zero)
        }) { drawLayer(content) }
    }

    container.record(size.toIntSize()) {
        // Fade mode "in": what the container started as stays opaque, the other fades in on top.
        if (entering) {
            drawSpot(1f)
            drawScreen(frame.incomingAlpha)
        } else {
            drawScreen(1f)
            drawSpot(frame.incomingAlpha)
        }
    }
    container.setRoundRectOutline(frame.mask.topLeft, frame.mask.size, corner)
    container.clip = true
    container.shadowElevation = elevation
    drawLayer(container)
}

/**
 * Where MaterialContainerTransform draws things at [progress] (eased) between [from] and [to], in
 * its fit mode "auto" (FitModeEvaluators): both contents are scaled to the same width, or height,
 * which goes from one's to the other's, and the container's mask goes from one's height (or
 * width) at that scale to the other's.
 */
internal class ContainerFrame(
    /** Where what the container started as is drawn. */
    val from: Rect,
    /** Where what it's becoming is drawn. */
    val to: Rect,
    /** The container's outline. */
    val mask: Rect,
    /** How much the incoming content has faded in. */
    val incomingAlpha: Float,
    /** How far the corners have gone from one shape to the other. */
    val shape: Float,
) {
    companion object {
        fun of(from: Rect, to: Rect, progress: Float, entering: Boolean): ContainerFrame {
            val thresholds = if (entering) ScreenMotion.ContainerEnter else ScreenMotion.ContainerReturn
            val q = progress
            val fitToWidth = if (entering) {
                to.height * from.width / to.width >= from.height
            } else {
                from.height * to.width / from.width >= to.height
            }
            val fromSize: Size
            val toSize: Size
            if (fitToWidth) {
                val width = lerp(from.width, to.width, q)
                fromSize = Size(width, from.height * width / from.width)
                toSize = Size(width, to.height * width / to.width)
            } else {
                val height = lerp(from.height, to.height, q)
                fromSize = Size(from.width * height / from.height, height)
                toSize = Size(to.width * height / to.height, height)
            }
            val x = lerp(from.center.x, to.center.x, q)
            val y = lerp(from.top, to.top, q)
            val fromNow = Rect(Offset(x - fromSize.width / 2f, y), fromSize)
            val toNow = Rect(Offset(x - toSize.width / 2f, y), toSize)
            val maskProgress = thresholds.mask.of(q)
            var fromMasked = fromNow
            var toMasked = toNow
            if (fitToWidth) {
                val difference = abs(toSize.height - fromSize.height)
                if (fromSize.height > toSize.height) {
                    fromMasked = fromNow.copy(bottom = fromNow.bottom - difference * maskProgress)
                } else {
                    toMasked = toNow.copy(bottom = toNow.bottom - difference * (1f - maskProgress))
                }
            } else {
                val half = abs(toSize.width - fromSize.width) / 2f
                if (fromSize.width > toSize.width) {
                    fromMasked = fromNow.copy(left = fromNow.left + half * maskProgress, right = fromNow.right - half * maskProgress)
                } else {
                    toMasked = toNow.copy(left = toNow.left + half * (1f - maskProgress), right = toNow.right - half * (1f - maskProgress))
                }
            }
            val mask = Rect(
                min(fromMasked.left, toMasked.left),
                min(fromMasked.top, toMasked.top),
                max(fromMasked.right, toMasked.right),
                max(fromMasked.bottom, toMasked.bottom),
            )
            return ContainerFrame(fromNow, toNow, mask, thresholds.fade.of(q), thresholds.shape.of(q))
        }
    }
}
