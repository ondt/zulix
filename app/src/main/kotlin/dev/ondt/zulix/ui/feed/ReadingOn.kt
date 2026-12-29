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
import dev.ondt.zulix.core.session.Unreads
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

    /** From a tap on the button until you write or scroll back up. The arrow to the next conversation is only there meanwhile. */
    var isOn by mutableStateOf(false)

    /** Whether you used the button, here or to come here. */
    var hasUsed by mutableStateOf(false)

    /** While only the button marks messages as read, and not what's on the screen. */
    var isPaused by mutableStateOf(false)

    /** From a hold that went past all unread messages until you scroll yourself, tap or write. The arrow is there at once meanwhile. */
    var isHeld by mutableStateOf(false)

    /** Which opening of the feed this is about, see [FeedUiState.opening]. */
    var opening = 0

    /** Those a hold went past that weren't loaded. */
    val passed = HashSet<Long>()

    /** Whether there's room for the button below the newest message. */
    var hasRoom by mutableStateOf(false)

    /** The message a tap on the button went to last, until you scroll yourself, write or leave. */
    var focused: Long? by mutableStateOf(null)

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

    /** The height of a line of text. */
    val line: Int
}

/**
 * Goes through the unread messages of a feed with the button over them. A tap brings the next one that hasn't been on the
 * screen whole to the top, where "Show more" brings one too, and marks it as read. One that's taller than the screen then comes
 * part by part. Near the newest message, where the list can't go on, only [ReadingMemory.focused] does. It never goes back up,
 * and only knows what's below the top of the screen.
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

    /** Unread messages newer than those that are loaded, without those a hold went past. */
    private var beyond by mutableStateOf(emptyList<Long>())

    /** [count] messages are below, also in part, without the focused one. [hasPart] if that one has more to show. */
    private data class Left(val count: Int, val hasPart: Boolean)

    /** Until the feed has opened, as it will be then, so that nobody sees that change. */
    private val ahead by derivedStateOf {
        val from = below()
        val at = pending.binarySearch(from)
        val first = if (at < 0) -at - 1 else at
        val count = pending.size - first + beyond.size
        if (isOpen || (memory.isPaused && !memory.isArriving)) {
            val hasPart = memory.focused?.let { it >= from && pending.binarySearch(it) >= 0 } == true
            Left(if (hasPart) count - 1 else count, hasPart)
        } else if (memory.isArriving) {
            val focused = pending.getOrNull(first)
            Left(if (focused == null) count else count - 1, hasPart = focused != null && !willBeSeen(focused))
        } else {
            Left(count - (first..<pending.size).count { willBeSeen(pending[it]) }, hasPart = false)
        }
    }

    /** Whether [onOpened] has been called for this list. */
    var isOpen by mutableStateOf(false)
        private set

    /** Whether it's known what's on the screen. */
    val isLaidOut by derivedStateOf { isOpen || list.layoutInfo.visibleItemsInfo.isNotEmpty() }

    /** Whether the arrow to the next conversation can come. */
    val leadsOn get() = memory.isOn || (!isOpen && endsAtOnce())

    /** Whether you've read all there is by only opening the feed. */
    private fun endsAtOnce() = !memory.isPaused && !memory.isArriving && memory.hasRoom && memory.fresh.isNotEmpty() && left == 0 &&
        !list.canScrollBackward

    /** Whether after [look] nothing of the message with [id] is left from the top of the screen on. */
    private fun willBeSeen(id: Long): Boolean {
        val row = rowOf(id)?.takeUnless { isCut(id) } ?: return false
        val top = topOf(row)
        val from = (-top).coerceAtLeast(0)
        val to = minOf(row.size, free - top)
        return to > from && parts.firstUnseen(id, to, row.size) == null
    }

    private var isStepping by mutableStateOf(false)

    /** What follows once the list got to its end on the way to the newest message. */
    private var jump: (() -> Unit)? by mutableStateOf(null)

    /** While the button still moves the list. */
    val isGoing get() = isStepping || jump != null

    /** How many unread messages are below, also in part. The one a tap went to isn't among them. */
    val left get() = ahead.count

    /** Whether the message a tap went to has more to show. */
    val hasPart get() = ahead.hasPart

    /** Whether the button showed while you read on. After that it's there as soon as you scroll away from the newest message. */
    var hasEnded by mutableStateOf(false)
        private set

    private class Step(val id: Long, val hidden: Int, val job: Job)
    private var going: Step? = null
        set(value) {
            field = value
            isStepping = value != null
        }

    /** While a message that was cut short opens, which moves the list by itself. */
    private var isOpening = false

    /** Until the room for the arrow that the last tap made is laid out. */
    private var makesRoom = false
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
                if (memory.read.remove(message.id)) startOver(message.id)
            }
        }
        refresh()
    }

    private fun startOver(id: Long) {
        memory.marked -= id
        memory.done -= id
        memory.passed -= id
        parts.forget(id)
        if (memory.focused == id) memory.focused = null
    }

    /** [unread] are all unread messages newer than those that are loaded. */
    fun updateBeyond(unread: List<Long>) {
        beyond = if (memory.passed.isEmpty()) unread else unread.filter { it !in memory.passed }
    }

    /** What a hold went past counts again once it's unread after it was read, as when marking it has failed. */
    fun followPassed(unreads: Unreads, unread: List<Long>) {
        if (memory.passed.isEmpty()) return
        val isAgain = { id: Long -> id in unreads && memory.read.remove(id) }
        val again = memory.passed.filter { id -> id !in rows.indexes && isAgain(id) }
        memory.passed.filterTo(memory.read) { it !in unreads }
        if (again.isEmpty()) return
        again.forEach(::startOver)
        updateBeyond(unread)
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

    /** Down to the button, under which nothing counts as seen. */
    private val aboveButton get() = height - (edges.button - edges.bottom).coerceAtLeast(0)

    /** How far the list still has to move for the message with [id] to be at the top, or with [hidden] of it above that. */
    private fun toGo(id: Long, hidden: Int): ToGo {
        if (id !in rows.indexes) return ToGo(0)
        val row = rowOf(id) ?: return ToGo(height + guessBelow(id), isGuess = true)
        val up = viewport.goal(row, hidden = hidden) - (row.offset + row.size)
        // With the last of the newest message, all the way to the end, as the button there is another one.
        if (row.size - hidden > aboveButton || id != rows.newest) return ToGo(up)
        val end = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
        // While that's out of view, it's at least as far away as the room for the arrow.
        return ToGo(maxOf(up, if (end != null) -end.offset else edges.room(hasArrow)))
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
                openAt(further)
            }

            else -> scope.launch { list.animateScrollToItem(0) }
        }
    }

    private fun start() {
        memory.isOn = true
        memory.hasUsed = true
        memory.taps++
        memory.isPaused = true
        memory.isHeld = false
        makeRoom()
    }

    /** A step that's still on its way is done at once, so that no tap is lost and nothing is skipped. */
    private fun finish() {
        val step = going ?: return
        going = null
        step.job.cancel()
        do {
            val rest = toGo(step.id, step.hidden)
            val moved = if (rest.pixels > 0) list.dispatchRawDelta(-rest.pixels.toFloat()) else 0f
        } while (rest.isGuess && moved != 0f)
        onArrived(step.id)
    }

    private fun partFrom(unseen: Int, row: LazyListItemInfo): Int {
        val places = (row.key as? Long)?.let(rows::message)?.let { changes.of(it).wholeParts.places() }.orEmpty()
        return nextPart(places, unseen, hidden = (-topOf(row)).coerceAtLeast(0), room = aboveButton, line = edges.line)
    }

    private fun goTo(id: Long) {
        memory.focused = id
        val row = rowOf(id)
        val length = rows.message(id)?.let { changes.of(it).length }
        if (row != null && isCut(id)) return open(id)
        // It's measured on the way, and by then it's too late to open it from the start.
        if (row == null && opensLong) length?.showAll()
        val unseen = if (row == null) 0 else parts.firstUnseen(id, (-topOf(row)).coerceAtLeast(0), row.size) ?: 0
        val hidden = if (row != null && unseen > 0 && row.size > aboveButton) partFrom(unseen, row) else 0
        // Known before it's there, so its strip fades on the way.
        if (row != null && row.size <= aboveButton) {
            markRead(id)
            memory.done += id
            refresh()
        }
        // Not started right here: making room may just have ended a fling, which would end this too.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                skipTo(id)
                list.glide({ toGo(id, hidden).pixels }, isGuess = { rowOf(id) == null })
                if (going?.job === self) {
                    going = null
                    onArrived(id)
                }
            } finally {
                // You scrolled yourself meanwhile, so the rest of the way isn't wanted any more.
                if (going?.job === self) going = null
            }
        }
        going = Step(id, hidden, job)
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
        scope.launch {
            try {
                // Room made by this tap moves what the list counts from, and the place at the top is worked out before it opens.
                if (makesRoom) {
                    repeat(2) { withFrameNanos {} }
                    makesRoom = false
                }
                rows.message(id)?.let { changes.of(it).length.showMore() }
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

    private fun onArrived(id: Long) {
        markRead(id)
        look(only = id)
    }

    /** However much of it shows, as you're at it now. */
    private fun markRead(id: Long) {
        if (memory.marked.add(id)) onSeen(listOf(id))
    }

    /** Remembers what's on the screen of messages that haven't been there whole, or only of the one with the ID [only]. */
    fun look(only: Long? = null) {
        // One that's opening is still as short as before until its first step.
        if (viewport.isHolding || isOpening) return
        val free = free
        var hasNew = false
        for (row in list.layoutInfo.visibleItemsInfo) {
            val id = row.key as? Long ?: continue
            if ((only != null && id != only) || pending.binarySearch(id) < 0 || isCut(id)) continue
            val top = topOf(row)
            if (!parts.add(id, row.size, layout, from = (-top).coerceAtLeast(0), to = minOf(row.size, free - top))) continue
            memory.done += id
            hasNew = true
        }
        if (hasNew) refresh()
    }

    /** Once the feed is open and laid out. Without unread messages out of view, there was nothing to tap for. */
    fun onOpened() {
        if (memory.isArriving) {
            memory.isArriving = false
            next()?.let { id ->
                memory.focused = id
                onArrived(id)
            }
        } else {
            // Until you scroll yourself, only a tap goes on from one to the next.
            if (!memory.isPaused) look()
            if (endsAtOnce()) memory.isOn = true
        }
        isOpen = true
    }

    /** Puts the first unread message at its place before anything has been drawn, after you came here with the button. */
    fun arrive() {
        val id = next() ?: return
        val toGo = toGo(id, hidden = 0).pixels
        if (abs(toGo) > 1) list.dispatchRawDelta(-toGo.toFloat())
    }

    /**
     * To the newest message, past all others. If it [passes] the unread ones, it's as if a tap had gone to each: the last one is
     * focused, and none are left. It only [marks] them read if the caller doesn't do that for the whole feed.
     */
    fun toNewest(passes: Boolean, marks: Boolean, jump: () -> Unit) {
        going?.job?.cancel()
        going = null
        val from = below()
        val further = beyond
        val passed = if (passes) pending.filter { it >= from } + further else emptyList()
        start()
        memory.taps = 0
        memory.focused = passed.maxOrNull()
        // One that a tap was still on its way to isn't marked yet.
        if (marks) passed.filter { it !in memory.marked }.takeIf { it.isNotEmpty() }?.let(onSeen)
        memory.marked += passed
        memory.done += passed
        memory.passed += further.takeIf { passes }.orEmpty()
        memory.isHeld = passed.isNotEmpty()
        refresh()
        if (passes) beyond = emptyList()
        this.jump = jump
        scope.launch {
            try {
                if (rows.items.isNotEmpty() && further.isEmpty()) list.animateScrollToItem(0)
                jump()
            } finally {
                this@ReadingOn.jump = null
                // After taps, only the button marks messages.
                if (passed.isEmpty()) memory.isPaused = false
            }
        }
    }

    /** You leave before the list got to its newest message, so it's there when you come back. */
    fun finishJump() {
        val jump = jump ?: return
        list.requestScrollToItem(0)
        jump()
    }

    /** Below the newest message, without moving any. */
    private fun makeRoom() {
        makesRoom = !memory.hasRoom && hasArrow
        if (!makesRoom) return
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
        memory.isHeld = false
        memory.isPaused = false
        memory.focused = null
        memory.taps = 0
        hasEnded = true
    }

    /** Follows how you scroll yourself. [slop] is how far up is on purpose, in pixels. */
    fun scrolls(slop: Float) = object : NestedScrollConnection {
        private var up = 0f

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f && source == NestedScrollSource.UserInput) {
                memory.isPaused = false
                memory.isHeld = false
                memory.focused = null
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

    // Never past the place, as it would have to come back.
    fun goOn(wanted: Float): Float {
        val step = minOf(wanted, longestStep(), if (isGuess()) Float.MAX_VALUE else toGo().toFloat())
        // At the end of the list, it doesn't get any closer.
        isStuck = step > 0 && scrollBy(-step) == 0f
        return step
    }
    while (!isStuck) {
        val start = toGo()
        if (start <= 1) return@scroll
        val end = state.value + start
        var gone = state.value
        // It goes on as fast as it was.
        state.animateTo(end, sequentialAnimation = state.velocity != 0f) {
            gone += goOn(value - gone)
            if (isStuck || (!isGuess() && abs(toGo() - (end - gone)) > 2f)) cancelAnimation()
        }
        // What the longest steps left over, slowing down.
        while (!isStuck && state.value == end && end - gone > 1 && toGo() > 1) {
            withFrameNanos {}
            gone += goOn(maxOf((end - gone) / 2, 1f))
        }
        state = state.copy(value = 0f)
    }
}

/** How far the list may move in one frame, as every message that comes into view is built in it. */
private fun LazyListState.longestStep(): Float {
    val visible = layoutInfo.visibleItemsInfo
    return if (visible.isEmpty()) Float.MAX_VALUE else ROWS_A_FRAME * visible.sumOf { it.size }.toFloat() / visible.size
}

/** How many average rows can be built in a frame, at 120 frames a second. */
private const val ROWS_A_FRAME = 2.5f

/** In heights of the screen, how far away a message is that isn't reached by scrolling all the way. */
private const val FAR = 2
