package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.util.lerp
import dev.ondt.zulix.core.content.PinnedEdge
import dev.ondt.zulix.core.content.pinnedPosition
import dev.ondt.zulix.core.content.visibleEdge
import dev.ondt.zulix.ui.content.BroughtUp
import dev.ondt.zulix.ui.content.FeedChanges
import dev.ondt.zulix.ui.content.MessageInFeed
import dev.ondt.zulix.ui.content.RowFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The feed, for keeping an edge of a message in place on the screen while it grows or shrinks, for
 * bringing the start of one you open to the top, and for scrolling to a picture in one.
 */
internal class FeedViewport(
    private val list: LazyListState,
    private val scope: CoroutineScope,
    private val changes: FeedChanges,
    /** The size of the feed and of its text. */
    private val shape: Any,
    /** The height of the bar stuck to the feed's top, 0 if the feed has none, in pixels. */
    private val barHeight: Int,
    /** How much of the feed's top is covered, by that bar and the notice, in pixels. */
    private val covered: () -> Int,
    /** Drags of the list that start on the bar. */
    private val barInteractions: InteractionSource?,
) {
    private var holding: Job? = null
    private var held: Held? = null
        set(value) {
            field = value
            isHolding = value != null
        }

    /** An [edge] of the row with [key], [index]th in the list, and where it goes, as an offset in the list. */
    private class Held(val key: Any, val edge: PinnedEdge, var index: Int, val isBroughtUp: Boolean, val place: () -> Int)

    /** Whether a message that changes its size is kept in its place right now. */
    var isHolding by mutableStateOf(false)
        private set

    /** Whether the feed is about to scroll to a picture ([bringIntoView]). Until then it's at the wrong place, and isn't drawn. */
    var isOnItsWay by mutableStateOf(false)
        private set

    /** The list itself, for places in it. */
    var coordinates: LayoutCoordinates? = null

    /** Where the list starts in the window. */
    val top: Float get() = coordinates?.takeIf { it.isAttached }?.positionInWindow()?.y ?: 0f

    /**
     * Scrolls the [picture] in the row with [key] to the middle of the feed; one taller than the feed shows from its top.
     *
     * It's called while Compose tells all nodes where they were placed. Laying the list out again right then would take away nodes
     * that this still goes through, and crash. So it scrolls once that's done, before the next frame, and isn't drawn until then
     * ([isOnItsWay]).
     */
    fun bringIntoView(key: Any, picture: LayoutCoordinates) {
        val feed = coordinates?.takeIf { it.isAttached && picture.isAttached } ?: return
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val place = feed.localBoundingBoxOf(picture, clipBounds = false)
        val height = feed.size.height
        val down = barHeight + ((height - barHeight - place.height) / 2).coerceAtLeast(0f) - place.top
        // The feed is reversed, so a larger offset moves the row down.
        isOnItsWay = true
        scope.launch { list.scrollToItem(row.index, down.roundToInt() - row.offset) }.invokeOnCompletion { isOnItsWay = false }
    }

    /** The message whose row has [key]. */
    fun message(key: Any) = object : MessageInFeed {
        override val rowFocus = RowFocus()

        override fun keepTop(isChanging: () -> Boolean, onScrolled: () -> Unit) = hold(key, PinnedEdge.TOP, isChanging, onScrolled)
        override fun keepBottom(isChanging: () -> Boolean, onScrolled: () -> Unit) = hold(key, PinnedEdge.BOTTOM, isChanging, onScrolled)
        override fun shrinkInView(isChanging: () -> Boolean, onScrolled: () -> Unit) {
            val edge = visibleEdge(key, PinnedEdge.BOTTOM) ?: return
            hold(key, edge, isChanging, onScrolled, bringsBottomUp = edge == PinnedEdge.BOTTOM)
        }
        override fun keepInView() {
            hold(key, visibleEdge(key, PinnedEdge.TOP) ?: return, isChanging = { false }, onScrolled = {})
        }
        override fun bringTopUp(
            growth: Int,
            progress: () -> Float,
            isChanging: () -> Boolean,
            onScrolled: () -> Unit,
            onArrived: () -> Unit,
        ) {
            val row = row(key) ?: return
            val top = row.offset + row.size
            val end = goal(row, growth)
            val start = progress()
            val glide = {
                val moved = if (start < 1f) ((progress() - start) / (1f - start)).coerceIn(0f, 1f) else 1f
                lerp(top, end, moved)
            }
            hold(key, PinnedEdge.TOP, isChanging, onScrolled, glide = glide, onArrived = onArrived)
        }
    }

    private fun row(key: Any) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /**
     * Where the top of [row] goes once it's [growth] pixels taller: right below what covers the
     * feed's top, or lower if the feed ends before that. Known from the start, it's one steady
     * movement also then, and not one the end of the feed cuts short. With [hidden], that much of
     * its start goes above that.
     */
    fun goal(row: LazyListItemInfo, growth: Int = 0, hidden: Int = 0): Int {
        val info = list.layoutInfo
        val top = info.viewportEndOffset - covered() + hidden
        val newest = info.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return top
        return min(top, row.offset - newest.offset + row.size + growth)
    }

    private fun visibleEdge(key: Any, preferred: PinnedEdge): PinnedEdge? {
        val row = row(key) ?: return null
        return visibleEdge(preferred, row.offset, row.size, list.layoutInfo.viewportEndOffset - barHeight)
    }

    /**
     * Whether the message "Show more" opened is on its way to the top of the feed, or there and you
     * haven't scrolled since.
     */
    val isAtBroughtUp: Boolean
        get() {
            if (held?.isBroughtUp == true) return true
            val row = changes.broughtUp?.let { row(it.id) } ?: return false
            val info = list.layoutInfo
            return row.offset + row.size >= info.viewportEndOffset - max(covered(), info.afterContentPadding)
        }

    /**
     * Puts the message "Show more" opened at the top again if the feed has another shape since, as
     * after the screen turned. [items] come after [before] other rows, and [end] is the feed's top as an
     * offset in the list. Call it before the first layout. False if there's nothing to put there.
     */
    fun bringBack(items: List<FeedItem>, before: Int, end: Int): Boolean {
        val message = changes.broughtUp?.takeIf { it.shape != shape } ?: return false
        val index = items.indexOfFirst { it.key == message.id }
        if (index < 0) return false
        // By the row above, as the message isn't measured yet.
        list.requestScrollToItem(index + before + 1, -(end - covered()))
        changes.broughtUp = message.copy(shape = shape)
        return true
    }

    /**
     * While you haven't scrolled since "Show more", keeps the message's top in place when it
     * changes size, as when a picture of unknown size has loaded.
     */
    suspend fun watchBroughtUp() {
        var last: LazyListItemInfo? = null
        snapshotFlow { list.isScrollInProgress to list.layoutInfo }.collect { (isScrolling, info) ->
            // Bringing it up may have had to stop a scroll.
            if (isScrolling && held == null) changes.broughtUp = null
            val row = changes.broughtUp?.let { message -> info.visibleItemsInfo.firstOrNull { it.key == message.id } }
            val before = last
            last = row
            if (held == null && row != null && row.key == before?.key && row.size != before.size) {
                val position = pinnedPosition(PinnedEdge.TOP, row.index, before.offset, before.size, info.totalItemsCount)
                if (position != null) list.requestScrollToItem(position.index, position.scrollOffset)
            }
        }
    }

    /**
     * For [items], which come after [before] other rows, to be laid out next: has the message that's
     * opening or closing keep its place among them. False if there's none.
     */
    fun holdAmong(items: List<FeedItem>, before: Int): Boolean {
        val held = held ?: return false
        val index = items.indexOfFirst { it.key == held.key }
        if (index < 0) return false
        if (index + before != held.index) {
            held.index = index + before
            request(held)
        }
        return true
    }

    /** For the next layout. The rows' heights play no part, as the top is where the row above starts. */
    private fun request(held: Held) {
        val index = if (held.edge == PinnedEdge.TOP) held.index + 1 else held.index
        list.requestScrollToItem(index, -held.place())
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
     *
     * With [glide], the edge is where that says in each frame instead of where it was, and
     * [onArrived] is called at the end.
     */
    private fun hold(
        key: Any,
        edge: PinnedEdge,
        isChanging: () -> Boolean,
        onScrolled: () -> Unit,
        bringsBottomUp: Boolean = false,
        glide: (() -> Int)? = null,
        onArrived: () -> Unit = {},
    ) {
        val info = list.layoutInfo
        val row = row(key) ?: return
        val offset = if (bringsBottomUp) row.offset.coerceAtLeast(0) else row.offset
        val position = pinnedPosition(edge, row.index, offset, row.size, info.totalItemsCount) ?: return
        holding?.cancel()
        val held = Held(key, edge, row.index, isBroughtUp = glide != null, glide ?: { -position.scrollOffset })
        this.held = held
        changes.broughtUp = (key as? Long)?.takeIf { glide != null }?.let { BroughtUp(it, shape) }
        // For the next layout, should the frame come before the loop below starts. This also
        // stops a fling that's still settling.
        request(held)
        holding = scope.launch {
            var dragged = false
            val watch = launch {
                listOfNotNull(list.interactionSource, barInteractions).map {
                    it.interactions
                }.merge().collect { if (it is DragInteraction.Start) dragged = true }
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
                            changes.broughtUp = null
                        } else {
                            request(held)
                        }
                        dragged
                    }
                    if (letGo) break
                    val now = row(key)?.size ?: break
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
                // Another one may have taken over.
                if (this@FeedViewport.held === held) this@FeedViewport.held = null
            }
            if (!dragged && row(key) != null) onArrived()
        }
    }
}
