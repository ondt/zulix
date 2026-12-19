package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import dev.ondt.zulix.core.content.recenteredTop
import dev.ondt.zulix.ui.content.MessageInFeed

/**
 * The feed's visible area, for bringing a message into view as the web app does.
 * [coordinates] are the list's, [bottomInset] how much of its bottom is under the system bars, in
 * pixels.
 */
internal class FeedViewport(private val list: LazyListState) {
    var coordinates: LayoutCoordinates? = null
    var bottomInset = 0

    /** The message whose row has [key], placed at [row]. */
    fun message(key: Any, row: () -> LayoutCoordinates?) = object : MessageInFeed {
        override suspend fun recenter() = recenter(row)
    }

    /**
     * The web app's recenter_view (message_viewport.ts), as it runs after "Show more" or "Show
     * less" (condense.ts selects the message and scrolls to it), once the row at [row] has its new
     * size: see [recenteredTop]. As there, it jumps rather than glides.
     */
    private suspend fun recenter(row: () -> LayoutCoordinates?) {
        // The frame that lays out the change comes first.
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
