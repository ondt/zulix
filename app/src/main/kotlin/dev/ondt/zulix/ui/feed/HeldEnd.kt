package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import dev.ondt.zulix.ui.channel.BannerBelow
import dev.ondt.zulix.ui.channel.LocalBannerBelow
import kotlinx.coroutines.flow.filter

/**
 * Keeps the messages of a channel's feed where they are on screen as the [banner] below it comes or goes. The [list] is laid out
 * from the bottom up, so they would move with its end. Instead, there's more or less [room] below the newest message, until
 * enough is out of view there to scroll by that much, which doesn't show. Only at the very end does a banner that comes push
 * them up, once it has used up what's left of that room.
 */
@Stable
internal class HeldEnd(private val list: LazyListState, private val banner: BannerBelow?) {
    /** How much is taken below the feed where the messages are at their place without any more [room]. Null if that's as it is. */
    private var held by mutableStateOf<Int?>(null)

    /** Whether the banner pushes the messages up. */
    private var pushes by mutableStateOf(false)

    /** Whether the banner is about to go, which the feed may know first. */
    private var goes by mutableStateOf(false)

    /** The layout in which it last scrolled, until there's a newer one. */
    private var settledIn: LazyListLayoutInfo? = null

    private var wasUnsubscribed = false
    private var newest: FeedItem? = null

    private val taken get() = banner?.taken ?: 0
    private val takenAtRest get() = banner?.let { if (goes) it.bar else it.takenAtRest } ?: 0

    /** What to add to the room below the newest message, in pixels. */
    val room: Int get() = held?.let { (it - taken).coerceAtLeast(if (pushes) 0 else Int.MIN_VALUE) } ?: 0

    /** Before new [items] are laid out. */
    fun onItems(items: List<FeedItem>, isUnsubscribed: Boolean) {
        val before = newest
        newest = items.firstOrNull()
        if (banner == null) return
        if (wasUnsubscribed && !isUnsubscribed && takenAtRest > banner.bar) {
            hold()
            goes = true
        }
        wasUnsubscribed = isUnsubscribed
        // The row that says you subscribed goes again with the subscription, and leaves its room.
        val rows = list.layoutInfo.visibleItemsInfo
        if (before is FeedItem.Subscription && newest?.key != before.key && !list.canScrollBackward &&
            rows.firstOrNull()?.key == before.key
        ) {
            val above = rows.find { it.key == newest?.key } ?: return
            held = (held ?: taken) + above.offset
        }
    }

    /** Before the banner starts to move. */
    fun onMove() {
        if (banner == null) return
        goes = false
        val then = takenAtRest
        if (then < taken) return hold()
        pushes = !list.canScrollBackward || list.isScrollInProgress
        val more = then - (held ?: taken)
        if (pushes || more <= 0) return
        held = then
        scrollBy(more)
    }

    private fun hold() {
        held = held?.let { if (pushes) maxOf(it, taken) else it } ?: taken
        pushes = false
    }

    /** How far the list can be scrolled without moving anything on screen, for that much less room, in pixels. */
    private val excess: Int
        get() {
            val left = (held ?: return 0) - takenAtRest
            if (left <= 0) return 0
            val info = list.layoutInfo
            // It doesn't know the last scroll yet.
            if (info === settledIn) return 0
            // The line for newer messages only comes for a moment.
            val end = info.visibleItemsInfo.firstOrNull { it.index > 0 || it.key != NEWER_ROW }
            val below = if (end == null || end.index > 1) Int.MAX_VALUE else (-end.offset).coerceAtLeast(0)
            // While the banner moves, the room that's there may not be enough.
            return minOf(left, below, info.beforeContentPadding.coerceAtLeast(0))
        }

    private val isDone get() = held.let { it != null && it <= takenAtRest && room == 0 && banner?.isMoving == false }

    /** Whether there's something to [settle] while nothing scrolls. */
    val hasToSettle: Boolean get() = held != null && !list.isScrollInProgress && (excess != 0 || isDone)

    /** Scrolls in place of the room that isn't needed. */
    fun settle() {
        val by = excess
        if (by != 0) {
            held = held?.minus(by)
            scrollBy(-by)
            settledIn = list.layoutInfo
        }
        if (isDone) held = null
    }

    /** Before the list scrolls by an animation, which would start from the last layout, and so undo the scroll by [settle]. */
    suspend fun settleFirst() {
        settle()
        repeat(MOST_FRAMES) { if (settledIn === list.layoutInfo) withFrameNanos {} }
    }

    private fun scrollBy(pixels: Int) = list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + pixels)

    private companion object {
        /** A new layout comes with the next one, unless nothing is laid out. */
        const val MOST_FRAMES = 3
    }
}

@Composable
internal fun rememberHeldEnd(list: LazyListState): HeldEnd {
    val banner = LocalBannerBelow.current
    val held = remember(list, banner) { HeldEnd(list, banner) }
    if (banner != null) {
        DisposableEffect(held) {
            banner.watchers += held::onMove
            onDispose { banner.watchers -= held::onMove }
        }
        LaunchedEffect(held) { snapshotFlow { held.hasToSettle }.filter { it }.collect { held.settle() } }
    }
    return held
}
