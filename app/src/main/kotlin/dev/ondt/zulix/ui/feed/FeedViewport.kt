package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import dev.ondt.zulix.core.content.topAfterCondensing
import dev.ondt.zulix.ui.content.MessageInFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The feed's visible area, for keeping a message's top in place while it grows or shrinks, as in
 * the web app. [coordinates] are the list's, [bottomInset] how much of its bottom is under the
 * system bars, in pixels.
 */
internal class FeedViewport(private val list: LazyListState, private val scope: CoroutineScope) {
    var coordinates: LayoutCoordinates? = null
    var bottomInset = 0
    private var holding: Job? = null
    /** Whether the last hold ended because you scrolled. */
    private var wasInterrupted = false

    /** The message whose row has [key], placed at [row]. */
    fun message(key: Any, row: () -> LayoutCoordinates?) = object : MessageInFeed {
        override fun keepTop(isChanging: () -> Boolean, onScrolled: () -> Unit) = keepTop(key, isChanging, onScrolled)
        override suspend fun scrollBackAfterCondensing() = scrollBack(row)
    }

    /**
     * Keeps the top of the row with [key] at the same place on the screen while it changes size,
     * so it grows and shrinks downwards, pushing what's below, as in the web app. The feed is
     * reversed, with the newest at the bottom, so on its own it would keep the bottom of the row
     * in place and grow it upwards. Here, in every frame before the list is laid out, the item
     * above the row is put back where it was, so the row grows and shrinks below it in that same
     * frame, without a frame's lag. The newest message then grows past the bottom of the feed and
     * can be scrolled to; shrunk, it comes down, as nothing is below it.
     *
     * Call it right before the change, while the row still has its old size. It holds while
     * [isChanging] and then until the row's height has stayed the same for two frames. Your own
     * scroll or fling wins: it stops holding at once, and calls [onScrolled].
     */
    private fun keepTop(key: Any, isChanging: () -> Boolean, onScrolled: () -> Unit) {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (row.index + 1 >= info.totalItemsCount) return
        // Offsets grow from the list's content start, its bottom here (LazyListItemInfo.offset, as
        // the scroll offset counts it), and the item above starts where the row ends.
        val above = row.index + 1
        val offset = -(row.offset + row.size)
        holding?.cancel()
        wasInterrupted = false
        // For the next layout, should the frame come before the loop below starts.
        list.requestScrollToItem(above, offset)
        holding = scope.launch {
            var size = row.size
            var unchangedFrames = 0
            while (true) {
                // In the frame's callbacks, so before that frame's layout.
                val scrolled = withFrameNanos {
                    list.isScrollInProgress.also { if (!it) list.requestScrollToItem(above, offset) }
                }
                if (scrolled) {
                    wasInterrupted = true
                    onScrolled()
                    break
                }
                val now = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.size ?: break
                if (now != size) { size = now; unchangedFrames = 0 } else unchangedFrames++
                if (!isChanging() && unchangedFrames >= 2) break
            }
        }
    }

    /**
     * After a long message is condensed, with its top kept in place: where its top is now above
     * the visible area, it glides down to half way, as the web app's recenter_view puts it (see
     * [topAfterCondensing]), so you aren't left in the middle of the next message. Not after you
     * scrolled during it, and your own scroll stops it.
     */
    private suspend fun scrollBack(row: () -> LayoutCoordinates?) {
        holding?.join()
        if (wasInterrupted) return
        val feed = coordinates?.takeIf { it.isAttached } ?: return
        val placed = row()?.takeIf { it.isAttached } ?: return
        val bounds = feed.localBoundingBoxOf(placed, clipBounds = false)
        val visibleHeight = feed.size.height - bottomInset
        val target = topAfterCondensing(bounds.top, bounds.height, visibleHeight.toFloat()) ?: return
        val down = target - bounds.top
        // A positive scroll moves toward later items, which a reversed list has above.
        list.animateScrollBy(if (list.layoutInfo.reverseLayout) down else -down)
    }
}
