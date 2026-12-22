package dev.ondt.zulix.core.content

import kotlin.math.min

/**
 * How tall a long message shows while it opens or closes: from [condensed] at [fraction] 0 to
 * [whole] at 1, rounded to whole pixels. Only the first [span] pixels past [condensed] move with
 * [fraction]; the rest of a taller message comes all at once at 1 and goes all at once just below
 * it.
 */
fun longMessageHeight(condensed: Int, whole: Int, fraction: Float, span: Int = Int.MAX_VALUE): Int = if (fraction >= 1f) {
    whole
} else {
    (condensed + min(whole - condensed, span) * fraction.coerceIn(0f, 1f)).toInt()
}

/** Which edge of a message stays at its place on the screen while the message changes size. */
enum class PinnedEdge { TOP, BOTTOM }

/** A scroll position of a lazy list: the item at [index] with [scrollOffset], as LazyListState takes them. */
data class ListPosition(val index: Int, val scrollOffset: Int)

/**
 * The position that keeps the [edge] of the row at [index] where it is in a reversed list (the
 * newest item at the bottom, index 0), whatever the row's height becomes. [offset] and [size] are
 * the row's LazyListItemInfo: its offset counts up from the list's content start, its bottom.
 * - The bottom stays where the row itself starts at the same offset.
 * - The top stays where the item above it, which starts where the row ends, starts at the same
 *   offset; null when there's no item above to hold on to.
 */
fun pinnedPosition(edge: PinnedEdge, index: Int, offset: Int, size: Int, itemCount: Int): ListPosition? = when (edge) {
    PinnedEdge.BOTTOM -> ListPosition(index, -offset)
    PinnedEdge.TOP -> if (index + 1 < itemCount) ListPosition(index + 1, -(offset + size)) else null
}

/**
 * Which edge of the row at [offset], [size] tall, to keep in place so that it stays in view as it
 * changes size: [preferred] if that's on the screen, and otherwise the other one if that is.
 * [viewportEnd] is the top of the list, in the same coordinates.
 */
fun visibleEdge(preferred: PinnedEdge, offset: Int, size: Int, viewportEnd: Int): PinnedEdge {
    val isTopShown = offset + size <= viewportEnd
    val isBottomShown = offset >= 0
    return when {
        isTopShown == isBottomShown -> preferred
        isTopShown -> PinnedEdge.TOP
        else -> PinnedEdge.BOTTOM
    }
}
