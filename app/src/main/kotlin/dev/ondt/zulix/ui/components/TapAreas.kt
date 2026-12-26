package dev.ondt.zulix.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/** Material's smallest touch area. */
private val TouchSize = 48.dp

/**
 * What a tap can open in one message, in all its texts and around them. Each spot has a touch area of at least 48dp.
 * A tap right on something that can be tapped is always for that. Anywhere else, also on text that does nothing itself, the nearest spot gets it, so where two
 * areas meet, the border is halfway between the spots.
 *
 * Compose compares only whole composables this way, not what's inside a text, and a text that takes taps keeps those that
 * are nearer to something else.
 */
class TapAreas {
    internal val parts = mutableListOf<TapPartNode>()

    /** What holds all the parts, or null for a text on its own. */
    internal var whole: Modifier.Node? = null

    /** The part that gets a tap at [at] in [from], and what it does. */
    internal fun winner(from: Modifier.Node, at: Offset): Pair<TapPartNode, TapTarget>? {
        val whole = (whole ?: from).requireLayoutCoordinates()
        val place = whole.localPositionOf(from.requireLayoutCoordinates(), at)
        val size = with(from.requireDensity()) { TouchSize.toPx() }
        var winner: Pair<TapPartNode, TapTarget>? = null
        var nearest = Float.POSITIVE_INFINITY
        var smallest = Float.POSITIVE_INFINITY
        for (part in parts) {
            val coordinates = part.requireLayoutCoordinates()
            if (!coordinates.isAttached) continue
            val origin = whole.localPositionOf(coordinates, Offset.Zero)
            // Without what's scrolled away, or cut off in a long message.
            val visible = whole.localBoundingBoxOf(coordinates)
            for (spot in part.spots(coordinates.size.toSize())) {
                val shown = spot.place.translate(origin).intersect(visible)
                if (shown.width <= 0f || shown.height <= 0f) continue
                val beside = maxOf(shown.left - place.x, place.x - shown.right, 0f)
                val above = maxOf(shown.top - place.y, place.y - shown.bottom, 0f)
                val distance = Offset(beside, above).getDistance()
                val isInReach =
                    beside <= maxOf(size - spot.place.width, 0f) / 2 && above <= maxOf(size - spot.place.height, 0f) / 2 &&
                        spot.within?.contains(place - origin) != false
                // Of those right under the finger, the one inside the others, such as a mention in a spoiler's header.
                val area = spot.place.width * spot.place.height
                if (isInReach && (distance < nearest || (distance == nearest && area < smallest))) {
                    val inSpot = (place - origin).let {
                        Offset(it.x.coerceIn(spot.place.left, spot.place.right), it.y.coerceIn(spot.place.top, spot.place.bottom))
                    }
                    winner = part to TapTarget({ spot.press?.show(inSpot) }, spot.onHold, spot.action)
                    nearest = distance
                    smallest = area
                }
            }
        }
        return winner
    }
}

/** Null where nothing is around to share the taps with. */
val LocalTapAreas = staticCompositionLocalOf<TapAreas?> { null }

/**
 * A place that a tap does [action] on, and [press] shows it. Its larger touch area stays [within] a place, if what's around that
 * does something else. With [onHold], what's around it doesn't get its long presses.
 */
class TapSpot(
    val place: Rect,
    val press: TapPress? = null,
    val within: Rect? = null,
    val onHold: (() -> Unit)? = null,
    val action: () -> Unit,
)

/** Goes on what holds all the parts of [areas]. It takes the taps beside them. */
fun Modifier.tapAreas(areas: TapAreas): Modifier = this then TapAreasElement(areas)

/**
 * Goes before a clickable that does [action] too: it takes the taps right on it, and [LocalTapAreas] those beside it. With the
 * clickable's [interactions], both look the same.
 */
@Composable
fun Modifier.tapArea(action: (() -> Unit)?, interactions: MutableInteractionSource? = null): Modifier {
    val areas = LocalTapAreas.current
    if (areas == null || action == null) return this
    return this then TapPartElement(areas, takesTaps = false) { size ->
        listOf(TapSpot(Rect(Offset.Zero, size), interactions?.asPress(), action = action))
    }
}

/** For a text with [spots] in it, which takes the taps that are for them. */
fun Modifier.tapSpots(areas: TapAreas, spots: () -> List<TapSpot>): Modifier = this then TapPartElement(areas, takesTaps = true) { spots() }

private data class TapAreasElement(private val areas: TapAreas) : ModifierNodeElement<TapAreasNode>() {
    override fun create() = TapAreasNode(areas)

    override fun update(node: TapAreasNode) = node.update(areas)

    override fun InspectorInfo.inspectableProperties() {
        name = "tapAreas"
    }
}

private class TapAreasNode(private var areas: TapAreas) : DelegatingNode() {
    init {
        delegate(SuspendingPointerInputModifierNode { quietTaps { areas.winner(this@TapAreasNode, it)?.second } })
    }

    override fun onAttach() {
        areas.whole = this
    }

    override fun onDetach() {
        if (areas.whole === this) areas.whole = null
    }

    fun update(new: TapAreas) {
        if (new === areas) return
        onDetach()
        areas = new
        onAttach()
    }
}

private data class TapPartElement(
    private val areas: TapAreas,
    private val takesTaps: Boolean,
    private val spots: (Size) -> List<TapSpot>,
) : ModifierNodeElement<TapPartNode>() {
    override fun create() = TapPartNode(areas, takesTaps, spots)

    override fun update(node: TapPartNode) = node.update(areas, spots)

    override fun InspectorInfo.inspectableProperties() {
        name = "tapPart"
    }
}

internal class TapPartNode(private var areas: TapAreas, takesTaps: Boolean, var spots: (Size) -> List<TapSpot>) : DelegatingNode() {
    init {
        if (takesTaps) {
            delegate(
                SuspendingPointerInputModifierNode {
                    // What's for another part is left to that or to the whole.
                    quietTaps { at -> areas.winner(this@TapPartNode, at)?.takeIf { it.first === this@TapPartNode }?.second }
                },
            )
        }
    }

    override fun onAttach() {
        areas.parts += this
    }

    override fun onDetach() {
        areas.parts -= this
    }

    fun update(newAreas: TapAreas, newSpots: (Size) -> List<TapSpot>) {
        spots = newSpots
        if (newAreas === areas) return
        areas.parts -= this
        areas = newAreas
        areas.parts += this
    }
}
