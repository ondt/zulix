package dev.ondt.zulix.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.delay

/** Something that's built a little in each frame, out of sight, before it shows. */
interface BuiltAhead {
    /** Whether any of it shows. */
    val isShown: Boolean

    /** How much of a frame the next part may take, in nanoseconds. Waits for a moment when it's in nobody's way. */
    suspend fun untilFree(): Long

    /** Something in it is laid out in [Slices]. */
    fun onSliced() = Unit

    /** All of it that would show is laid out. */
    fun onBuilt()
}

/** How much of a frame building ahead takes at most. The rest is for what else is in the frame. */
internal const val BUILDING_NANOS = 4_000_000L

/** The same while someone waits for it, with nothing moving. */
internal const val HURRIED_NANOS = 6_000_000L

/**
 * Lays out the list of a view that doesn't show yet a slice at a time, as many in a frame as there's time for. All its rows
 * at once take several frames' time, which the movement to the view would stand still for. If the view shows before it's
 * done, the rest comes at once.
 */
@Stable
internal class Slices(isWhole: Boolean) {
    /** None at first: the frame that builds what's around the list has enough to do. */
    private var laidOut by mutableIntStateOf(if (isWhole) COUNT else 0)

    /** The list's, once it's there. */
    internal var remeasurement: Remeasurement? = null

    /** Whether it was asked to lay out anything yet. Before that, measuring it again does nothing. */
    internal var hasList = false

    /** Derived, for what depends only on this not to change with each slice. */
    val isWhole: Boolean by derivedStateOf { laidOut == COUNT }

    /** How much of the list's height is laid out, from 0 to 1. */
    val part: Float get() = laidOut / COUNT.toFloat()

    /** The slice that took the longest in the last frame that added any, in nanoseconds. */
    private var longestBefore = 0L

    /** Lays out more until another slice as long as the longest of late would take more than [room] nanoseconds in all. */
    fun add(room: Long, onSlice: () -> Unit) {
        val start = System.nanoTime()
        var last = start
        var longest = 0L
        do {
            laidOut++
            onSlice()
            // This one is laid out with the list then.
            if (!hasList) return
            remeasurement?.forceRemeasure()
            val now = System.nanoTime()
            longest = maxOf(longest, now - last)
            last = now
        } while (!isWhole && now + maxOf(longest, longestBefore) < start + room)
        longestBefore = longest
    }

    fun finish() {
        laidOut = COUNT
    }

    private companion object {
        /** So that each has about one message, or two rows of topics. */
        const val COUNT = 14
    }
}

/**
 * The [Slices] of a list on [ahead], all of them right away unless that's built ahead. [onSlice] is called before each new
 * one is laid out.
 */
@Composable
internal fun rememberSlices(key: Any, ahead: BuiltAhead? = LocalPlace.current, onSlice: (Slices) -> Unit = {}): Slices {
    val slices = remember(key) { Slices(isWhole = ahead?.isShown != false).also { if (!it.isWhole) ahead?.onSliced() } }
    if (ahead == null) return slices
    val current by rememberUpdatedState(onSlice)
    if (!slices.isWhole) {
        if (ahead.isShown) {
            SideEffect {
                slices.finish()
                current(slices)
            }
        }
        LaunchedEffect(slices, ahead) {
            while (!slices.isWhole) {
                val room = ahead.untilFree()
                withFrameNanos { if (!slices.isWhole) slices.add(room) { current(slices) } }
            }
        }
    } else {
        SideEffect { ahead.onBuilt() }
    }
    return slices
}

/** What the list of a [page] waits for before it shows: the page, or the screen the page is on. */
internal val BuiltAhead?.orPlace: BuiltAhead?
    @Composable get() = takeIf { it?.isShown == false } ?: LocalPlace.current

/** For a list that fills its place, at the bottom of it with [fromBottom]. */
internal fun Modifier.sliced(slices: Slices, fromBottom: Boolean = false) = this
    .then(SlicedElement(slices))
    .layout { measurable, constraints ->
        slices.hasList = true
        if (slices.part == 0f) return@layout layout(constraints.maxWidth, constraints.maxHeight) {}
        val height = (constraints.maxHeight * slices.part).toInt()
        val list = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(list.width, constraints.maxHeight) { list.place(0, if (fromBottom) constraints.maxHeight - height else 0) }
    }

/** For a list that's only as high as its rows, up to the height it may have. */
internal fun Modifier.slicedToRows(slices: Slices) = this
    .then(SlicedElement(slices))
    .layout { measurable, constraints ->
        slices.hasList = true
        if (slices.part == 0f) return@layout layout(constraints.maxWidth, 0) {}
        val list = measurable.measure(constraints.copy(minHeight = 0, maxHeight = (constraints.maxHeight * slices.part).toInt()))
        layout(list.width, list.height) { list.place(0, 0) }
    }

private data class SlicedElement(private val slices: Slices) : RemeasurementModifier {
    override fun onRemeasurementAvailable(remeasurement: Remeasurement) {
        slices.remeasurement = remeasurement
    }
}

/** Knows when nothing in it scrolls. */
internal open class Stillness : NestedScrollConnection {
    private var lastMoved = 0L

    /** For something else that moves. */
    fun onMoved() {
        lastMoved = SystemClock.uptimeMillis()
    }

    suspend fun await() {
        while (true) {
            val left = STILL_AFTER - (SystemClock.uptimeMillis() - lastMoved)
            if (left <= 0) return
            delay(left)
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        onMoved()
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        onMoved()
        return Velocity.Zero
    }

    private companion object {
        const val STILL_AFTER = 200L
    }
}
