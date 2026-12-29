package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Lch
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.radians
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * A cut through all colors of sRGB, where one value of OKLCH is the same everywhere: the slider's. The other two are linear in the area, in
 * a scale that only depends on its size. So the shape of what sRGB has there grows, shrinks and moves with the slider, down to a point.
 * Points have the two values as coordinates, and [fit] turns them into pixels.
 */
internal sealed class ColorCut {
    /** The slider's value goes from 0 to this. */
    abstract val most: Float

    abstract fun value(color: PickedColor): Float

    protected abstract fun fit(size: Size): Fit

    /** Fills an area of this [size], but keeps [side] free on the left and right. */
    fun fit(size: Size, side: Float): Fit {
        val fit = fit(Size(size.width - 2 * side, size.height))
        return Fit(fit.scaleX, fit.scaleY, fit.start + Offset(side, 0f))
    }

    abstract fun point(color: Lch): Offset

    /** The color at a [point]. Without chroma it has no hue, and gets [hue]. */
    abstract fun color(point: Offset, value: Float, hue: Float): Lch

    abstract fun gradient(value: Float, fit: Fit): OklabGradient

    /** The closed lines around what sRGB has, beginning with a point for each [step] of 360, see [Edge]. */
    abstract fun lines(value: Float, step: Int = 1): List<Line>

    /** How different a color is from the one that the cut has at its [point]. */
    abstract fun distance(color: Lch, value: Float): Float

    /** After this much across, it begins again. */
    open val turn: Float? = null

    /** The [lines] at evenly spaced values, for the colors of the slider's track. */
    val stops: List<List<Line>> by lazy { List(TRACK_STOPS) { lines(most * it / (TRACK_STOPS - 1), step = 5) } }

    fun isInSrgb(point: Offset, value: Float): Boolean {
        val color = color(point, value, 0f)
        val isInTurn = turn.let { it == null || point.x in 0f..it }
        return isInTurn && color.chroma >= 0f && color.lightness in 0f..1f && Oklch.isInSrgb(color)
    }

    /** The point itself if sRGB has it, or the one that's nearest to it in the area, also [around] its sides if the cut has a [turn]. */
    fun nearest(point: Offset, value: Float, lines: List<Line>, fit: Fit, around: Boolean): Offset {
        if (isInSrgb(point, value)) return point
        val search = Search(point, fit)
        lines.forEach { search.along(it, 0f) }
        if (around) {
            turn?.let { turn ->
                lines.forEach {
                    search.along(it, turn)
                    search.along(it, -turn)
                }
            }
        }
        return search.nearest
    }
}

/** A closed one through points, as x and y in turns. */
internal class Line(val points: FloatArray)

private class Search(private val point: Offset, private val fit: Fit) {
    private var least = Float.MAX_VALUE
    var nearest = point
        private set

    /** Looks at the [line] as if it were [aside] of its place. */
    fun along(line: Line, aside: Float) {
        val points = line.points
        // In pixels, from the point.
        var fromX = (points[points.size - 2] + aside - point.x) * fit.scaleX
        var fromY = (points[points.size - 1] - point.y) * fit.scaleY
        for (index in points.indices step 2) {
            val toX = (points[index] + aside - point.x) * fit.scaleX
            val toY = (points[index + 1] - point.y) * fit.scaleY
            val wayX = toX - fromX
            val wayY = toY - fromY
            val length = wayX * wayX + wayY * wayY
            val part = if (length > 0f) (-(fromX * wayX + fromY * wayY) / length).coerceIn(0f, 1f) else 1f
            val x = fromX + wayX * part
            val y = fromY + wayY * part
            val distance = x * x + y * y
            if (distance < least) {
                least = distance
                nearest = if (part == 1f) {
                    // Exact at corners.
                    Offset(points[index], points[index + 1])
                } else {
                    Offset(point.x + x / fit.scaleX - aside, point.y + y / fit.scaleY)
                }
            }
            fromX = toX
            fromY = toY
        }
    }
}

/** From the coordinates of a cut to pixels. */
internal class Fit(val scaleX: Float, val scaleY: Float, val start: Offset) {
    fun place(point: Offset) = Offset(start.x + point.x * scaleX, start.y + point.y * scaleY)

    fun point(place: Offset) = Offset((place.x - start.x) / scaleX, (place.y - start.y) / scaleY)
}

/** Constant lightness: green to red across and blue to yellow up, both in the same scale, so that equal ways look equally different. */
internal data object LightnessCut : ColorCut() {
    override val most = 1f

    override fun value(color: PickedColor) = color.lightness

    override fun fit(size: Size): Fit {
        val scale = min(size.width / (REDDEST - GREENEST), size.height / (YELLOWEST - BLUEST))
        val gray = Offset(size.width - scale * (REDDEST + GREENEST), size.height + scale * (YELLOWEST + BLUEST)) / 2f
        return Fit(scale, -scale, gray)
    }

    override fun point(color: Lch) = Offset(color.chroma * cos(color.hue.radians), color.chroma * sin(color.hue.radians))

    override fun color(point: Offset, value: Float, hue: Float): Lch {
        val lab = Lab(value, point.x, point.y)
        return Lch(value, lab.chroma, if (lab.chroma < GRAY) hue else lab.hue)
    }

    override fun gradient(value: Float, fit: Fit): OklabGradient {
        val first = fit.point(Offset.Zero)
        return OklabGradient.Flat(Lab(value, first.x, first.y), Lab(0f, 1 / fit.scaleX, 0f), Lab(0f, 0f, 1 / fit.scaleY))
    }

    override fun lines(value: Float, step: Int): List<Line> {
        val edge = Edge(step) {
            val color = Lch(value, Oklch.maxChroma(value, it), it)
            Knot(it, point(color), Oklch.limitAt(color))
        }
        for (degree in 0 until 360 step step) edge.add(degree.toFloat(), (degree + step).toFloat())
        return listOf(edge.points.line())
    }

    override fun distance(color: Lch, value: Float) = abs(color.lightness - value)

    /** The furthest that sRGB goes at any lightness. */
    private const val GREENEST = -0.2339f
    private const val REDDEST = 0.2763f
    private const val BLUEST = -0.3116f
    private const val YELLOWEST = 0.1986f
}

/**
 * Constant hue: black to white across and chroma up, both in the same scale. That's three times as wide as it's high, so upright it would be
 * smaller.
 */
internal data object HueCut : ColorCut() {
    override val most = MAX_HUE

    override fun value(color: PickedColor) = color.hue

    override fun fit(size: Size): Fit {
        val scale = min(size.width, size.height / Oklch.MOST_CHROMA)
        return Fit(scale, -scale, Offset(size.width - scale, size.height + scale * Oklch.MOST_CHROMA) / 2f)
    }

    override fun point(color: Lch) = Offset(color.lightness, color.chroma)

    override fun color(point: Offset, value: Float, hue: Float) = Lch(point.x, point.y, value)

    override fun gradient(value: Float, fit: Fit): OklabGradient {
        val first = fit.point(Offset.Zero)
        val a = cos(value.radians)
        val b = sin(value.radians)
        return OklabGradient.Flat(
            Lab(first.x, first.y * a, first.y * b),
            Lab(1 / fit.scaleX, 0f, 0f),
            Lab(0f, a / fit.scaleY, b / fit.scaleY),
        )
    }

    override fun lines(value: Float, step: Int): List<Line> {
        val edge = Edge(step) {
            val chroma = Oklch.maxChroma(it, value)
            Knot(it, Offset(it, chroma), Oklch.limitAt(Lch(it, chroma, value)))
        }
        val steps = 180 / step
        for (index in 0 until steps) edge.add(index / steps.toFloat(), (index + 1) / steps.toFloat())
        edge.points.add(Offset(1f, 0f))
        return listOf(edge.points.line())
    }

    override fun distance(color: Lch, value: Float) = 2 * color.chroma * abs(sin((color.hue - value).radians / 2))
}

/**
 * Constant chroma: every hue across and black to white up. An angle and a lightness have no scale in common, so each has its own. The more
 * chroma, the fewer hues and lightnesses sRGB has with it: the shape becomes islands, and at last a point in magenta.
 */
internal data object ChromaCut : ColorCut() {
    override val most = Oklch.MOST_CHROMA

    override val turn = 360f

    override fun value(color: PickedColor) = color.chroma.coerceAtMost(most)

    override fun fit(size: Size) = Fit(size.width / 360, -size.height, Offset(0f, size.height))

    override fun point(color: Lch) = Offset(color.hue, color.lightness)

    override fun color(point: Offset, value: Float, hue: Float) = Lch(point.y, value, point.x.coerceIn(0f, MAX_HUE))

    override fun gradient(value: Float, fit: Fit): OklabGradient {
        val first = fit.point(Offset.Zero)
        return OklabGradient.Hues(value, first.x, 1 / fit.scaleX, first.y, 1 / fit.scaleY)
    }

    override fun lines(value: Float, step: Int): List<Line> {
        if (value <= 0f) return listOf(Line(floatArrayOf(0f, 0f, 360f, 0f, 360f, 1f, 0f, 1f)))
        // Magenta alone.
        if (value >= most) return listOf(Oklch.corners.maxBy { it.chroma }.let { Line(floatArrayOf(it.hue, it.lightness)) })
        val lines = mutableListOf<Line>()
        var darkest = side(value, step, 0f)
        var lightest = side(value, step, 1f)

        fun end() {
            darkest.end()
            lightest.end()
            lines += darkest.points.line(lightest.points)
            darkest = side(value, step, 0f)
            lightest = side(value, step, 1f)
        }
        // Only the hues that have this much chroma, and between them and the others the ones where that ends.
        val columns = columns.filter { it.isCorner || it.hue.toInt() % step == 0 }
        for (index in 0 until columns.lastIndex) {
            val from = columns[index]
            val to = columns[index + 1]
            val begins = from.chroma >= value
            val goesOn = to.chroma >= value
            if (!begins && !goesOn) continue
            val start = if (begins) from.hue else tip(to.hue, from.hue, value)
            val end = if (goesOn) to.hue else tip(from.hue, to.hue, value)
            darkest.add(start, end)
            lightest.add(start, end)
            if (!goesOn || index == columns.lastIndex - 1) end()
        }
        return lines
    }

    /** The darkest colors if it goes [towards] 0, the lightest if it's 1. */
    private fun side(value: Float, step: Int, towards: Float) = Edge(step, 1 / 360f) {
        val lightness = lightness(it, value, towards)
        Knot(it, Offset(it, lightness), Oklch.limitAt(Lch(lightness, value, it)))
    }

    /** The last hue on the way [from] one that has this much chroma. */
    private fun tip(from: Float, to: Float, chroma: Float): Float {
        var inside = from
        var outside = to
        repeat(TIP_STEPS) {
            val middle = (inside + outside) / 2
            if (Oklch.cusp(middle).second >= chroma) inside = middle else outside = middle
        }
        return inside
    }

    private fun lightness(hue: Float, chroma: Float, towards: Float): Float {
        val column = columns[hue.toInt().coerceAtMost(359) + cornersBefore[hue.toInt().coerceAtMost(359)]]
        // Nearly always inside too, and much quicker.
        val inside = column.lightness.takeIf { Oklch.isInSrgb(Lch(it, chroma, hue)) } ?: Oklch.cusp(hue).first
        return Oklch.lastLightness(inside, towards, chroma, hue)
    }

    override fun distance(color: Lch, value: Float) = abs(color.chroma - value)

    /** Halves a degree often enough for a thousandth of it. */
    private const val TIP_STEPS = 10

    /** A hue with the lightness and chroma of its strongest color. */
    private class Column(val hue: Float, val lightness: Float, val chroma: Float, val isCorner: Boolean)

    /** Every degree, and red, yellow, green, cyan, blue and magenta exactly, as islands end there. */
    private val columns: List<Column> by lazy {
        val even = List(361) { degree ->
            val (lightness, chroma) = Oklch.cusp(degree % 360f)
            Column(degree.toFloat(), lightness, chroma, false)
        }
        val corners = Oklch.corners.map { Column(it.hue, it.lightness, it.chroma, true) }
        (even + corners).sortedBy { it.hue }
    }

    /** How many of the corners are before each degree, to find it in [columns]. */
    private val cornersBefore by lazy { IntArray(360) { degree -> Oklch.corners.count { it.hue < degree } } }
}

/** 360 would be 0 again, at the other end. */
internal const val MAX_HUE = 359.99f

/** A [point] on the edge of a shape, [at] a hue or a lightness, and which [limit] of sRGB it's on. */
private class Knot(val at: Float, val point: Offset, val limit: Int)

/**
 * One side of a shape, with a [knot] for each hue or lightness. Where the limit of sRGB turns into another one there's a corner, and near
 * blue it bends a lot within a degree, so it takes more points there.
 */
private class Edge(step: Int, private val across: Float = 1f, private val knot: (Float) -> Knot) {
    val points = PointList()
    private val least = STRAIGHT * step

    private var last: Knot? = null

    /** All but the last point. */
    fun add(from: Float, to: Float) {
        val first = last?.takeIf { it.at == from } ?: knot(from)
        val end = knot(to)
        points.add(first.point)
        between(first, end, DEEPEST)
        last = end
    }

    /** Adds it. */
    fun end() {
        last?.let { points.add(it.point) }
    }

    private fun between(first: Knot, end: Knot, depth: Int) {
        if (depth == 0) return
        val middle = knot((first.at + end.at) / 2)
        val way = end.point - first.point
        val part = middle.point - first.point
        val length = hypot(way.x * across, way.y)
        val beside = if (length > 0f) abs(way.x * part.y - way.y * part.x) * across / length else hypot(part.x * across, part.y)
        if (first.limit == end.limit && beside < least) return
        between(first, middle, depth - 1)
        points.add(middle.point)
        between(middle, end, depth - 1)
    }

    private companion object {
        /** How far the line may be beside the edge, far less than a pixel. */
        const val STRAIGHT = 0.0001f
        const val DEEPEST = 10
    }
}

private class PointList {
    private var points = FloatArray(1024)
    private var size = 0

    fun add(point: Offset) {
        if (size == points.size) points = points.copyOf(size * 2)
        points[size++] = point.x
        points[size++] = point.y
    }

    /** Closed, by going back along [back] if there is one. */
    fun line(back: PointList? = null): Line {
        if (back != null) for (index in back.size - 2 downTo 0 step 2) add(Offset(back.points[index], back.points[index + 1]))
        return Line(points.copyOf(size))
    }
}

/** As far as from one side to the other with arrow keys. */
private const val STEPS = 50

/** What an area shows at one value of its slider: the shape, its colors and the dots on it. */
internal class CutPlan(private val cut: ColorCut, val value: Float, val size: Size, side: Float) {
    val fit = cut.fit(size, side)
    val gradient = cut.gradient(value, fit)
    private val lines = cut.lines(value)
    val dots by lazy(LazyThreadSafetyMode.NONE) { cut.dots(value, fit) }

    val path by lazy(LazyThreadSafetyMode.NONE) {
        Path().apply {
            lines.forEach { line ->
                for (index in line.points.indices step 2) {
                    val place = fit.place(Offset(line.points[index], line.points[index + 1]))
                    if (index == 0) moveTo(place.x, place.y) else lineTo(place.x, place.y)
                }
                close()
            }
        }
    }

    fun place(color: PickedColor) = fit.place(cut.point(color.place))

    /** The color at a place, or the nearest one that's seen from there. */
    fun pick(color: PickedColor, at: Offset) {
        val point = fit.point(at)
        // Never around the sides, or the handle would jump from the finger to the other one.
        val inTurn = cut.turn?.let { Offset(point.x.coerceIn(0f, it), point.y) } ?: point
        color.moveTo(cut.color(cut.nearest(inTurn, value, lines, fit, around = false), value, color.hue))
    }

    /** After the slider moved: what was picked in the area, or the nearest that's still there. */
    fun follow(color: PickedColor) {
        val nearest = cut.nearest(cut.point(color.wanted), value, lines, fit, around = true)
        color.follow(cut.color(nearest, value, color.wanted.hue))
    }
}

/**
 * A cut at the [color]'s place, and the last [CutPlan] of it, as working that out takes longer than drawing it. Left and right of the shape
 * [side] pixels of the area stay free.
 */
internal class CutField(val cut: ColorCut, val color: PickedColor, private val side: Float) {
    /** Of the area, in pixels. */
    var size by mutableStateOf(Size.Zero)
    private var kept: CutPlan? = null
    private var track = emptyList<Int>()
    private var trackOf: Lch? = null
    private var trackSize = Size.Zero

    val plan: CutPlan get() = plan(cut.value(color))

    private fun plan(value: Float): CutPlan =
        kept?.takeIf { it.value == value && it.size == size } ?: CutPlan(cut, value, size, side).also { kept = it }

    /**
     * To a [point] of the cut, for steps in a direction. If the nearest that sRGB has there isn't on the way, it goes on until sRGB begins
     * again, also around the hues, or an island would have no way out.
     */
    fun step(point: Offset) {
        val plan = plan
        val from = cut.point(color.place)
        val way = point - from
        plan.pick(color, plan.fit.place(point))
        val done = cut.point(color.place) - from
        if (done.x * way.x + done.y * way.y > way.getDistanceSquared() / 2) return
        val next = (2..STEPS).firstNotNullOfOrNull { count ->
            val there = from + way * count.toFloat()
            (cut.turn?.let { Offset(there.x.mod(it), there.y) } ?: there).takeIf { cut.isInSrgb(it, plan.value) }
        } ?: return
        plan.pick(color, plan.fit.place(next))
    }

    /** Moves the cut itself, to a [part] of the slider's way. */
    fun slide(part: Float) = plan(cut.most * part).follow(color)

    /** What [slide] gives, as an RGB color, for each of [ColorCut.stops]. */
    fun track(): List<Int> {
        val wanted = color.wanted
        if (trackOf !== wanted || trackSize != size) {
            val fit = cut.fit(size, side)
            track = cut.stops.mapIndexed { index, lines ->
                val value = cut.most * index / (TRACK_STOPS - 1)
                cut.color(cut.nearest(cut.point(wanted), value, lines, fit, around = true), value, wanted.hue).argb
            }
            trackOf = wanted
            trackSize = size
        }
        return track
    }
}

/** One of the web app's colors, with its place in OKLab. */
private class StandardColor(val color: Color) {
    val place = Oklch.lab(color).lch
}

private val StandardColors by lazy { ChannelPalette.flatten().mapNotNull(::hexColor).map(::StandardColor) }

/** The mark of a [StandardColor]. How large it is, from 0 to 1 with the smallest at [LEAST_DOT], tells how near the cut is to that color. */
internal class Dot(val color: Color, val place: Offset, val strength: Float)

private fun ColorCut.dotStrength(standard: StandardColor, value: Float): Float {
    // A gray has no hue to stand at.
    if (this == ChromaCut && standard.place.chroma < GRAY) return 0f
    return (2 - 2 * distance(standard.place, value) / DOT_REACH).coerceAtMost(1f)
}

private fun ColorCut.dots(value: Float, fit: Fit): List<Dot> = StandardColors.mapNotNull { standard ->
    val strength = dotStrength(standard, value)
    if (strength > GONE_DOT) Dot(standard.color, fit.place(point(standard.place)), strength) else null
}

/** Whether the cut at the [color]'s place has any. */
internal fun ColorCut.hasDots(color: PickedColor): Boolean {
    val value = value(color)
    return StandardColors.any { dotStrength(it, value) > GONE_DOT }
}

/** How far in OKLab a dot's color may be from the cut. From half of it on, the dot gets smaller, and fades quickly at the end. */
private const val DOT_REACH = 0.1f
internal const val LEAST_DOT = 0.4f
internal const val GONE_DOT = 0.3f
