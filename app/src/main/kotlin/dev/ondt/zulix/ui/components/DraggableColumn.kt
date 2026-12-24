package dev.ondt.zulix.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Different [rows] below each other, each with a handle to drag it by ([DraggableRowScope.dragHandle]). Only the first [movable] ones
 * change places.
 *
 * The Reorderable library's column gives a new order only once the dropped row has landed, and loses it when another drag begins
 * before that. Here [onChange] has it as soon as the row is dropped. [rows] may follow later, or skip orders in between.
 */
@Composable
fun <T : Any> DraggableColumn(
    rows: List<T>,
    onChange: (List<T>) -> Unit,
    gap: Dp,
    movable: Int = rows.size,
    content: @Composable DraggableRowScope<T>.(index: Int, row: T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onChange)
    val state = remember { DraggableRows(rows, scope) { change(it) } }
    state.show(rows)
    state.movable = movable
    state.motion = MaterialTheme.motionScheme.defaultSpatialSpec()
    state.gap = with(LocalDensity.current) { gap.roundToPx() }
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        state.order.forEachIndexed { index, row ->
            key(row) {
                val place = state.place(row)
                val height = when {
                    state.dragged == row -> 2f
                    place.isLanding -> 1f
                    else -> 0f
                }
                Box(
                    Modifier.zIndex(height)
                        .onSizeChanged { place.height = it.height }
                        .graphicsLayer { translationY = place.shift },
                ) { DraggableRowScope(state, row).content(index, row) }
            }
        }
    }
}

/** For one row of a [DraggableColumn]. */
class DraggableRowScope<T : Any> internal constructor(private val state: DraggableRows<T>, private val row: T) {
    val isDragging get() = state.dragged == row

    /** The rows as they are now, with moves that the column's caller may not have yet. */
    val order get() = state.order

    /** Moves the row without dragging it. */
    fun moveTo(index: Int) = state.move(row, index)

    fun Modifier.dragHandle(isEnabled: Boolean) = holdScroll().pointerInput(state, row, isEnabled) {
        if (!isEnabled) return@pointerInput
        try {
            detectDragGestures({ state.start(row) }, { state.drop(row) }, { state.drop(row) }) { _, by -> state.drag(row, by.y) }
        } finally {
            state.drop(row) // when it's disabled or gone
        }
    }
}

@Stable
internal class DraggableRows<T : Any>(
    private var saved: List<T>,
    private val scope: CoroutineScope,
    private val onChange: (List<T>) -> Unit,
) {
    /** The dragged row changes places in it while it moves. */
    var order by mutableStateOf(saved)
        private set
    var dragged by mutableStateOf<T?>(null)
        private set
    var movable = 0
    var gap = 0

    /** How a row glides to its place. */
    var motion: AnimationSpec<Float> = snap()

    /** What [onChange] got and [show] hasn't yet. */
    private val unsaved = mutableListOf<List<T>>()
    private val places = mutableMapOf<T, Place>()

    /** The [order] when the drag began. */
    private var before = saved

    /** Where a row is drawn: [shift] below its place in the column. */
    class Place {
        var height = 0
        var shift by mutableFloatStateOf(0f)
        var isLanding by mutableStateOf(false)
        var glide: Job? = null
    }

    fun place(row: T) = places.getOrPut(row) { Place() }

    /** Takes over [rows], unless they're an order that came from here, which [order] has already or has gone past. */
    fun show(rows: List<T>) {
        if (rows == saved) return
        saved = rows
        val sent = unsaved.indexOf(rows)
        if (sent >= 0) {
            unsaved.subList(0, sent + 1).clear()
            return
        }
        unsaved.clear()
        order = rows
        before = rows
        places.keys.retainAll(rows.toSet())
        if (dragged !in rows) dragged = null
    }

    fun start(row: T) {
        if (dragged != null) return
        dragged = row
        before = order
        place(row).glide?.cancel()
    }

    fun drag(row: T, by: Float) {
        if (dragged != row) return
        val place = place(row)
        place.shift += by
        // It changes places with a row once its edge is past that one's middle.
        while (true) {
            val index = order.indexOf(row)
            val isDown = place.shift > 0
            val to = if (isDown) index + 1 else index - 1
            if (index !in 0..<movable || to !in 0..<movable) return
            val other = place(order[to])
            val distance = if (isDown) place.shift else -place.shift
            if (distance <= gap + other.height / 2f) return
            order = order.moved(index, to)
            val sign = if (isDown) 1 else -1
            place.shift -= sign * (other.height + gap)
            other.glide(from = other.shift + sign * (place.height + gap))
        }
    }

    fun drop(row: T) {
        if (dragged != row) return
        dragged = null
        place(row).glide(isLanding = true)
        if (order != before) send()
    }

    fun move(row: T, index: Int) {
        order = order.moved(order.indexOf(row), index)
        send()
    }

    private fun send() {
        if (order == saved) unsaved.clear() else unsaved += order
        onChange(order)
    }

    private fun Place.glide(from: Float = shift, isLanding: Boolean = false) {
        glide?.cancel()
        shift = from
        this.isLanding = isLanding
        glide = scope.launch {
            animate(from, 0f, animationSpec = motion) { value, _ -> shift = value }
            this@glide.isLanding = false
        }
    }
}

private fun <T> List<T>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

/**
 * Goes before the modifier that makes something draggable inside a list that scrolls, and keeps the list still until the finger
 * is up. Without it the list scrolls at once by all the way the finger has gone: Compose's drag detector doesn't consume events
 * in which the finger rests, and a list takes over a drag whose events nobody consumes.
 */
fun Modifier.holdScroll() = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var isDragging = false
        do {
            val changes = awaitPointerEvent().changes
            // The modifier after this one gets each event first, and consumes it once it drags.
            if (changes.any { it.isConsumed }) isDragging = true
            if (isDragging) changes.forEach { it.consume() }
        } while (changes.any { it.pressed })
    }
}
