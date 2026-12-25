package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ondt.zulix.ui.BUILDING_NANOS
import dev.ondt.zulix.ui.BuiltInParts
import kotlinx.coroutines.flow.first

/**
 * Builds the rows that arrive below the newest one before they show, a part in each frame, as all of it takes longer than a
 * frame has. Until then a row is in the list without any height, so nothing moves for it. Then it has all of its height at
 * once, together with the others that came with it, such as its topic's bar.
 */
@Stable
internal class Arrivals(private val list: LazyListState) {
    private var items = emptyList<FeedItem>()

    /** Those that came together show together, and in the order they came. */
    private val waiting = mutableStateListOf<List<Arrival>>()

    /** Is told of your own messages when they show, with what each is known by here. */
    var onSentShown: (localId: String) -> Unit = {}

    operator fun get(key: Any): Arrival? = waiting.firstNotNullOfOrNull { rows -> rows.find { it.item.key == key } }

    /** Before the list is laid out with [now]. With [canWait] false, new ones show right away, as those do that it's too late for. */
    fun update(now: List<FeedItem>, canWait: Boolean) {
        if (now === items) return
        val newest = items.firstOrNull()?.key
        val known = items
        items = now
        val count = if (newest == null) -1 else now.indexOfFirst { it.key == newest }
        if (count == 0) return
        if (canWait && count > 0 && count + waiting.sumOf { it.size } <= MOST_WAITING) {
            waiting += now.take(count).map(::Arrival)
            return
        }
        while (waiting.isNotEmpty()) showNext()
        val before = known.mapTo(HashSet()) { it.key }
        now.asSequence().takeWhile { it is FeedItem.Outgoing && it.key !in before }.forEach(::tellShown)
    }

    suspend fun awaitShown(key: Any) {
        snapshotFlow { this[key] == null }.first { it }
    }

    suspend fun build() {
        while (true) {
            snapshotFlow { waiting.isNotEmpty() }.first { it }
            withFrameNanos { waiting.firstOrNull()?.let(::buildPart) }
        }
    }

    private fun buildPart(rows: List<Arrival>) {
        val end = System.nanoTime() + BUILDING_NANOS
        val isLate = rows.first().frames++ >= MOST_FRAMES
        // Those out of view have nothing to build. Showing the others takes time, too.
        if (isLate ||
            (rows.all { !it.row.hasPlace || it.row.build(end, BUILDING_NANOS / 2) } && System.nanoTime() < end - BUILDING_NANOS / 2)
        ) {
            showNext()
        }
    }

    private fun showNext() = waiting.removeAt(0).forEach {
        it.row.show()
        tellShown(it.item)
    }

    private fun tellShown(item: FeedItem) {
        if (item is FeedItem.Outgoing) onSentShown(item.message.localId)
    }

    val isNearEnd: Boolean get() = list.firstVisibleItemIndex <= MOST_WAITING

    private companion object {
        /** Rows. When more arrive at once or too fast, they aren't worth a delay that would add up. */
        const val MOST_WAITING = 6

        /** From then on it's better late in one frame than later still. */
        const val MOST_FRAMES = 5
    }
}

/** A row of the [Arrivals]. */
@Stable
internal class Arrival(val item: FeedItem) {
    val row = BuiltInParts()
    var frames = 0
}

/** A row of a list, which waits for its turn with an [arrival]. */
@Composable
internal fun Arriving(arrival: Arrival?, row: @Composable () -> Unit) {
    if (arrival == null) row() else BuiltInParts(arrival.row, row)
}

/** With [isInPlace] false, the list doesn't show yet, or not all of it. */
@Composable
internal fun rememberArrivals(
    list: LazyListState,
    items: List<FeedItem>,
    hasNewest: Boolean,
    isInPlace: Boolean,
    onSentShown: (localId: String) -> Unit,
): Arrivals {
    val arrivals = remember(list) { Arrivals(list) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Before the new rows are laid out.
    SideEffect {
        arrivals.onSentShown = onSentShown
        arrivals.update(items, hasNewest && isInPlace && arrivals.isNearEnd && lifecycle.currentState == Lifecycle.State.RESUMED)
    }
    LaunchedEffect(arrivals) { arrivals.build() }
    return arrivals
}
