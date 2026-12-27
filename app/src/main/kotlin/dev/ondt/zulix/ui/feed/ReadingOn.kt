package dev.ondt.zulix.ui.feed

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.copy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.content.FeedChanges
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** What's kept of [ReadingOn] while a feed is on the back stack, also while its list is built anew. */
@Stable
internal class ReadingMemory {
    /** Whether the feed has opened, so that it isn't treated as new when you come back to it. */
    var hasOpened = false

    /** Until the first message is at its place, after you came here with the button. */
    var isArriving = false

    /** Whether that's from further up in the same feed, whose messages in between weren't loaded. */
    var isFromHere = false

    /** From a tap on the button until you write or scroll back up. The arrow to the next conversation is only there meanwhile. */
    var isOn by mutableStateOf(false)

    /** Whether you used the button, here or to come here. */
    var hasUsed by mutableStateOf(false)

    /** While only the button marks messages as read, and not what's on the screen. */
    var isPaused by mutableStateOf(false)

    /** Whether there's room for the button below the newest message. */
    var hasRoom by mutableStateOf(false)

    /** Taps in a row, for telling once what holding the button does. */
    var taps = 0

    /** The messages that were unread when they first showed up here. */
    val fresh = HashSet<Long>()

    /** Those of them that were read with the button or have been on the screen whole. */
    val done = HashSet<Long>()

    /** Those marked as read from here. They may still have parts to show, unlike others that are read by now. */
    val marked = HashSet<Long>()

    /** Those of [marked] that have become read since. */
    val read = HashSet<Long>()
}

/** Where things are in a feed, in pixels. */
internal interface FeedEdges {
    /** How much the bar and the notice cover at its top. */
    val top: Int

    /** What's behind the navigation bar at its bottom. */
    val bottom: Int

    /** From its bottom up to the top of the button over the messages. */
    val button: Int

    /** The room below the newest message, with or without that for the arrow. */
    fun room(hasArrow: Boolean): Int

    /** The same with the row of the note there, which only takes what it needs more than the room. */
    fun roomWithNote(hasArrow: Boolean): Int

    /** Two lines of text. */
    val repeated: Int
}

/**
 * Goes through the unread messages of a feed with the button over them. A tap brings the next one that hasn't been on the
 * screen whole to its place, which the [step] decides, one that's taller than the screen part by part. It never goes back
 * up, and only knows what's below the top of the screen.
 */
@Stable
internal class ReadingOn(
    private val list: LazyListState,
    private val memory: ReadingMemory,
    private val parts: SeenParts,
    private val changes: FeedChanges,
    private val viewport: FeedViewport,
    private val edges: FeedEdges,
    /** What the heights of messages depend on. */
    private val layout: String,
    private val scope: CoroutineScope,
    private val onSeen: (List<Long>) -> Unit,
    /** Opens the feed again at an unread message that isn't loaded. */
    private val openAt: (Long) -> Unit,
) {
    var step = ReadingStep.ONE
    var opensLong = true

    /** Whether the arrow to the next conversation can come here, which needs room. */
    var hasArrow = false

    /** The items of the feed, after [before] other rows, the newest first. */
    private class Rows(val items: List<FeedItem>, val before: Int) {
        val indexes = HashMap<Long, Int>(items.size * 2).apply {
            items.forEachIndexed { index, item -> if (item is FeedItem.Posted) put(item.message.id, index) }
        }

        val newest = (items.firstOrNull { it is FeedItem.Posted } as? FeedItem.Posted)?.message?.id

        fun message(id: Long): Message? = indexes[id]?.let { (items[it] as FeedItem.Posted).message }
    }

    private var rows = Rows(emptyList(), 0)

    /** The unread messages that haven't been on the screen whole, the oldest first. */
    private var pending by mutableStateOf(LongArray(0))

    /** Unread messages newer than those that are loaded. */
    var beyond by mutableStateOf(emptyList<Long>())

    /** How many are below, also in part. */
    val left by derivedStateOf {
        val from = below()
        val at = pending.binarySearch(from)
        pending.size - (if (at < 0) -at - 1 else at) + beyond.size
    }

    /** Whether the button showed while you read on. After that it's there as soon as you scroll away from the newest message. */
    var hasEnded by mutableStateOf(false)
        private set

    private class Step(val id: Long, val unseen: Int, val job: Job)
    private var going: Step? = null

    /** While a message that was cut short opens, which moves the list by itself. */
    private var isOpening = false
    private var hasWaitingTap = false

    fun update(items: List<FeedItem>, before: Int) {
        if (rows.items === items && rows.before == before) return
        rows = Rows(items, before)
        for (item in items) {
            val message = (item as? FeedItem.Posted)?.message ?: continue
            if (message.isRead) {
                if (message.id in memory.marked) memory.read += message.id
            } else {
                memory.fresh += message.id
                // Marked as unread again, so it's as good as new.
                if (memory.read.remove(message.id)) {
                    memory.marked -= message.id
                    memory.done -= message.id
                    parts.forget(message.id)
                }
            }
        }
        refresh()
    }

    private fun refresh() {
        val now = rows.items.asReversed().mapNotNull { item ->
            val message = (item as? FeedItem.Posted)?.message ?: return@mapNotNull null
            message.id.takeIf { it in memory.fresh && it !in memory.done && (!message.isRead || it in memory.marked) }
        }.toLongArray()
        if (!now.contentEquals(pending)) pending = now
    }

    /** These were marked as read for being on the screen. */
    fun onMarked(ids: List<Long>) {
        memory.marked += ids
    }

    /** Whether the message with [id] was marked as read here, but may have parts that haven't been on the screen. */
    fun isKept(id: Long) = id in memory.marked && id !in memory.done

    /** From the line below which messages count to the top of [row]. */
    private fun topOf(row: LazyListItemInfo) = list.layoutInfo.viewportEndOffset - edges.top - row.offset - row.size

    private val height get() = list.layoutInfo.run { viewportEndOffset - viewportStartOffset } - edges.top - edges.bottom

    /** What's under the button doesn't count as seen. At the end it's gone, or has room of its own. */
    private val free get() = if (list.canScrollBackward) height - (edges.button - edges.bottom).coerceAtLeast(0) else height

    private fun isCut(id: Long): Boolean {
        val message = rows.message(id) ?: return false
        return opensLong && !message.isCollapsed && changes.of(message).length.isCutShort
    }

    /** The ID from which on messages are below the top of the screen, at least in part. */
    private fun below(): Long {
        var from = Long.MIN_VALUE
        for (row in list.layoutInfo.visibleItemsInfo.asReversed()) {
            val id = row.key as? Long ?: continue
            val hidden = -topOf(row)
            if (hidden <= 0) return id
            from = id + 1
            if (hidden < row.size && !isCut(id) && parts.firstUnseen(id, hidden, row.size) != null) return id
        }
        return from
    }

    private fun next(): Long? {
        val from = below()
        return pending.firstOrNull { it >= from }
    }

    private fun rowOf(id: Long) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    /** How far the list still has to move, in [pixels]. That's a guess until the message it goes to is laid out. */
    private class ToGo(val pixels: Int, val isGuess: Boolean = false)

    /** From the end of the screen to the message with [id] further down, by how tall the rows on the screen are. */
    private fun guessBelow(id: Long): Int {
        val visible = list.layoutInfo.visibleItemsInfo
        val index = rows.indexes[id] ?: return 0
        val between = list.firstVisibleItemIndex - 1 - (index + rows.before)
        return if (visible.isEmpty()) 0 else between.coerceAtLeast(0) * visible.sumOf { it.size } / visible.size
    }

    /** How far the list still has to move for the message with [id] to be at its place. */
    private fun toGo(id: Long, unseen: Int): ToGo {
        if (id !in rows.indexes) return ToGo(0)
        val row = rowOf(id)
        val top = row?.let(::topOf) ?: (height + guessBelow(id))
        val view = StepView(height, height - (edges.button - edges.bottom).coerceAtLeast(0), row?.size ?: 0, unseen, edges.repeated)
        val place = step.place(view)
        // With the last of the newest message, all the way to the end, as the button there is another one.
        if (row == null || place + view.size > view.free || id != rows.newest) {
            return ToGo(top - place, isGuess = row == null)
        }
        val end = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
        // While that's out of view, it's at least as far away as the room for the arrow.
        return ToGo(maxOf(top - place, if (end != null) -end.offset else edges.room(hasArrow)))
    }

    fun tap() {
        if (isOpening) {
            hasWaitingTap = true
            return
        }
        finish()
        start()
        val id = next()
        val further = beyond.minOrNull()
        when {
            id != null -> goTo(id)

            further != null -> {
                memory.isArriving = true
                memory.isFromHere = true
                openAt(further)
            }

            else -> scope.launch { list.animateScrollToItem(0) }
        }
    }

    private fun start() {
        memory.isOn = true
        memory.hasUsed = true
        memory.taps++
        if (step.isOneByOne) memory.isPaused = true
        makeRoom()
    }

    /** A step that's still on its way is done at once, so that no tap is lost and nothing is skipped. */
    private fun finish() {
        val step = going ?: return
        going = null
        step.job.cancel()
        do {
            val rest = toGo(step.id, step.unseen)
            val moved = if (rest.pixels > 0) list.dispatchRawDelta(-rest.pixels.toFloat()) else 0f
        } while (rest.isGuess && moved != 0f)
        onArrived(step.id)
    }

    private fun goTo(id: Long) {
        val row = rowOf(id)
        val length = rows.message(id)?.let { changes.of(it).length }
        if (row != null && isCut(id)) return open(id)
        // It's measured on the way, and by then it's too late to open it from the start.
        if (row == null && opensLong) length?.showAll()
        val unseen = if (row == null) 0 else parts.firstUnseen(id, (-topOf(row)).coerceAtLeast(0), row.size) ?: 0
        // Known before it's there, so its strip fades on the way.
        if (step.isOneByOne && row != null && row.size <= height - (edges.button - edges.bottom)) take(id)
        // Not started right here: making room may just have ended a fling, which would end this too.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                skipTo(id)
                list.glide({ toGo(id, unseen).pixels }, isGuess = { rowOf(id) == null })
                if (going?.job === self) {
                    going = null
                    onArrived(id)
                }
            } finally {
                // You scrolled yourself meanwhile, so the rest of the way isn't wanted any more.
                if (going?.job === self) going = null
            }
        }
        going = Step(id, unseen, job)
        job.start()
    }

    /**
     * Past most of what's between the screen and the message with [id], if that's a long way. Passing everything would build
     * several screens of messages in a few frames, and nobody could see any of it.
     */
    private suspend fun skipTo(id: Long) {
        if (rowOf(id) != null || guessBelow(id) <= FAR * height) return
        val visible = list.layoutInfo.visibleItemsInfo
        list.scrollToItem((rows.indexes[id] ?: return) + rows.before + visible.size)
    }

    private fun open(id: Long) {
        isOpening = true
        rows.message(id)?.let { changes.of(it).length.showMore() }
        scope.launch {
            try {
                // The hold on its edge begins with the next composition.
                repeat(2) { withFrameNanos {} }
                while (viewport.isHolding) withFrameNanos {}
            } finally {
                isOpening = false
            }
            onArrived(id)
            if (hasWaitingTap) {
                hasWaitingTap = false
                tap()
            }
        }
    }

    private fun onArrived(id: Long) = look(id.takeIf { step.isOneByOne })

    private fun take(id: Long) {
        memory.done += id
        memory.marked += id
        onSeen(listOf(id))
        refresh()
    }

    /** Remembers what's on the screen of messages that haven't been there whole, or only of the one with the ID [only], which it then marks as read. */
    fun look(only: Long? = null) {
        if (viewport.isHolding) return
        val free = free
        var hasNew = false
        for (row in list.layoutInfo.visibleItemsInfo) {
            val id = row.key as? Long ?: continue
            if ((only != null && id != only) || pending.binarySearch(id) < 0 || isCut(id)) continue
            val top = topOf(row)
            if (!parts.add(id, row.size, layout, from = (-top).coerceAtLeast(0), to = minOf(row.size, free - top))) continue
            if (only != null) return take(id)
            memory.done += id
            hasNew = true
        }
        if (hasNew) refresh()
    }

    /** Once the feed is open and laid out. Without unread messages out of view, there was nothing to tap for. */
    fun onOpened() {
        if (memory.isArriving) {
            memory.isArriving = false
            memory.isFromHere = false
            next()?.let { id -> if (isCut(id)) rows.message(id)?.let { changes.of(it).length.showAll() } else onArrived(id) }
        } else {
            look()
            if (memory.hasRoom && memory.fresh.isNotEmpty() && left == 0 && !list.canScrollBackward) memory.isOn = true
        }
    }

    /** Puts the first unread message at its place before anything has been drawn, after you came here with the button. */
    fun arrive() {
        if (!step.isOneByOne && !memory.isFromHere) return
        val id = next() ?: return
        val toGo = toGo(id, unseen = 0).pixels
        if (abs(toGo) > 1) list.dispatchRawDelta(-toGo.toFloat())
    }

    /** To the newest message, past all others, which stay unread. */
    fun toNewest(jump: () -> Unit) {
        going?.job?.cancel()
        going = null
        start()
        memory.taps = 0
        memory.isPaused = true
        scope.launch {
            try {
                if (rows.items.isNotEmpty() && beyond.isEmpty()) list.animateScrollToItem(0)
                jump()
            } finally {
                memory.isPaused = false
            }
        }
    }

    /** Below the newest message, without moving any. */
    private fun makeRoom() {
        if (memory.hasRoom || !hasArrow) return
        val more = arrowRoom()
        memory.hasRoom = true
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + more)
    }

    /** Whether the room for the arrow can go without moving a message, as the end is out of view. */
    val canDropRoom: Boolean
        get() {
            if (!memory.hasRoom || memory.isOn || list.isScrollInProgress) return false
            val less = edges.room(hasArrow = true) - edges.room(hasArrow = false)
            val end = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return true
            return less <= 0 || end.offset <= -less
        }

    /** How much further up the arrow puts what the list holds its place by, which is the note's row at the very end. */
    private fun arrowRoom() = if (list.firstVisibleItemIndex == 0) {
        edges.roomWithNote(hasArrow = true) - edges.roomWithNote(hasArrow = false)
    } else {
        edges.room(hasArrow = true) - edges.room(hasArrow = false)
    }

    fun dropRoom() {
        val less = arrowRoom()
        memory.hasRoom = false
        if (less > 0) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset - less)
    }

    /** Another one each time there may be something new on the screen. */
    val shown: Any get() = list.layoutInfo to pending

    /** You write, or go back to read something again. */
    fun end() {
        if (!memory.isOn) return
        memory.isOn = false
        memory.isPaused = false
        memory.taps = 0
        hasEnded = true
    }

    /** Follows how you scroll yourself. [slop] is how far up is on purpose, in pixels. */
    fun scrolls(slop: Float) = object : NestedScrollConnection {
        private var up = 0f

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f && source == NestedScrollSource.UserInput) {
                memory.isPaused = false
                up = if (consumed.y > 0) up + consumed.y else 0f
                if (up > slop) end()
            }
            return Offset.Zero
        }
    }
}

@Composable
internal fun rememberReadingOn(
    list: LazyListState,
    memory: ReadingMemory,
    parts: SeenParts,
    changes: FeedChanges,
    viewport: FeedViewport,
    edges: FeedEdges,
    layout: String,
    onSeen: (List<Long>) -> Unit,
    openAt: (Long) -> Unit,
): ReadingOn {
    val scope = rememberCoroutineScope()
    val latestOnSeen by rememberUpdatedState(onSeen)
    val latestOpenAt by rememberUpdatedState(openAt)
    return remember(list, memory, parts, changes, viewport, edges, layout) {
        ReadingOn(list, memory, parts, changes, viewport, edges, layout, scope, { latestOnSeen(it) }, { latestOpenAt(it) })
    }
}

/**
 * Moves the list on by what [toGo] says is left, in pixels, which may change on the way as more gets measured. While that
 * [isGuess], it keeps going to where it was first said to be.
 */
private suspend fun LazyListState.glide(toGo: () -> Int, isGuess: () -> Boolean) = scroll {
    var state = AnimationState(0f)
    var isStuck = false
    while (!isStuck) {
        val start = toGo()
        if (start <= 1) return@scroll
        val end = state.value + start
        var before = state.value
        // It goes on as fast as it was.
        state.animateTo(end, sequentialAnimation = state.velocity != 0f) {
            // Never past the place, as it would have to come back.
            val step = (value - before).coerceAtMost(if (isGuess()) Float.MAX_VALUE else toGo().toFloat())
            before = value
            // At the end of the list, it doesn't get any closer.
            isStuck = step > 0 && scrollBy(-step) == 0f
            if (isStuck || (!isGuess() && abs(toGo() - (end - value)) > 2f)) cancelAnimation()
        }
        state = state.copy(value = 0f)
    }
}

/** In heights of the screen, how far away a message is that isn't reached by scrolling all the way. */
private const val FAR = 2
