package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import dev.ondt.zulix.core.content.recenteredTop
import dev.ondt.zulix.ui.content.MessageInFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The feed's visible area, for keeping a message where the web app would as it changes size.
 * [coordinates] are the list's, [bottomInset] how much of its bottom is under the system bars, in
 * pixels.
 */
internal class FeedViewport(private val list: LazyListState, private val scope: CoroutineScope) {
    var coordinates: LayoutCoordinates? = null
    var bottomInset = 0
    private var holding: Job? = null

    /** The message whose row has [key], placed at [row]. */
    fun message(key: Any, row: () -> LayoutCoordinates?) = object : MessageInFeed {
        override fun keepTop(durationMillis: Int) = keepTop(key, durationMillis)
        override suspend fun recenter() = recenter(row)
    }

    /**
     * Keeps the top of the row with [key] where it is on the screen for [durationMillis], or
     * at least the next few frames, while it changes size: as in the web app, where what's below a
     * growing message moves down. The feed is reversed, with the newest at the bottom, so on its
     * own it would keep the bottom of the row in place and grow it upwards. Here, in each frame
     * before the list is laid out, the item above the row is put back where it was, so the row
     * grows and shrinks below it, in the same frame. The newest message then grows past the
     * bottom of the feed, and can be scrolled to; shrunk, it comes down, as nothing is below it.
     * Call it before the change, while the row still has its old size.
     */
    private fun keepTop(key: Any, durationMillis: Int) {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (row.index + 1 >= info.totalItemsCount) return
        // Offsets grow from the list's start, its bottom here, and the item above starts where the row ends.
        val above = row.index + 1
        val offset = -(row.offset + row.size)
        holding?.cancel()
        // For the next layout, should the frame come before the loop below starts.
        list.requestScrollToItem(above, offset)
        holding = scope.launch {
            var start = -1L
            var frames = 0
            while (true) {
                // In the frame's callbacks, so before that frame's layout.
                val now = withFrameNanos { time -> list.requestScrollToItem(above, offset); time }
                if (start < 0) start = now
                frames++
                if (frames >= 3 && (now - start) / 1_000_000 > durationMillis + 50) break
            }
        }
    }

    /**
     * The web app's recenter_view (message_viewport.ts), as it runs after "Show more" or "Show
     * less" (condense.ts selects the message and scrolls to it), once the row at [row] has its new
     * size: see [recenteredTop]. As there, it jumps rather than glides.
     */
    private suspend fun recenter(row: () -> LayoutCoordinates?) {
        holding?.join()
        // The frame that lays out the last of the change comes first.
        withFrameNanos {}
        withFrameNanos {}
        val feed = coordinates?.takeIf { it.isAttached } ?: return
        val placed = row()?.takeIf { it.isAttached } ?: return
        val bounds = feed.localBoundingBoxOf(placed, clipBounds = false)
        val visibleHeight = feed.size.height - bottomInset
        val target = recenteredTop(bounds.top, bounds.height, visibleHeight.toFloat()) ?: return
        val down = target - bounds.top
        // A positive scroll moves toward later items, which a reversed list has above.
        list.scrollBy(if (list.layoutInfo.reverseLayout) down else -down)
    }
}
