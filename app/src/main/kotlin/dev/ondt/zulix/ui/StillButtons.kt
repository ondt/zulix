package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating buttons that two screens have at the same place, while the button that goes on to the next unread conversation
 * changes one for the other. Moving with the screens, it would leave to one side and come in from the other with each tap. So
 * the screens' own drawing of them is left out meanwhile, and [draw] draws them over both.
 */
@Stable
internal class StillButtons {
    /** Which of the floating buttons. */
    enum class Kind { GO_ON, WRITE }

    private class Change(val from: Screen.Feed, val to: Screen.Feed)
    private var change by mutableStateOf<Change?>(null)
    private val buttons = mutableStateMapOf<Pair<Screen.Feed, Kind>, StillButton>()
    private var screens: LayoutCoordinates? = null

    /** The one screen is about to change for the other. */
    fun start(from: Screen.Feed, to: Screen.Feed) {
        change = Change(from, to)
    }

    fun end(to: Screen.Feed) {
        if (change?.to == to) change = null
    }

    fun put(screen: Screen.Feed, kind: Kind, button: StillButton) {
        buttons[screen to kind] = button
    }

    fun remove(screen: Screen.Feed, kind: Kind, button: StillButton) {
        buttons.remove(screen to kind, button)
    }

    /** The two of a [kind] that are drawn as one now, or null. */
    private fun pair(kind: Kind): Pair<StillButton, StillButton>? {
        val change = change ?: return null
        val to = buttons[change.to to kind]?.takeIf { it.isComing && it.look != null } ?: return null
        val from = buttons[change.from to kind]?.takeIf { it.look != null } ?: return null
        return from to to
    }

    fun holds(kind: Kind, button: StillButton) = pair(kind)?.let { button === it.first || button === it.second } == true

    /** For what holds the screens. */
    fun Modifier.drawStillButtons() = onPlaced { screens = it }.drawWithContent {
        drawContent()
        for (kind in Kind.entries) pair(kind)?.let { (from, to) -> draw(from, to) }
    }

    private fun DrawScope.draw(from: StillButton, to: StillButton) {
        val screens = screens?.takeIf { it.isAttached } ?: return
        // How far the change has got. What looks the same is simply there, and anything else changes at the start of it.
        val moved = 1f - (abs(to.slide.value.x) / (ScreenMotion.SLIDE_FRACTION * size.width)).coerceIn(0f, 1f)
        val faded = if (from.look == to.look) 1f else (moved / FADES_WITHIN).coerceAtMost(1f)
        val end = to.endIn(screens)
        val start = from.endIn(screens) ?: end ?: return
        if (faded < 1f) with(from) { draw(start + ((end ?: start) - start) * moved, 1f - faded) }
        if (end != null) with(to) { draw(start + (end - start) * moved, faded) }
    }

    private companion object {
        /** Of the way the screens go. */
        const val FADES_WITHIN = 0.5f
    }
}

/** One screen's button among [StillButtons]. */
@Stable
internal class StillButton(private val layer: GraphicsLayer, val slide: State<IntOffset>, private val place: Place?) {
    /** What it looks like, for comparing, or null while there's none. */
    var look by mutableStateOf<Any?>(null)
    private var coordinates: LayoutCoordinates? = null

    /** While its screen comes in. */
    val isComing get() = place != null && place.isShown && place.limit == Lifecycle.State.STARTED

    /** Its top right corner. */
    fun endIn(screens: LayoutCoordinates): Offset? {
        val button = coordinates?.takeIf { it.isAttached && it.size != IntSize.Zero } ?: return null
        return screens.localPositionOf(button, Offset(button.size.width.toFloat(), 0f))
    }

    fun DrawScope.draw(end: Offset, alpha: Float) {
        val button = coordinates ?: return
        if (layer.isReleased) return
        layer.alpha = alpha
        translate(end.x - button.size.width, end.y) { drawLayer(layer) }
    }

    /** While [isHeld], it's where it will be once its screen is in place, also for taps, and draws only into its layer. */
    fun Modifier.button(isHeld: () -> Boolean) = this
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(if (isHeld()) -slide.value.x else 0, 0) }
        }
        .onPlaced { coordinates = it }
        .drawWithContent { if (isHeld()) record() else drawContent() }

    private fun ContentDrawScope.record() {
        // Larger than the button, or its shadow would be cut off.
        val margin = ShadowMargin.roundToPx()
        val content = this
        layer.record(size = IntSize(size.width.roundToInt() + 2 * margin, size.height.roundToInt() + 2 * margin)) {
            inset(margin.toFloat()) { content.drawContent() }
        }
        layer.topLeft = IntOffset(-margin, -margin)
    }

    private companion object {
        val ShadowMargin = 16.dp
    }
}

/** For the [kind] of floating button on [screen], which has this [look] now, or null while it has none. */
@Composable
internal fun Modifier.stillButton(screen: Screen.Feed?, kind: StillButtons.Kind, look: Any?): Modifier {
    val still = LocalConversationTrail.current?.still
    val slide = LocalScreenSlide.current
    if (still == null || slide == null || screen == null) return this
    val place = LocalPlace.current
    val layer = rememberGraphicsLayer()
    val button = remember(layer, slide, place) { StillButton(layer, slide, place) }
    SideEffect { button.look = look }
    DisposableEffect(still, screen, kind, button) {
        still.put(screen, kind, button)
        onDispose { still.remove(screen, kind, button) }
    }
    LaunchedEffect(still, screen, place) {
        place?.untilOpen()
        still.end(screen)
    }
    return with(button) { button { still.holds(kind, button) } }
}

/** How far to the side the screen this is on is, as it comes in or leaves. */
internal val LocalScreenSlide = staticCompositionLocalOf<State<IntOffset>?> { null }
