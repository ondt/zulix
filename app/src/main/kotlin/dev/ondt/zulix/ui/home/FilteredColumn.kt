package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import dev.ondt.zulix.ui.components.LocalStillRows
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.withBannerRoom

/**
 * A [SteadyColumn] under a [filter]. Once [shown] differs, such as by another filter, it's another list, which starts at its top.
 * A screenful of its rows takes several frames' time to build, so they come over a few: the first draws what was pressed, the
 * second keeps the rows that are on screen already, and the next ones add the others from the top.
 */
@Composable
internal fun FilteredColumn(
    shown: Any?,
    filter: ListFilter,
    modifier: Modifier,
    list: LazyListState,
    contentPadding: PaddingValues,
    /** See [LocalStillRows]. */
    isStill: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val rows = remember(list) { ArrivingRows(list, shown) }
    if (rows.shown == shown) rows.last = content
    LaunchedEffect(rows, shown) {
        if (rows.shown != shown) {
            withFrameNanos {
                rows.startOver(shown)
                filter.hidden = 0f
            }
        }
        while (!rows.isWhole) withFrameNanos { rows.add() }
    }
    val current = rows.last
    val all = remember(rows, current) { AllRows().apply(current).rows }
    rows.all = all
    val emitted: LazyListScope.() -> Unit = remember(rows, all) { { rows.emit(this, all) } }
    CompositionLocalProvider(LocalStillRows provides isStill) {
        SteadyColumn(modifier.then(RemeasuredElement(rows)), list, contentPadding.withBannerRoom(list), content = emitted)
    }
}

/** How much of a frame new rows may take. The rest is for those that move or fade. */
private const val ADDING_NANOS = 3_000_000L

private class ArrivingRows(private val list: LazyListState, shown: Any?) {
    /** What the rows are of. Something else only from the frame after it was chosen. */
    var shown by mutableStateOf(shown)
        private set

    /** What fills the list, until then the old one. */
    var last: LazyListScope.() -> Unit = {}

    var all: List<AnyRow> = emptyList()

    var isWhole by mutableStateOf(true)
        private set

    /** The keys of the rows that were on screen when the list started over. */
    private var stayed by mutableStateOf(emptySet<Any>())

    /** How many of the others there are by now. */
    private var added by mutableIntStateOf(0)

    var remeasurement: Remeasurement? = null

    fun startOver(shown: Any?) {
        stayed = list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
        added = 0
        isWhole = false
        list.requestScrollToItem(0)
        this.shown = shown
    }

    /** Adds rows for as long as another one would still fit into [ADDING_NANOS], but at least one. */
    fun add() {
        val start = System.nanoTime()
        var last = start
        var longest = 0L
        do {
            added++
            // Otherwise it would hold on to its first row, and what comes above that stays out of sight.
            val isAtTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
            if (isAtTop && !list.isScrollInProgress) list.requestScrollToItem(0)
            remeasurement?.forceRemeasure()
            if (isFull()) isWhole = true
            val now = System.nanoTime()
            longest = maxOf(longest, now - last)
            last = now
        } while (!isWhole && now + longest < start + ADDING_NANOS)
    }

    /** Whether the last row added is below the screen, or was the last one. */
    private fun isFull(): Boolean {
        var left = added
        val lastAdded = all.indexOfFirst { it.key !in stayed && --left == 0 }
        if (lastAdded < 0) return true
        val bottom = list.layoutInfo.visibleItemsInfo.lastOrNull()?.key ?: return false
        return all.indexOfFirst { it.key == bottom } < lastAdded
    }

    fun emit(scope: LazyListScope, all: List<AnyRow>) {
        var left = if (isWhole) Int.MAX_VALUE else added
        val here = if (isWhole) all else all.filter { it.key in stayed || left-- > 0 }
        scope.items(here.size, { here[it].key }, { here[it].type }) { ShownRow(here[it]) }
    }
}

/** A row of its own, so that one that's here already isn't composed again when another one comes. */
@Composable
private fun LazyItemScope.ShownRow(row: AnyRow) = row.content(this, row.index)

/** Any item of a lazy list, the [index]th of those it was given with. */
private class AnyRow(val key: Any, val type: Any?, val index: Int, val content: @Composable LazyItemScope.(Int) -> Unit)

/** Only collects what a lazy list would show. */
private class AllRows : LazyListScope {
    val rows = ArrayList<AnyRow>()

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        rows += AnyRow(requireNotNull(key) { "An item without a key" }, contentType, 0) { content() }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        requireNotNull(key) { "Items without keys" }
        repeat(count) { rows += AnyRow(key(it), contentType(it), it, itemContent) }
    }

    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.(Int) -> Unit) =
        error("Headers don't stick here")
}

private data class RemeasuredElement(private val rows: ArrivingRows) : RemeasurementModifier {
    override fun onRemeasurementAvailable(remeasurement: Remeasurement) {
        rows.remeasurement = remeasurement
    }
}
