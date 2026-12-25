package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import dev.ondt.zulix.ui.Slices
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import kotlin.math.abs

/**
 * A [LazyColumn] for rows that change their order by themselves, such as conversations sorted by time. What's on
 * screen stays where it is while rows come, go and move around it.
 *
 * The list itself holds on to the first row shown, by its key. When that one gets a message and goes to the top, the
 * list goes along, far from what you were reading. When it goes for good, the rows below it shift. This holds on to
 * the rows that stayed instead.
 *
 * At its very top, the list stays there, so what's new shows. Every item needs a key.
 *
 * Built ahead, it's laid out in [slices].
 */
@Composable
internal fun SteadyColumn(
    modifier: Modifier,
    state: LazyListState,
    contentPadding: PaddingValues,
    slices: Slices = rememberSlices(state),
    content: LazyListScope.() -> Unit,
) {
    HoldRows(state, content)
    LazyColumn(Modifier.sliced(slices).then(modifier), state, contentPadding, content = content)
}

@Composable
private fun HoldRows(list: LazyListState, content: LazyListScope.() -> Unit) {
    val latest by rememberUpdatedState(content)
    val keys by remember { derivedStateOf { KeyList().apply(latest).keys } }
    val last = remember(list) { arrayOf(keys) }
    val old = last[0]
    if (old == keys) return
    last[0] = keys
    // As of the last layout, which still has the old rows. The next one takes the new place, with no frame between.
    Snapshot.withoutReadObservation {
        val top = list.firstVisibleItemIndex
        if (top == 0) {
            val isMoved = list.firstVisibleItemScrollOffset == 0 && old.firstOrNull() != keys.firstOrNull()
            if (isMoved) list.requestScrollToItem(0)
            return@withoutReadObservation
        }
        // Something else has just moved the list, and the layout doesn't know it yet.
        val visible = list.layoutInfo.visibleItemsInfo.filter { it.index >= top && old.getOrNull(it.index) == it.key }
        if (visible.firstOrNull()?.index != top) return@withoutReadObservation
        val (from, to) = rowThatStayed(old, keys, visible.map { it.index }) ?: return@withoutReadObservation
        // The list finds the first row by itself, unless it's too far. Then the others glide, which a request to scroll ends.
        if (from == top && abs(to - from) < FOUND_WITHIN) return@withoutReadObservation
        list.requestScrollToItem(to, -visible.first { it.index == from }.offset)
    }
}

/** How far a lazy list looks for its first row's key, a little less than it does. */
private const val FOUND_WITHIN = 90

/**
 * The first of the [visible] rows, by their places in [old], that kept its place among the others: where it was and
 * where it is in [new]. Null if none is left.
 *
 * A row left its place if it isn't in the longest run of rows that are still in the same order. What came or went
 * around them makes no difference.
 */
internal fun rowThatStayed(old: List<Any>, new: List<Any>, visible: List<Int>): Pair<Int, Int>? {
    val places = HashMap<Any, Int>(new.size * 2)
    new.forEachIndexed { index, key -> places[key] = index }
    val now = IntArray(old.size) { places[old[it]] ?: -1 }
    val stayed = longestInOrder(now)
    return visible.firstOrNull { stayed[it] }?.let { it to now[it] }
}

/** Marks the longest run of [places] that go up, not counting negative ones. */
private fun longestInOrder(places: IntArray): BooleanArray {
    // For each length, where the run of that length with the lowest end ends.
    val ends = IntArray(places.size)
    val before = IntArray(places.size) { -1 }
    var length = 0
    for (index in places.indices) {
        if (places[index] < 0) continue
        var low = 0
        var high = length
        while (low < high) {
            val middle = (low + high) / 2
            if (places[ends[middle]] < places[index]) low = middle + 1 else high = middle
        }
        if (low > 0) before[index] = ends[low - 1]
        ends[low] = index
        if (low == length) length++
    }
    val isIn = BooleanArray(places.size)
    var index = if (length > 0) ends[length - 1] else -1
    while (index >= 0) {
        isIn[index] = true
        index = before[index]
    }
    return isIn
}

/** Only collects the keys of what a lazy list would show. */
private class KeyList : LazyListScope {
    val keys = ArrayList<Any>()

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        keys += requireNotNull(key) { "An item without a key" }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        requireNotNull(key) { "Items without keys" }
        repeat(count) { keys += key(it) }
    }

    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.(Int) -> Unit) {
        keys += requireNotNull(key) { "A header without a key" }
    }
}
