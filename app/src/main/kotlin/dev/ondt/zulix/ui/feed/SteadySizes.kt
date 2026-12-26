package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier

/**
 * Keeps what you're reading in place as messages in view change their height, such as with a reaction, an edit, or a
 * picture that has loaded, and as they're deleted.
 *
 * The feed is laid out from the bottom up, so by itself a taller message moves everything above it up. As in the web
 * app, it pushes down what's below it instead. Only where a message's own top is out of view does its bottom stay. At
 * the newest message the feed stays at its end, whatever grows. The same goes for the line above the text box that says where the
 * text goes, which covers more or less of the feed's bottom with another name.
 *
 * It's a modifier of the list itself.
 */
internal class SteadySizes(
    private val list: LazyListState,
    private val viewport: FeedViewport,
    /** How much of the feed's top is covered, in pixels. */
    private val covered: () -> Int,
    /** Whether the feed still has the row with a key. */
    private val has: (key: Any) -> Boolean,
    /** How high the line above the text box is, in pixels, or 0 without one. */
    private val recipientHeight: () -> Int,
) : RemeasurementModifier {
    private var remeasurement: Remeasurement? = null

    /** The rows of the last layout, from the bottom up. */
    private var rows = emptyList<Row>()
    private var wasAtEnd = true
    private var lastRecipientHeight = 0

    private class Row(val key: Any, val top: Int, val height: Int)

    override fun onRemeasurementAvailable(remeasurement: Remeasurement) {
        this.remeasurement = remeasurement
    }

    /** After a layout and before it's drawn. */
    fun onLaidOut() {
        val info = list.layoutInfo
        val old = rows
        val staysAtEnd = wasAtEnd
        val recipient = recipientHeight()
        // It comes and goes with the box, which moves the feed as it should.
        val recipientGrowth = if (recipient == 0 || lastRecipientHeight == 0) 0 else recipient - lastRecipientHeight
        lastRecipientHeight = recipient
        remember()
        // A message that's opening or closing has its own place.
        if (staysAtEnd || viewport.isHolding) return
        val top = info.viewportEndOffset - covered()
        val heights = rows.associate { it.key to it.height }
        // How far everything above went up for them, which it comes back down.
        var up = recipientGrowth
        for (row in old) {
            if (row.top > top) break
            // Only messages. The line for older ones, above the oldest, grows up.
            if (row.key !is Long) continue
            val height = heights[row.key]
            if (height != null) {
                up += height - row.height
            } else if (!has(row.key)) {
                up -= row.height
            }
        }
        // This doesn't stop a finger or a fling.
        if (up != 0) {
            list.dispatchRawDelta(up.toFloat())
            // Without this, the list may take its new place only a frame later, if no other rows come into view.
            remeasurement?.forceRemeasure()
            // This isn't called again for that layout.
            remember()
        }
    }

    private fun remember() {
        // The ones in the room below the list's end grow down by themselves.
        rows = list.layoutInfo.visibleItemsInfo.filter { it.offset + it.size > 0 }.map { Row(it.key, it.offset + it.size, it.size) }
        wasAtEnd = !list.canScrollBackward
    }
}
