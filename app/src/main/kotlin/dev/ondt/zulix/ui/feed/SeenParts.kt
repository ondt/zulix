package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * Which parts of unread messages have been on the screen. A message taller than the screen is seen once its parts, in any
 * order, make up all of it.
 */
internal class SeenParts {
    /** By message ID. Those looked at longest ago go first, as only what's partly in view matters for long. */
    private val messages = object : LinkedHashMap<Long, Parts>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Long, Parts>) = size > MOST
    }

    /**
     * Adds what shows now of the message with [id], [from] to [to] in pixels below its top, and returns whether all of its
     * [height] has been seen. What heights depend on, such as the width and the font, is in [layout].
     */
    fun add(id: Long, height: Int, layout: String, from: Int, to: Int): Boolean {
        if (to <= from) return false
        val parts = messages.getOrPut(id) { Parts(height, layout, emptyList()) }
        parts.fit(height, layout, isTopHidden = from > 0)
        parts.add(from.coerceAtLeast(0), to.coerceAtMost(height))
        return parts.isWhole
    }

    /**
     * Where the first part begins that hasn't been seen of the message with [id], from [from] on, in pixels below its top, or
     * null if all of that has been. It's [height] tall now, so what it has grown by counts as not seen.
     */
    fun firstUnseen(id: Long, from: Int, height: Int): Int? {
        val next = messages[id]?.seen.orEmpty().firstOrNull { it.first <= from && from < it.last }?.last ?: from
        return next.takeIf { it < height }
    }

    fun forget(id: Long) {
        messages.remove(id)
    }

    private class Parts(var height: Int, var layout: String, var seen: List<IntRange>) {
        /** The end of a range is the first pixel after it here. */
        val isWhole get() = seen.singleOrNull()?.let { it.first <= 0 && it.last >= height } == true

        fun add(from: Int, to: Int) {
            if (seen.any { from >= it.first && to <= it.last }) return
            seen = joined(seen + listOf(from..to))
        }

        /** Takes over another height. What the message grew by counts as not seen. */
        fun fit(newHeight: Int, newLayout: String, isTopHidden: Boolean) {
            if (newHeight == height && newLayout == layout) return
            val old = height
            val moved = if (newLayout != layout) {
                // All of it was laid out anew, so what was seen is about as far along as before.
                seen.map { scaledUp(it.first, newHeight, old)..scaledDown(it.last, newHeight, old) }
            } else {
                // Where it grew isn't known. Its top stays in place on the screen, or its end if the top is out of view, and so
                // does what was seen next to that.
                seen.map { if (isTopHidden && it.first > 0 && it.last == old) it.first + newHeight - old..newHeight else it }
            }
            seen = joined(moved.map { it.first.coerceAtLeast(0)..it.last.coerceAtMost(newHeight) }.filter { it.last > it.first })
            height = newHeight
            layout = newLayout
        }

        private fun scaledDown(place: Int, to: Int, from: Int) = (place.toLong() * to / from).toInt()

        private fun scaledUp(place: Int, to: Int, from: Int) = ((place.toLong() * to + from - 1) / from).toInt()

        private fun joined(ranges: List<IntRange>): List<IntRange> {
            val joined = ArrayList<IntRange>(ranges.size)
            for (range in ranges.sortedBy { it.first }) {
                val last = joined.lastOrNull()
                if (last != null && range.first <= last.last) {
                    joined[joined.lastIndex] = last.first..maxOf(last.last, range.last)
                } else {
                    joined += range
                }
            }
            return joined
        }
    }

    companion object {
        /** Messages. More than fit on a screen, and few enough to save. */
        private const val MOST = 50

        /** Each message as its ID, height and layout, then where its ranges start and end. */
        val Saver: Saver<SeenParts, Any> = listSaver(
            save = { all ->
                all.messages.map { (id, parts) ->
                    arrayListOf<Any>(id, parts.height, parts.layout).apply { parts.seen.forEach { addAll(listOf(it.first, it.last)) } }
                }
            },
            restore = { saved ->
                SeenParts().apply {
                    for (values in saved) {
                        val seen = values.drop(3).chunked(2) { (from, to) -> from as Int..to as Int }
                        messages[values[0] as Long] = Parts(values[1] as Int, values[2] as String, seen)
                    }
                }
            },
        )
    }
}
