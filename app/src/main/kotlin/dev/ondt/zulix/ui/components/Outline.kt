package dev.ondt.zulix.ui.components

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A filled shape in pixels, all lines and cubic curves: each contour's start, then three points per curve. */
internal class Outline(val contours: List<Contour>, val isEvenOdd: Boolean) {
    /** Closed. [curves] is x, y of the start and then of every curve's two control points and end; a line is a curve too. */
    class Contour(val curves: FloatArray)
}

/**
 * Moves the shapes of an icon, drawn [size] pixels large, by at most about half a pixel, so its
 * flat edges and the tops, bottoms and sides of its curves lie between pixels, and its horizontal
 * and vertical strokes are a whole number of pixels thick. It's what fonts call hinting. Without
 * it, an edge that falls within a pixel is drawn as a grey row, and most do: a web icon's edges
 * are only on whole pixels at a few sizes, which phones' densities and font sizes rarely hit.
 *
 * Both directions are done apart. In each, the edges move to whole pixels, longest first, and
 * everything between two edges moves in proportion. Only the ends of curves and their control
 * points move, so slanted lines stay straight and curves smooth.
 */
internal fun fitToPixels(outlines: List<Outline>, size: Int): List<Outline> {
    val ink = Ink(outlines)
    val columns = Fit(edges(outlines, ink, isRows = false), size)
    val rows = Fit(edges(outlines, ink, isRows = true), size)
    return outlines.map { outline ->
        Outline(
            outline.contours.map { contour ->
                Outline.Contour(
                    FloatArray(contour.curves.size) { i ->
                        if (i % 2 == 0) columns.at(contour.curves[i]) else rows.at(contour.curves[i])
                    },
                )
            },
            outline.isEvenOdd,
        )
    }
}

/** A contour's [Outline.Contour.curves] as short lines, x and y of each start. */
private fun flatten(curves: FloatArray): FloatArray {
    val points = ArrayList<Float>()
    for (i in 0 until curves.size - 2 step 6) {
        for (step in 0 until STEPS) {
            val t = step / STEPS.toFloat()
            val s = 1 - t
            for (axis in 0..1) {
                points += s * s * s * curves[i + axis] + 3 * s * s * t * curves[i + 2 + axis] +
                    3 * s * t * t * curves[i + 4 + axis] + t * t * t * curves[i + 6 + axis]
            }
        }
    }
    return points.toFloatArray()
}

/** Where an icon is filled. */
private class Ink(private val outlines: List<Outline>) {
    /** Every contour as short lines. */
    private val lines = outlines.map { outline -> outline.contours.map { flatten(it.curves) } }

    fun isAt(x: Float, y: Float): Boolean = outlines.indices.any { index ->
        var winding = 0
        var crossings = 0
        for (line in lines[index]) {
            var i = 0
            while (i < line.size) {
                val next = (i + 2) % line.size
                val y0 = line[i + 1]
                val y1 = line[next + 1]
                if ((y0 <= y) != (y1 <= y) && line[i] + (y - y0) / (y1 - y0) * (line[next] - line[i]) > x) {
                    winding += if (y1 > y0) 1 else -1
                    crossings++
                }
                i += 2
            }
        }
        if (outlines[index].isEvenOdd) crossings % 2 != 0 else winding != 0
    }
}

/** A flat edge or the outermost point of a curve, at [at] across, from [from] to [to] along it. */
private class Edge(val at: Float, val from: Float, val to: Float, val inkAfter: Boolean) {
    val length get() = to - from
}

private fun edges(outlines: List<Outline>, ink: Ink, isRows: Boolean): List<Edge> {
    val across = if (isRows) 1 else 0
    val along = 1 - across
    val found = ArrayList<Edge>()

    fun add(at: Float, from: Float, to: Float) {
        val middle = (from + to) / 2
        fun isInk(offset: Float) = if (isRows) ink.isAt(middle, at + offset) else ink.isAt(at + offset, middle)
        val before = isInk(-PROBE)
        val after = isInk(PROBE)
        if (before != after) found += Edge(at, min(from, to), max(from, to), inkAfter = after)
    }

    for (contour in outlines.flatMap { it.contours }) {
        val p = contour.curves
        val last = p.size - 2
        for (i in 0 until last step 6) {
            fun at(point: Int) = p[i + 2 * point + across]
            fun on(point: Int) = p[i + 2 * point + along]
            val isFlat = (1..3).all { abs(at(it) - at(0)) < FLAT }
            if (isFlat) {
                if (abs(on(3) - on(0)) >= SHORTEST) add(at(0), on(0), on(3))
                continue
            }
            // A curve that starts level, from another that ends level: the top of a circle, say.
            val previous = if (i == 0) last - 6 else i - 6
            val into = p[previous + 4 + across]
            val isLevel = abs(at(1) - at(0)) < FLAT && abs(into - at(0)) < FLAT && abs(on(1) - on(0)) > FLAT
            val turns = (at(3) - at(0)) * (p[previous + across] - at(0)) > 0
            if (isLevel && turns) {
                val reach = min(abs(on(1) - on(0)), abs(on(0) - p[previous + 4 + along])) / 2
                add(at(0), on(0) - reach, on(0) + reach)
            }
        }
    }
    // Icons traced from a picture have the tops of their circles anywhere in a curve, or in an uneven joint.
    for (contour in outlines.flatMap { it.contours }) {
        val line = flatten(contour.curves)
        val count = line.size / 2
        fun at(point: Int) = line[2 * point.mod(count) + across]
        fun on(point: Int) = line[2 * point.mod(count) + along]
        for (top in 0 until count) {
            val sign = if (at(top) > at(top - 1)) 1 else -1
            if ((at(top) - at(top - 1)) * sign <= 0 || (at(top) - at(top + 1)) * sign < 0) continue
            fun isNear(point: Int) = (at(top) - at(point)) * sign in 0f..NEARLY_LEVEL
            val before = (1..count / 2).firstOrNull { !isNear(top - it) } ?: continue
            val after = (1..count / 2).firstOrNull { !isNear(top + it) } ?: continue
            val from = min(on(top - before + 1), on(top + after - 1))
            val to = max(on(top - before + 1), on(top + after - 1))
            val isKnown = found.any { abs(it.at - at(top)) < SAME && it.from < to && from < it.to }
            if (to - from >= SHORTEST && !isKnown) add(at(top), from, to)
        }
    }
    return found
}

/** Where everything goes in one direction. */
private class Fit(edges: List<Edge>, private val size: Int) {
    /** Edges, and where they go, in order. */
    private val from = ArrayList<Float>()
    private val to = ArrayList<Float>()

    init {
        val starts = joined(edges.filter { it.inkAfter })
        val ends = joined(edges.filterNot { it.inkAfter })
        // A stroke is an edge and the nearest one across the ink from it.
        val strokes = starts.mapNotNull { start ->
            ends.filter { it.at > start.at && it.at - start.at <= max(size * THICKEST, 2f) && it.overlaps(start) }
                .minByOrNull { it.at }
                ?.let { start to it }
        }.sortedByDescending { (start, end) -> min(start.length, end.length) }
        for ((start, end) in strokes) {
            val isStartPlaced = start.at in from
            val isEndPlaced = end.at in from
            val thickness = thickness(end.at - start.at)
            when {
                isStartPlaced && isEndPlaced -> Unit

                isStartPlaced -> place(end.at, to[from.indexOf(start.at)] + thickness)

                isEndPlaced -> place(start.at, to[from.indexOf(end.at)] - thickness)

                else -> {
                    val at = round((start.at + end.at - thickness) / 2, thickness)
                    if (place(start.at, at)) place(end.at, at + thickness)
                }
            }
        }
        for (edge in (starts + ends).sortedByDescending { it.length }) {
            if (edge.at in from) continue
            val nearest = round(edge.at, 0f)
            // The other pixel, if a stroke that's already placed is too near the nearest one.
            val other = if (nearest > edge.at) nearest - 1 else nearest + 1
            if (!place(edge.at, nearest) && abs(other - edge.at) < SECOND_BEST) place(edge.at, other)
        }
    }

    fun at(value: Float): Float {
        if (from.isEmpty()) return value
        val next = from.indexOfFirst { it >= value }
        return when (next) {
            -1 -> value + to.last() - from.last()
            0 -> value + to.first() - from.first()
            else -> to[next - 1] + (value - from[next - 1]) * (to[next] - to[next - 1]) / (from[next] - from[next - 1])
        }
    }

    /** Edges at nearly the same place as one, so they can't be pulled apart. */
    private fun joined(edges: List<Edge>): List<Edge> {
        val groups = ArrayList<MutableList<Edge>>()
        for (edge in edges.sortedBy { it.at }) {
            val group = groups.lastOrNull()?.takeIf { edge.at - it.first().at < SAME }
            if (group != null) group += edge else groups += mutableListOf(edge)
        }
        return groups.map { group ->
            val longest = group.maxBy { it.length }
            Edge(longest.at, group.minOf { it.from }, group.maxOf { it.to }, longest.inkAfter)
        }
    }

    private fun Edge.overlaps(other: Edge) = from < other.to && other.from < to

    /** Whole pixels. One about halfway takes the parity of the icon's size, so a stroke in its middle stays there. */
    private fun thickness(exact: Float): Float {
        val low = floor(exact)
        val pixels = when {
            exact - low < HALFWAY.start -> low
            exact - low > HALFWAY.endInclusive -> low + 1
            low.toInt() % 2 == size % 2 -> low
            else -> low + 1
        }
        return max(pixels, 1f)
    }

    /**
     * [value] on a whole pixel. Halfway between two, the one towards the icon's middle, so what's
     * the same on both sides of it stays so. [thickness] is of the stroke that starts at [value].
     */
    private fun round(value: Float, thickness: Float): Float {
        val low = floor(value)
        val fraction = value - low
        return when {
            fraction < 0.5f - TIE -> low
            fraction > 0.5f + TIE -> low + 1
            value + thickness / 2 < size / 2f -> ceil(value - TIE)
            else -> floor(value + TIE)
        }.roundToInt().toFloat()
    }

    /** False if that would push it over, or nearly onto, an edge already placed. */
    private fun place(value: Float, target: Float): Boolean {
        if (target < 0 || target > size || abs(target - value) > FARTHEST) return false
        val index = from.indexOfFirst { it > value }.let { if (it < 0) from.size else it }
        fun fits(other: Int): Boolean {
            val gap = abs(from[other] - value)
            val moved = if (other < index) target - to[other] else to[other] - target
            return moved >= max(gap * TIGHTEST, gap - FARTHEST) && moved <= gap + FARTHEST
        }
        if ((index > 0 && !fits(index - 1)) || (index < from.size && !fits(index))) return false
        from.add(index, value)
        to.add(index, target)
        return true
    }
}

/** In pixels: how far beside an edge to look for ink, what counts as level, and the shortest edge worth moving. */
private const val PROBE = 0.2f
private const val FLAT = 0.02f
private const val SHORTEST = 1f

/** How much a curve may fall away from its top and still belong to it, in pixels. */
private const val NEARLY_LEVEL = 0.15f

/** The lines a curve is split into. */
private const val STEPS = 6

/** Edges closer than this many pixels are one. */
private const val SAME = 0.3f

/** The thickest stroke, in icon sizes: a little over the 2 of 24 most have. */
private const val THICKEST = 0.14f
private const val TIGHTEST = 0.5f

/** The most pixels an edge moves, itself and from the next one. */
private const val FARTHEST = 1.1f

/** How far away the second nearest pixel may be. Further, the edge isn't soft enough to move it there. */
private const val SECOND_BEST = 0.8f

/** How near to halfway counts as halfway, for a position and for a thickness. */
private const val TIE = 0.06f
private val HALFWAY = 0.45f..0.55f
