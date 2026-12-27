package dev.ondt.zulix.ui.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.min
import kotlin.math.roundToInt

/** What the edge of the screen shouldn't cut in one message: its lines of text, pictures and formulas. */
class WholeParts {
    internal val parts = mutableListOf<WholePartNode>()
    internal var whole: Modifier.Node? = null

    /** Where they are in pixels below the message's top, from the top down. Those beside each other are one. */
    fun places(): List<IntRange> {
        val message = whole?.requireLayoutCoordinates()?.takeIf { it.isAttached } ?: return emptyList()
        val places = ArrayList<IntRange>()
        for (part in parts) {
            val coordinates = part.requireLayoutCoordinates()
            if (!coordinates.isAttached) continue
            // Without what's cut off or folded away.
            val visible = message.localBoundingBoxOf(coordinates)
            fun add(top: Float, bottom: Float) {
                val from = maxOf(top, visible.top).roundToInt()
                val to = minOf(bottom, visible.bottom).roundToInt()
                if (to > from) places += from..to
            }
            val text = part.text
            if (text == null) {
                add(visible.top, visible.bottom)
            } else {
                val layout = text() ?: continue
                val start = message.localPositionOf(coordinates, Offset.Zero).y
                for (line in 0 until layout.lineCount) add(start + layout.getLineTop(line), start + layout.getLineBottom(line))
            }
        }
        places.sortBy { it.first }
        val joined = ArrayList<IntRange>(places.size)
        for (place in places) {
            val last = joined.lastOrNull()
            // Lines below each other may overlap a little.
            if (last != null && last.last - place.first > min(last.last - last.first, place.last - place.first) / 3) {
                joined[joined.lastIndex] = last.first..maxOf(last.last, place.last)
            } else {
                joined += place
            }
        }
        return joined
    }
}

/** Those of the message being drawn, in a feed, or null. */
val LocalWholeParts = staticCompositionLocalOf<WholeParts?> { null }

/** Goes on the message that has the [parts]. */
fun Modifier.wholeParts(parts: WholeParts?): Modifier = if (parts == null) this else this then WholePartsElement(parts)

/** Goes on a part of a message, or on a [text], where each line is a part. */
@Composable
internal fun Modifier.wholePart(text: (() -> TextLayoutResult?)? = null): Modifier {
    val parts = LocalWholeParts.current ?: return this
    return this then WholePartElement(parts, text)
}

private data class WholePartsElement(private val parts: WholeParts) : ModifierNodeElement<WholePartsNode>() {
    override fun create() = WholePartsNode(parts)

    override fun update(node: WholePartsNode) = node.update(parts)

    override fun InspectorInfo.inspectableProperties() {
        name = "wholeParts"
    }
}

private class WholePartsNode(private var parts: WholeParts) : Modifier.Node() {
    override fun onAttach() {
        parts.whole = this
    }

    override fun onDetach() {
        if (parts.whole === this) parts.whole = null
    }

    fun update(new: WholeParts) {
        if (new === parts) return
        onDetach()
        parts = new
        onAttach()
    }
}

private data class WholePartElement(private val parts: WholeParts, private val text: (() -> TextLayoutResult?)?) :
    ModifierNodeElement<WholePartNode>() {
    override fun create() = WholePartNode(parts, text)

    override fun update(node: WholePartNode) = node.update(parts, text)

    override fun InspectorInfo.inspectableProperties() {
        name = "wholePart"
    }
}

internal class WholePartNode(private var parts: WholeParts, var text: (() -> TextLayoutResult?)?) : Modifier.Node() {
    override fun onAttach() {
        parts.parts += this
    }

    override fun onDetach() {
        parts.parts -= this
    }

    fun update(newParts: WholeParts, newText: (() -> TextLayoutResult?)?) {
        text = newText
        if (newParts === parts) return
        parts.parts -= this
        parts = newParts
        parts.parts += this
    }
}
