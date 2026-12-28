package dev.ondt.zulix.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import kotlinx.coroutines.flow.first

/**
 * Something that takes longer to build than a frame has: it's composed a part in each frame, then laid out, and only then
 * shows, all of it at once. Until that it takes no room. A list in it can be laid out in [Slices].
 */
@Stable
internal class BuiltInParts(isShown: Boolean = false) : BuiltAhead {
    override var isShown by mutableStateOf(isShown)
        private set

    /** Shown before, and out of sight now. */
    internal var isGone by mutableStateOf(false)
        private set

    internal val layout = SubcomposeLayoutState()
    private var composition: SubcomposeLayoutState.PausedPrecomposition? = null
    private var slot: SubcomposeLayoutState.PrecomposedSlotHandle? = null
    private var isMeasured = false

    /** Null until it has a place, and without one, such as in a list where it's out of view. */
    internal var constraints: Constraints? = null
        set(value) {
            field = value
            if (value != null) width = value.maxWidth
        }

    /** How wide its place is, in pixels. */
    internal var width by mutableIntStateOf(0)
        private set
    internal var content: @Composable () -> Unit = {}
    val hasPlace: Boolean get() = constraints != null

    /** Goes on until [end], a time of [System.nanoTime]. Applying and measuring can't be stopped, so they start only with [room] left. */
    fun build(end: Long, room: Long): Boolean {
        val constraints = constraints ?: return false
        fun hasTime() = System.nanoTime() < end - room
        val composition = composition ?: layout.createPausedPrecomposition(Unit, content).also { composition = it }
        if (slot == null) {
            if (!composition.isComplete) composition.resume { System.nanoTime() > end }
            if (!composition.isComplete || !hasTime()) return false
            slot = composition.apply()
        }
        if (!isMeasured) {
            if (!hasTime()) return false
            slot?.run { repeat(placeablesCount) { premeasure(it, constraints) } }
            isMeasured = true
        }
        return !hasSlices || isSliced
    }

    private var hasSlices = false
    private var isSliced = false

    override suspend fun untilFree() = HURRIED_NANOS

    override fun onSliced() {
        hasSlices = true
    }

    override fun onBuilt() {
        isSliced = true
    }

    fun show() {
        isShown = true
    }

    /** Takes it out of sight, but not apart yet. */
    fun hide() {
        isGone = true
    }

    /** For what someone waits for, with nothing moving meanwhile: builds it in the next frames, and shows it once that [mayShow]. */
    suspend fun buildAndShow(mayShow: () -> Boolean = { true }) {
        while (!isShown) {
            withFrameNanos {
                val end = System.nanoTime() + HURRIED_NANOS
                // Drawing it for the first time is in the same frame.
                if (build(end, HURRIED_NANOS / 2) && mayShow() && System.nanoTime() < end - HURRIED_NANOS / 2) show()
            }
        }
    }

    suspend fun awaitShown() {
        snapshotFlow { isShown }.first { it }
    }

    /** What was built is gone with its place. */
    internal fun leave() {
        composition?.cancel()
        slot?.dispose()
        composition = null
        slot = null
        isMeasured = false
        hasSlices = false
        isSliced = false
        constraints = null
    }
}

/** What this is a part of, if that's built before it shows. */
internal val LocalBuiltInParts = staticCompositionLocalOf<BuiltInParts?> { null }

/**
 * A box whose [content] goes by its width. It's for what's as wide as the [BuiltInParts] it may be in: the width is known there
 * as it's composed, while in a [BoxWithConstraints] all of the content would be composed at once, as it's measured. The
 * [margins] are how much narrower it is, both sides together.
 */
@Composable
internal fun WithWidth(modifier: Modifier, margins: Dp = 0.dp, content: @Composable BoxScope.(width: Dp) -> Unit) {
    val built = LocalBuiltInParts.current
    if (built == null) {
        BoxWithConstraints(modifier) { content(maxWidth) }
    } else {
        Box(modifier) { content(with(LocalDensity.current) { built.width.toDp() } - margins) }
    }
}

/** The place of something that's [built] before it shows. */
@Composable
internal fun BuiltInParts(built: BuiltInParts, content: @Composable () -> Unit) {
    val latest by rememberUpdatedState(content)
    val stable = remember(built) { @Composable { CompositionLocalProvider(LocalBuiltInParts provides built) { latest() } } }
    built.content = stable
    DisposableEffect(built) { onDispose { built.leave() } }
    SubcomposeLayout(state = built.layout) { constraints ->
        built.constraints = constraints
        if (!built.isShown) return@SubcomposeLayout layout(constraints.maxWidth, 0) {}
        val placeables = subcompose(Unit, stable).fastMap { it.measure(constraints) }
        if (built.isGone) return@SubcomposeLayout layout(constraints.maxWidth, 0) {}
        layout(constraints.maxWidth, placeables.maxOfOrNull { it.height } ?: 0) { placeables.fastForEach { it.place(0, 0) } }
    }
}

/**
 * What's there while [value] isn't null, if coming and going each take longer than a frame has: it's built in parts before
 * it shows, and out of sight a frame before it's taken apart.
 */
@Composable
internal fun <T : Any> InPartsWhileThere(value: T?, content: @Composable (T) -> Unit) {
    var parts by remember { mutableStateOf<BuiltInParts?>(null) }
    val last = remember { arrayOf<Any?>(null) }
    SideEffect { if (value != null) last[0] = value else parts?.hide() }
    LaunchedEffect(value != null) {
        if (value != null) {
            BuiltInParts().also { parts = it }.buildAndShow()
        } else if (parts != null) {
            withFrameNanos {}
            parts = null
        }
    }
    @Suppress("UNCHECKED_CAST")
    val shown = value ?: last[0] as T? ?: return
    parts?.let { key(it) { BuiltInParts(it) { content(shown) } } }
}

/**
 * For what's in a screen, but composed only as that is measured, as everything in a Scaffold: the screen is built once this
 * is, or this comes at once if the screen shows already.
 */
@Composable
internal fun rememberPartsOfPlace(): BuiltInParts {
    val place = LocalPlace.current
    val built = remember(place) { BuiltInParts(isShown = place?.isShown != false).also { if (!it.isShown) place?.onSliced() } }
    if (place == null) return built
    if (!built.isShown) {
        if (place.isShown) SideEffect { built.show() }
        LaunchedEffect(built) {
            while (!built.isShown) {
                val room = place.untilFree()
                withFrameNanos { if (built.build(System.nanoTime() + room, room / 2)) built.show() }
            }
        }
    } else {
        SideEffect { place.onBuilt() }
    }
    return built
}
