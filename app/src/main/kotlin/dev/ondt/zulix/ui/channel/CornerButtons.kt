package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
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
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/**
 * The floating button of one of a channel's two views. Material has it leave and come back when pages change, rather than
 * move with them or stay: while the views move, their own drawing of it is left out, and [drawButtons] draws it over both, in
 * the corner where it is once its view is open. It shrinks away there before the other one grows.
 */
@Stable
internal class CornerButton(private val switching: ViewSwitching, private val index: Int) {
    private var layer: GraphicsLayer? = null
    private var view: LayoutCoordinates? = null
    private var button: LayoutCoordinates? = null

    @Composable
    fun Remember() {
        val layer = rememberGraphicsLayer()
        SideEffect { this.layer = layer }
    }

    /** For the view as it is once open, inside of what moves it. */
    fun Modifier.view() = onPlaced { view = it }

    /** For the button. While the views move, it's out of reach of taps and TalkBack, as it isn't where it seems to be. */
    fun Modifier.button() = this
        .onPlaced { button = it }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(if (switching.isMoving) OUT_OF_REACH else 0, 0) }
        }
        .drawWithContent {
            val layer = layer
            if (!switching.isMoving || layer == null) return@drawWithContent drawContent()
            // Larger than the button, or its shadow would be cut off.
            val margin = ShadowMargin.roundToPx()
            layer.record(size = IntSize(size.width.roundToInt() + 2 * margin, size.height.roundToInt() + 2 * margin)) {
                inset(margin.toFloat()) { this@drawWithContent.drawContent() }
            }
            layer.topLeft = IntOffset(-margin, -margin)
        }

    fun DrawScope.draw() {
        val shown = switching.shownOf(index)
        val layer = layer?.takeUnless { it.isReleased } ?: return
        val view = view?.takeIf { it.isAttached } ?: return
        val button = button?.takeIf { it.isAttached && it.size != IntSize.Zero } ?: return
        val at = view.localPositionOf(button, Offset.Zero)
        // One that isn't there yet is drawn too, but transparent: Android throws away what's in a layer that nothing draws.
        layer.alpha = shown
        translate(at.x, at.y) {
            scale(lerp(LEAST_SCALE, 1f, shown), Offset(button.size.width / 2f, button.size.height / 2f)) { drawLayer(layer) }
        }
    }

    private companion object {
        /** What Modifier.animateFloatingActionButton shrinks to. It only knows shown or not, and can't follow a finger. */
        const val LEAST_SCALE = 0.2f
        const val OUT_OF_REACH = 100_000
        val ShadowMargin = 16.dp
    }
}

/** For what holds the views: draws the [buttons] over them while they move. */
internal fun Modifier.drawButtons(switching: ViewSwitching, buttons: List<CornerButton>) = drawWithContent {
    drawContent()
    if (switching.isMoving) buttons.forEach { with(it) { draw() } }
}
