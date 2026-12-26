package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.IntOffset
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.ui.Times
import java.time.LocalDate

/**
 * Which recipient bar is stuck to the top of a feed that mixes conversations, and where, as with the
 * web app's position: sticky. It's the bar of the messages at the top, once its own place is above
 * that, and the next bar pushes it out. A lazy list drawn from the bottom up can't do that itself,
 * so [StuckBarView] draws it over the list.
 */
@Stable
internal class StuckBar(
    private val list: LazyListState,
    /** The height of a bar, and of the gap above each in its row, in pixels. */
    private val height: Int,
    private val gap: Int,
) {
    data class Content(val conversation: Conversation, val date: LocalDate)

    private data class Placed(val content: Content, val messageId: Long?, val top: Int)

    private var rows by mutableStateOf(Rows(emptyList(), 0))

    /** Drags of the list that start on the bar. */
    val interactions = MutableInteractionSource()

    /** [items] come after [before] other rows of the list. */
    fun update(items: List<FeedItem>, before: Int) {
        if (rows.items !== items || rows.before != before) rows = Rows(items, before)
    }

    private val placed by derivedStateOf { place() }

    /** Null while no bar is stuck. */
    val content by derivedStateOf { placed?.content }

    /**
     * The message at the top, below the bar, or null for one on its way to the server. Not part of
     * [content], which would then change with every message that scrolls by.
     */
    val messageId get() = placed?.messageId

    /** From the top of the feed, and above it while the next bar pushes this one out. */
    val top get() = placed?.top ?: 0

    /** How much of the feed's top it covers now. */
    val bottom get() = placed?.let { it.top + height } ?: 0

    private fun place(): Placed? {
        val info = list.layoutInfo
        val rows = rows
        var bar: FeedItem.Recipient? = null
        var below: FeedItem? = null
        var next: Int? = null
        // From the top of the screen down, as far as the bar reaches.
        for (row in info.visibleItemsInfo.asReversed()) {
            val top = info.viewportEndOffset - row.offset - row.size
            if (top >= height) break
            val index = rows.indexOf(row)
            if (index < 0) continue
            val item = rows.items[index]
            if (item is FeedItem.Recipient) {
                if (top + gap >= 0) {
                    next = top
                    break
                }
                bar = item
            } else if (bar == null) {
                bar = rows.barOf(index)
            }
            below = item
        }
        if (bar == null || below == null) return null
        val top = if (next == null) 0 else minOf(0, next - height)
        if (top <= -height) return null
        return when (below) {
            is FeedItem.Recipient -> Placed(Content(bar.conversation, below.date), below.firstMessageId, top)
            is FeedItem.Date -> Placed(Content(bar.conversation, below.date), below.firstMessageId, top)
            is FeedItem.Subscription -> Placed(Content(bar.conversation, below.day), below.aboveId, top)
            is FeedItem.Posted -> Placed(Content(bar.conversation, Times.day(below.message.sentAt)), below.message.id, top)
            is FeedItem.Outgoing -> Placed(Content(bar.conversation, LocalDate.now()), null, top)
        }
    }

    private class Rows(val items: List<FeedItem>, val before: Int) {
        /** For each item, where the bar above it is, or -1. */
        private val bars by lazy(LazyThreadSafetyMode.NONE) {
            IntArray(items.size).also { bars ->
                var bar = -1
                for (index in items.indices.reversed()) {
                    if (items[index] is FeedItem.Recipient) bar = index
                    bars[index] = bar
                }
            }
        }

        fun barOf(index: Int) = items.getOrNull(bars[index]) as? FeedItem.Recipient

        /** The list may still show the items it had before. */
        fun indexOf(row: LazyListItemInfo): Int {
            val index = row.index - before
            return if (items.getOrNull(index)?.key == row.key) index else items.indexOfFirst { it.key == row.key }
        }
    }
}

/** The [StuckBar] of [items] in [list], or null for a feed without bars, whose [height] is 0. */
@Composable
internal fun rememberStuckBar(list: LazyListState, height: Int, gap: Int, items: List<FeedItem>, before: Int): StuckBar? {
    if (height == 0) return null
    val bar = remember(list, height, gap) { StuckBar(list, height, gap).also { it.update(items, before) } }
    SideEffect { bar.update(items, before) }
    return bar
}

/** Shows [bar] over the top of [list], drawn by [content]. The list scrolls from it as from anywhere else. */
@Composable
internal fun StuckBarView(bar: StuckBar, list: LazyListState, content: @Composable (StuckBar.Content) -> Unit) {
    val shown = bar.content ?: return
    // TalkBack reads it before the messages, as it's above them.
    Box(
        Modifier.fillMaxWidth().clipToBounds().semantics {
            isTraversalGroup = true
            traversalIndex = -1f
        },
    ) {
        // The list is drawn from the bottom up, so a drag down goes forward in it.
        Box(
            Modifier.offset { IntOffset(0, bar.top) }
                .scrollable(list, Orientation.Vertical, reverseDirection = false, interactionSource = bar.interactions),
        ) { content(shown) }
    }
}
