package dev.ondt.zulix.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize

/**
 * What in one message does something of its own when it's held. Unlike for taps ([TapAreas]), only what's right under the finger
 * counts, so there's always room around it to hold the message itself.
 *
 * What notices a long press, the message or something in it that takes the press, asks [atPress] first. So there's never
 * more than one that answers it.
 */
class HoldAreas {
    internal val parts = mutableListOf<HoldAreaNode>()
    internal var whole: HoldAreasNode? = null

    /** What the finger that's down now holds, or null if that's only the message. Also null for a long press without a finger, such as TalkBack's. */
    fun atPress(): (() -> Unit)? {
        val holder = whole ?: return null
        val at = holder.pressed ?: return null
        val coordinates = holder.requireLayoutCoordinates()
        // The smallest is inside the others.
        return parts.mapNotNull { part ->
            val place = part.requireLayoutCoordinates()
            // Without what's scrolled away, or cut off in a long message.
            if (!place.isAttached || at !in coordinates.localBoundingBoxOf(place)) return@mapNotNull null
            part.action(place.localPositionOf(coordinates, at))?.let { place.size.width.toLong() * place.size.height to it }
        }.minByOrNull { it.first }?.second
    }
}

/** Null where holding only part of something does nothing. */
val LocalHoldAreas = staticCompositionLocalOf<HoldAreas?> { null }

/** Goes on what holds all the parts of [areas]. */
fun Modifier.holdAreas(areas: HoldAreas): Modifier = this then HoldAreasElement(areas)

/** Holding this at a place does the [action] for it, if there's one. */
@Composable
fun Modifier.holdArea(action: (Offset) -> (() -> Unit)?): Modifier {
    val areas = LocalHoldAreas.current ?: return this
    return this then HoldAreaElement(areas, action)
}

private data class HoldAreasElement(private val areas: HoldAreas) : ModifierNodeElement<HoldAreasNode>() {
    override fun create() = HoldAreasNode(areas)

    override fun update(node: HoldAreasNode) = node.update(areas)

    override fun InspectorInfo.inspectableProperties() {
        name = "holdAreas"
    }
}

/** Only watches where the finger is, and leaves the touch to everything else. */
internal class HoldAreasNode(private var areas: HoldAreas) :
    Modifier.Node(),
    PointerInputModifierNode {
    var pressed: Offset? = null
        private set

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial) pressed = pointerEvent.changes.firstOrNull { it.pressed }?.position
    }

    override fun onCancelPointerInput() {
        pressed = null
    }

    override fun onAttach() {
        areas.whole = this
    }

    override fun onDetach() {
        pressed = null
        if (areas.whole === this) areas.whole = null
    }

    fun update(new: HoldAreas) {
        if (new === areas) return
        onDetach()
        areas = new
        onAttach()
    }
}

private data class HoldAreaElement(private val areas: HoldAreas, private val action: (Offset) -> (() -> Unit)?) :
    ModifierNodeElement<HoldAreaNode>() {
    override fun create() = HoldAreaNode(areas, action)

    override fun update(node: HoldAreaNode) = node.update(areas, action)

    override fun InspectorInfo.inspectableProperties() {
        name = "holdArea"
    }
}

internal class HoldAreaNode(private var areas: HoldAreas, var action: (Offset) -> (() -> Unit)?) : Modifier.Node() {
    override fun onAttach() {
        areas.parts += this
    }

    override fun onDetach() {
        areas.parts -= this
    }

    fun update(newAreas: HoldAreas, newAction: (Offset) -> (() -> Unit)?) {
        action = newAction
        if (newAreas === areas) return
        areas.parts -= this
        areas = newAreas
        areas.parts += this
    }
}
