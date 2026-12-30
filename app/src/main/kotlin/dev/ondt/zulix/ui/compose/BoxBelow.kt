package dev.ondt.zulix.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.ui.components.LocalKeyboardTurn
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.withSlowAnimations
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/** How far a message box below a feed has opened. What makes room for it, or for the button that opens it, moves along. */
@Stable
class BoxOpening(isOpen: Boolean) {
    // Within the bounds, or the spring would swing past the end.
    private val opening = Animatable(if (isOpen) 1f else 0f).apply { updateBounds(0f, 1f) }

    /** From 0 without a box to 1. */
    val part: Float get() = opening.value

    /** Whether it's open or on its way there. */
    var isOpen by mutableStateOf(isOpen)
        private set

    /** Whether some of the box shows, also while it closes. */
    var isThere by mutableStateOf(isOpen)
        private set

    /** What the box covers of the bottom now, with the keyboard under it, in pixels. */
    internal var covered by mutableIntStateOf(0)

    /** The same without the keyboard. */
    internal var risen by mutableIntStateOf(0)

    /** How far the box has come above what was at the bottom before it: the navigation bar, or a keyboard that was open already. */
    private var lifted by mutableIntStateOf(0)

    /** The box's own height once it's open. */
    private var own by mutableIntStateOf(0)

    /** What was at the bottom before the box. */
    private var base = Int.MAX_VALUE

    internal fun onMeasured(covered: Int, keys: Int, below: Int, own: Int) {
        // Its own keyboard comes on top of that, and one that was there may go while the box is open.
        base = if (part == 0f) below else minOf(base, below)
        this.covered = covered
        risen = (covered - keys).coerceAtLeast(0)
        lifted = (covered - base).coerceAtLeast(0)
        this.own = own
    }

    /**
     * What a feed still needs to keep free of the [room] at its bottom, in pixels. The box takes that room first and
     * pushes the messages up after, so they never go down on the way.
     */
    fun left(room: Int) = (lerp(room.toFloat(), minOf(room, own).toFloat(), part).roundToInt() - lifted).coerceAtLeast(0)

    /** [covered] as insets, for what's already above the box. */
    val insets = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getTop(density: Density) = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getBottom(density: Density) = covered
    }

    /** To where the box [opens] or closes. The keyboard can come only once [awaitWindow] returns, and the box comes with it. */
    internal suspend fun follow(opens: Boolean, spec: AnimationSpec<Float>, awaitWindow: suspend () -> Unit, onGone: () -> Unit) {
        if (opens) {
            isThere = true
            withTimeoutOrNull(WINDOW_COMES_WITHIN.withSlowAnimations()) { awaitWindow() }
        }
        isOpen = opens
        opening.animateTo(if (opens) 1f else 0f, spec)
        if (!opens) {
            isThere = false
            onGone()
        }
    }

    private companion object {
        val WINDOW_COMES_WITHIN = 1.seconds
    }
}

/** For a box that [isOpen]. [onGone] is called once it has closed. */
@Composable
fun rememberBoxOpening(isOpen: Boolean, onGone: () -> Unit): BoxOpening {
    val opening = remember { BoxOpening(isOpen) }
    // The keyboard starts a little later. With this, the box is still on its way then, and they move as one.
    val spec = SteadyMotion.slowSpatialSpec<Float>()
    val latestOnGone by rememberUpdatedState(onGone)
    val window = LocalWindowInfo.current
    val turn = LocalKeyboardTurn.current
    LaunchedEffect(opening, isOpen) {
        // A menu or sheet has the keyboard until it closes.
        opening.follow(isOpen, spec, awaitWindow = { turn.await(window) }) { latestOnGone() }
    }
    return opening
}

/**
 * A message [box] with [content] above it. The box comes up from the bottom as it [isOpen], and goes back down,
 * together with the keyboard. While it [isExpanded] over everything, also the [BarsAround], the content keeps
 * the size it had, so that a feed is still where it was when the box is small again. Closed from there, the whole page
 * goes down. The way between the two is the [expansion], which a finger may have too.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxBelow(
    isOpen: Boolean,
    opening: BoxOpening,
    isExpanded: Boolean,
    expansion: BoxExpansion,
    box: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val spec = SteadyMotion.defaultSpatialSpec<Float>()
    // The bars around the feed, which the page goes over.
    val bars = LocalBarsAround.current
    var above by remember { mutableStateOf(WindowInsets(0)) }
    var barAbove by remember { mutableIntStateOf(0) }
    // A page that went down with the box is gone at once.
    val covers by rememberUpdatedState(isExpanded || opening.isThere)
    val part by remember(expansion) { derivedStateOf { if (covers) expansion.part else 0f } }
    LaunchedEffect(expansion, opening, isOpen, isExpanded, covers, expansion.isHeld, expansion.releases) {
        when {
            !covers -> expansion.snapTo(0f)

            // A page that closes goes down as it is, even if it was on its way.
            !expansion.isHeld && (isOpen || !expansion.hasPage) -> {
                // The layout can't change without a jump before the box is open.
                if (isOpen) snapshotFlow { opening.part }.first { it == 1f }
                expansion.settle(isExpanded && isOpen, spec)
            }
        }
    }
    val hasPage = expansion.hasPage && covers
    val isPage by remember(expansion) { derivedStateOf { part > 0f } }
    val isWhole by remember(expansion) { derivedStateOf { part == 1f && opening.part == 1f } }
    if (bars != null && isPage) {
        DisposableEffect(bars) {
            bars.isCovered = true
            onDispose { bars.isCovered = false }
        }
        DisposableEffect(bars, isWhole) {
            bars.isHidden = isWhole
            onDispose { bars.isHidden = false }
        }
    }
    val aboveBox = remember(expansion) {
        object : WindowInsets {
            override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getTop(density: Density) = 0
            override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
            override fun getBottom(density: Density) = lerp(above.getBottom(density).toFloat(), 0f, part).roundToInt()
        }
    }
    // Written while measuring, so it isn't state.
    val small = remember { SmallBox() }
    // It may be above the box on the way. A finger there has the page then, not what's behind it.
    val page = @Composable { Box(Modifier.background(MaterialTheme.colorScheme.surface).dragsBox(expansion)) }
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    // The keyboard goes with the box, not after it.
    if (!isOpen && hasFocus) LaunchedEffect(Unit) { focus.clearFocus() }
    val besideBars = @Composable {
        Box(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .onFocusChanged { hasFocus = it.hasFocus }
                .then(if (isOpen) Modifier else Modifier.closing()),
            propagateMinConstraints = true,
        ) {
            CompositionLocalProvider(LocalAboveBox provides aboveBox, box)
        }
    }
    val statusBar = WindowInsets.statusBars
    val navigationBar = WindowInsets.navigationBars
    val keyboard = rememberKeyboardInsets()
    Layout(
        listOf(content, page, besideBars),
        // Down there may be the tabs, which the box comes from behind.
        Modifier.graphicsLayer { clip = !isPage }.onPlaced { barAbove = bars?.heightAbove(it) ?: 0 }
            .onConsumedWindowInsetsChanged { above = it },
    ) { (contents, pages, boxes), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val bottom = height + above.getBottom(this) - aboveBox.getBottom(this)
        val whole = barAbove + height + above.getBottom(this)

        // From the small box up to the whole screen.
        fun risen() = lerp(small.height.toFloat(), whole.toFloat(), part).roundToInt()
        val most = if (hasPage) whole else height - statusBar.getTop(this)
        val boxNow = boxes.fastMap { it.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = most)) }
        val boxSize = boxNow.sumOf { it.height }
        var smallNow = small.height
        // Nothing of the content shows behind a whole page.
        if (!hasPage || !isOpen || part < 1f) {
            val bar = navigationBar.exclude(above).getBottom(this)
            val keys = keyboard.exclude(above).getBottom(this)
            val below = maxOf(bar, keys)
            val belowBox = maxOf(navigationBar.exclude(aboveBox).getBottom(this), keyboard.exclude(aboveBox).getBottom(this))
            // As high as it was, also without the preview it had.
            val own = when {
                hasPage -> expansion.own
                isOpen -> boxSize - belowBox
                else -> maxOf(boxSize - belowBox, expansion.own)
            }
            if (isOpen) expansion.own = own
            // The keyboard moves by itself. The box is above it all the time, and the navigation bar is part of the box.
            val hidden = (own + bar) * (1f - opening.part)
            smallNow = if (isOpen || opening.isThere) (own + below - hidden).roundToInt().coerceIn(0, height) else 0
            small.height = small.fromPage(smallNow, hasPage, expansion.part)
            opening.onMeasured(small.height, keys, below, own)
        }
        expansion.canMove = isOpen && opening.part == 1f
        expansion.rise = (whole - small.height).coerceAtLeast(0)
        expansion.travel = (expansion.rise - above.getBottom(this)).coerceAtLeast(0)
        val boxTop = if (hasPage) bottom - boxSize else height - smallNow
        val pageHeight = if (hasPage) risen() else maxOf(bottom - boxTop, risen())
        // The page goes as it is.
        val down = if (hasPage) ((1f - opening.part) * whole).roundToInt() else 0
        val pageNow = pages.fastMap { it.measure(Constraints.fixed(width, pageHeight)) }
        val contentNow = contents.fastMap { it.measure(Constraints.fixed(width, (height - small.height).coerceAtLeast(0))) }
        layout(width, height) {
            if (!isWhole) contentNow.fastForEach { it.place(0, 0) }
            pageNow.fastForEach { it.place(0, bottom - pageHeight + down) }
            boxNow.fastForEach { it.place(0, boxTop + down) }
        }
    }
}

/** What of the bottom of the screen a box is above already. The tabs aren't under one that takes the whole screen. */
internal val LocalAboveBox = staticCompositionLocalOf { WindowInsets(0) }

/** On its way out, there's nothing in it to press. */
private fun Modifier.closing() = clearAndSetSemantics {}.untouchable()

/** Takes the touches and does nothing with them. */
internal fun Modifier.untouchable() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.fastForEach { it.consume() } }
}

/** The box when it last wasn't expanded. */
private class SmallBox {
    /** What showed of it. */
    var height = 0

    /** The same while there was a page. */
    private var before: Int? = null

    /** What to take for its [height] on the way, as the text may have more or fewer lines than before the page: it gets there bit by bit. */
    fun fromPage(height: Int, hasPage: Boolean, part: Float): Int {
        if (hasPage) {
            before = height
        } else if (part == 0f) {
            before = null
        }
        val from = before ?: return height
        return if (hasPage) height else lerp(height.toFloat(), from.toFloat(), (part / BOX_UNTIL).coerceIn(0f, 1f)).roundToInt()
    }
}
