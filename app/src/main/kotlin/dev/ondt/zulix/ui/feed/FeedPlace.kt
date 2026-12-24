package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Finds the feed's place again when its rows have other heights, as after the screen turned.
 *
 * The list saves the row at its bottom edge by its position, and how many pixels of the row are below the edge. When
 * the row gets lower than that, the list moves on to the rows above it, and turning back doesn't undo it. So this keeps
 * the row itself and how tall it was, and puts the same part of it at the edge again. Until you scroll, it does so from
 * the place you left and not from the one it made of it, so turning back leads exactly to where you were.
 *
 * A feed you haven't scrolled since it opened opens again instead, as the message it opened at may be too
 * far above the edge for a lower screen. One at its newest message stays there.
 */
internal class FeedPlace private constructor(private val list: LazyListState, private var left: Place?) {
    /** The row with [key] at the bottom edge, [size] tall, [offset] pixels of it below the edge. */
    private data class Row(val key: Any, val offset: Int, val size: Int)

    /** [row] is in rows laid out for [width], which stands for everything their heights depend on. */
    private class Place(val row: Row, val width: String, val isAtEnd: Boolean, val isAsOpened: Boolean)

    /** What became of the place in [left]. While the feed is still there, you haven't scrolled. */
    private var found: Row? = null
    private var width: String? = null

    /** Whether the next layout still has to show the same part of the row in [left]. */
    private var isPending = false

    private fun row(): Row? {
        val index = list.firstVisibleItemIndex
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        return Row(row.key, list.firstVisibleItemScrollOffset, row.size)
    }

    /** The place to find again: where the feed is, or where it was if it only got here by itself. */
    private fun current(): Place? {
        val row = row()
        val width = width
        return if (row == null || width == null || row == found) left else Place(row, width, !list.canScrollBackward, isAsOpened = false)
    }

    /**
     * Before the first layout for a [width]. [indexOf] is where the row with a key is in the list, or -1, and [open]
     * scrolls to where the feed opens.
     */
    fun find(width: String, hasNewest: Boolean, indexOf: (key: Any) -> Int, open: () -> Unit) {
        // In a window that changes its size, the last layout is still the one for the old width.
        if (this.width != null) left = current()
        this.width = width
        val place = left
        isPending = true
        if (place == null) return
        val index = indexOf(place.row.key)
        when {
            place.isAtEnd && hasNewest -> list.requestScrollToItem(0)

            place.isAsOpened && place.width != width -> open()

            // As it was in the list's own state.
            index < 0 -> left = null

            // The rows are as tall as they were.
            place.width == width -> list.requestScrollToItem(index, place.row.offset)

            // All of the row that fits, for [onLaidOut] to know its height.
            else -> list.requestScrollToItem(index)
        }
    }

    /** Leaves finding the place to something else. */
    fun skip(width: String) {
        this.width = width
        left = null
        found = null
        isPending = false
    }

    /** After a layout and before it's drawn. */
    fun onLaidOut(scope: CoroutineScope) {
        if (!isPending) return
        isPending = false
        val width = width ?: return
        val place = left
        val row = row()
        if (place == null) {
            left = row?.let { Place(it, width, !list.canScrollBackward, isAsOpened = true) }
        } else if (row != null && row.key == place.row.key && place.width != width && !place.isAtEnd && !place.isAsOpened) {
            val offset = (place.row.offset.toFloat() / place.row.size * row.size).roundToInt()
            // Laid out there when this returns, so nothing shows anywhere else first.
            if (offset > 0) scope.launch(start = CoroutineStart.UNDISPATCHED) { list.scrollToItem(list.firstVisibleItemIndex, offset) }
        }
        found = row()
    }

    companion object {
        @Composable
        fun remember(list: LazyListState): FeedPlace {
            val saver = remember(list) { saver(list) }
            return rememberSaveable(list, saver = saver) { FeedPlace(list, null) }
        }

        private fun saver(list: LazyListState): Saver<FeedPlace, Any> = listSaver(
            save = {
                it.current()?.run { listOf(row.key, row.offset, row.size, width, isAtEnd, isAsOpened) }.orEmpty()
            },
            restore = { saved ->
                val place = if (saved.isEmpty()) {
                    null
                } else {
                    Place(Row(saved[0], saved[1] as Int, saved[2] as Int), saved[3] as String, saved[4] as Boolean, saved[5] as Boolean)
                }
                FeedPlace(list, place)
            },
        )
    }
}
