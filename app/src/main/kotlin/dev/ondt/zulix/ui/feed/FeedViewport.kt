package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import dev.ondt.zulix.core.content.PinnedEdge
import dev.ondt.zulix.core.content.pinnedPosition
import dev.ondt.zulix.core.content.visibleEdge
import dev.ondt.zulix.ui.content.MessageInFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The feed, for keeping an edge of a message in place on the screen while it grows or shrinks, and
 * for scrolling to a picture in one.
 */
internal class FeedViewport(private val list: LazyListState, private val scope: CoroutineScope) {
    private var holding: Job? = null

    /** The list itself, for places in it. */
    var coordinates: LayoutCoordinates? = null

    /**
     * Scrolls the [picture] in the row with [key] to the middle of the feed, unless all of it is
     * in view; one taller than the feed shows from its top. It's laid out there when this returns,
     * so called while the feed is laid out for the first time, nothing shows anywhere else first.
     */
    fun bringIntoView(key: Any, picture: LayoutCoordinates) {
        val feed = coordinates?.takeIf { it.isAttached && picture.isAttached } ?: return
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val place = feed.localBoundingBoxOf(picture, clipBounds = false)
        val height = feed.size.height
        if (place.top >= 0f && place.bottom <= height) return
        val down = ((height - place.height) / 2).coerceAtLeast(0f) - place.top
        // scrollToItem lays the list out before it returns, unlike requestScrollToItem. The feed is
        // reversed, so a larger offset moves the row down.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { list.scrollToItem(row.index, down.roundToInt() - row.offset) }
    }

    /** The message whose row has [key]. */
    fun message(key: Any) = object : MessageInFeed {
        override fun keepTop(isChanging: () -> Boolean, onScrolled: () -> Unit) = hold(key, PinnedEdge.TOP, isChanging, onScrolled)
        override fun keepBottom(isChanging: () -> Boolean, onScrolled: () -> Unit) = hold(key, PinnedEdge.BOTTOM, isChanging, onScrolled)
        override fun shrinkInView(isChanging: () -> Boolean, onScrolled: () -> Unit) {
            val edge = visibleEdge(key, PinnedEdge.BOTTOM) ?: return
            hold(key, edge, isChanging, onScrolled, bringsBottomUp = edge == PinnedEdge.BOTTOM)
        }
        override fun keepInView() {
            hold(key, visibleEdge(key, PinnedEdge.TOP) ?: return, isChanging = { false }, onScrolled = {})
        }
    }

    private fun visibleEdge(key: Any, preferred: PinnedEdge): PinnedEdge? {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return null
        return visibleEdge(preferred, row.offset, row.size, info.viewportEndOffset)
    }

    /**
     * Keeps the [edge] of the row with [key] at the same place on the screen while the row changes
     * size. The feed is reversed, with the newest at the bottom; on its own it keeps the bottom of
     * the lowest item on screen in place. Here, in every frame before the list is laid out, its
     * scroll position is set so the row's bottom (the row itself) or its top (the item above it)
     * is back where it was: see [pinnedPosition]. So the row grows and shrinks from that edge in
     * that same frame, without a frame's lag. Held at the top, the newest message grows past the
     * bottom of the feed and can be scrolled to.
     *
     * Call it right before the change, while the row still has its old size. It holds while
     * [isChanging] and then until the row's height has stayed the same for two frames. A drag of
     * yours on the feed that starts meanwhile, and the fling after it, wins: it lets go at once.
     * In the frame it lets go, it calls [onScrolled] and holds the edge one last time where your
     * drag has already put it (a drag scrolls as its touches come in, before the frame's
     * callbacks), so what [onScrolled] changes at once grows or shrinks from that edge too and
     * nothing on the screen jumps. That last request doesn't stop the drag: it holds a higher
     * priority than the stop request makes. With [bringsBottomUp], a row whose bottom is below the
     * feed's is held with its bottom at the feed's instead. A scroll that was still settling when you tapped, such
     * as the end of a fling, is stopped instead; taking it for yours would end the change at once.
     */
    private fun hold(key: Any, edge: PinnedEdge, isChanging: () -> Boolean, onScrolled: () -> Unit, bringsBottomUp: Boolean = false) {
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val offset = if (bringsBottomUp) row.offset.coerceAtLeast(0) else row.offset
        val position = pinnedPosition(edge, row.index, offset, row.size, info.totalItemsCount) ?: return
        holding?.cancel()
        // For the next layout, should the frame come before the loop below starts. This also
        // stops a fling that's still settling.
        list.requestScrollToItem(position.index, position.scrollOffset)
        holding = scope.launch {
            var dragged = false
            val watch = launch {
                list.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged = true }
            }
            var size = row.size
            var unchangedFrames = 0
            try {
                while (true) {
                    // In the frame's callbacks, so before that frame's layout.
                    val letGo = withFrameNanos {
                        if (dragged) {
                            val now = list.layoutInfo
                            now.visibleItemsInfo.firstOrNull { it.key == key }
                                ?.let { pinnedPosition(edge, it.index, it.offset, it.size, now.totalItemsCount) }
                                ?.let { list.requestScrollToItem(it.index, it.scrollOffset) }
                            onScrolled()
                        } else {
                            list.requestScrollToItem(position.index, position.scrollOffset)
                        }
                        dragged
                    }
                    if (letGo) break
                    val now = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.size ?: break
                    if (now != size) {
                        size = now
                        unchangedFrames = 0
                    } else {
                        unchangedFrames++
                    }
                    if (!isChanging() && unchangedFrames >= 2) break
                }
            } finally {
                watch.cancel()
            }
        }
    }
}
