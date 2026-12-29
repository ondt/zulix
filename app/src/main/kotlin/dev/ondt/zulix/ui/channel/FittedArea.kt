package dev.ondt.zulix.ui.channel

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Lch
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.SrgbLimits
import dev.ondt.zulix.ui.theme.radians
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** An area whose shape always fills the room, whatever the slider's value. In a [ColorCut] the scale is always the same instead. */
internal enum class FittedKind : AreaKind {
    LIGHTNESS {
        override fun value(color: PickedColor) = shapeLightness(color.lightness)

        override fun plan(value: Float, room: Room) = FittedLightness(value, room)
    },

    /** One of grays would leave nothing to choose. It's pale then, and what's picked there too. */
    SATURATION {
        override fun value(color: PickedColor) = color.strength.coerceAtLeast(PALEST)

        override fun plan(value: Float, room: Room) = StrengthField(value, room)
    },
    HUE {
        override fun value(color: PickedColor) = color.hue

        override fun plan(value: Float, room: Room) = FittedHue(value, room)
    }, ;

    abstract fun value(color: PickedColor): Float

    abstract fun plan(value: Float, room: Room): FittedPlan
}

/** The [size] of an area, of which [side] stays free on the left and right, in pixels, of which a dp has [density]. */
internal class Room(val size: Size, val side: Float, val density: Float) {
    val width get() = size.width - 2 * side
}

internal class FittedArea(private val kind: FittedKind, color: PickedColor, private val side: Float, private val density: Float) :
    ColorArea<FittedPlan>(color) {
    override val value get() = kind.value(color)
    override val isHandleHeld = false

    override fun newPlan(value: Float) = kind.plan(value, Room(size, side, density))
}

internal abstract class FittedPlan : AreaPlan {
    /** What the area shows that comes nearest to a color, or null if it has no place there. */
    protected abstract fun shown(lab: Lab): Lab?

    /** Where that is. */
    protected abstract fun place(shown: Lab): Offset

    final override val dots: List<Dot> by lazy(LazyThreadSafetyMode.NONE) {
        standardDots({ standard -> shown(standard.lab)?.differenceTo(standard.lab) }, { place(shown(it.lab) ?: it.lab) })
    }
}

/**
 * All that sRGB has of one lightness, in its real shape: the hue goes around the gray, and further out is stronger. Equal ways look equally
 * different there.
 */
private class FittedLightness(private val lightness: Float, room: Room) : FittedPlan() {
    private val outline: RoundOutline
    override val path get() = outline.path
    override val gradient: OklabGradient

    init {
        // Green to red across, blue to yellow up.
        val points = List(LIGHTNESS_POINTS) {
            val hue = it * 360f / LIGHTNESS_POINTS
            val chroma = SrgbLimits.max(lightness, hue)
            Offset(chroma * cos(hue.radians), -chroma * sin(hue.radians))
        }
        outline = RoundOutline(points, room, keepsRatio = true)
        val start = outline.fit.point(Offset.Zero)
        val step = 1 / outline.fit.scaleX
        gradient = OklabGradient.Flat(Lab(lightness, start.x, -start.y), Lab(0f, step, 0f), Lab(0f, 0f, -step), isLimited = true)
    }

    override fun shown(lab: Lab) = shownAt(lightness, lab)

    override fun place(shown: Lab) = outline.place(Offset(shown.a, -shown.b))

    override fun place(color: PickedColor) =
        outline.place(Offset(color.chroma * cos(color.hue.radians), -color.chroma * sin(color.hue.radians)))

    /** A color that's darker or lighter than the shape keeps its own lightness. */
    override fun pick(color: PickedColor, at: Offset) {
        val lab = outline.fit.point(at).let { Lab(color.lightness, it.x, -it.y) }
        color.moveInside(lab.lch)
    }
}

/** The lightness whose shape [FittedKind.LIGHTNESS] shows: towards black and white it shrinks to a point. */
private fun shapeLightness(lightness: Float) = lightness.coerceIn(DARKEST_SHAPE, LIGHTEST_SHAPE)

/** What [FittedLightness] shows at a [lightness] that comes nearest to another color. */
private fun shownAt(lightness: Float, lab: Lab): Lab {
    val most = SrgbLimits.max(lightness, lab.hue)
    val part = if (lab.chroma > most) most / lab.chroma else 1f
    return Lab(lightness, lab.a * part, lab.b * part)
}

/** Whether [FittedKind.LIGHTNESS] has any dots at a [lightness]. */
internal fun hasDots(lightness: Float): Boolean {
    val shape = shapeLightness(lightness)
    return standardDots({ it.lab.differenceTo(shownAt(shape, it.lab)) }, { Offset.Zero }).isNotEmpty()
}

/** Hue from left to right and light to dark from top to bottom, all in one [strength], see [fieldChroma]. */
private class StrengthField(private val strength: Float, private val room: Room) : FittedPlan() {
    private val perPixel = 360 / room.width
    private val down = (FIELD_LOWEST - FIELD_HIGHEST) / room.size.height
    override val gradient = OklabGradient.EvenHues(-room.side * perPixel, perPixel, FIELD_HIGHEST, down, strength)
    override val path = Path().apply {
        addRoundRect(RoundRect(room.side, 0f, room.side + room.width, room.size.height, CornerRadius(FIELD_CORNER * room.density)))
    }

    private fun place(hue: Float, lightness: Float) = Offset(room.side + hue / perPixel, (lightness - FIELD_HIGHEST) / down)

    override fun place(color: PickedColor) = place(color.hue, color.lightness.coerceIn(FIELD_LOWEST, FIELD_HIGHEST))

    override fun pick(color: PickedColor, at: Offset) = color.moveInField(
        (FIELD_HIGHEST + at.y * down).coerceIn(FIELD_LOWEST, FIELD_HIGHEST),
        ((at.x - room.side) * perPixel).coerceIn(0f, MAX_HUE),
        strength,
    )

    // The strength isn't a place here. So every dot counts as exact, whatever the slider's value.
    override fun shown(lab: Lab) = lab.takeIf { it.chroma >= NEARLY_GRAY }

    override fun place(shown: Lab) = place(shown.hue, shown.lightness)
}

/**
 * All that sRGB has of one [hue], from white down to [LOWEST]: grays at the left, the strongest at the tip. It's stretched to the whole area.
 */
private class FittedHue(private val hue: Float, room: Room) : FittedPlan() {
    // Chroma to the right, lightness up.
    private val outline = RoundOutline(
        List(HUE_POINTS) {
            val lightness = LOWEST + it / (HUE_POINTS - 1f) * (1 - LOWEST)
            Offset(SrgbLimits.max(lightness, hue), -lightness)
        } + Offset(0f, -LOWEST),
        room,
        keepsRatio = false,
    )
    private val fit get() = outline.fit
    override val path get() = outline.path
    override val gradient = fit.point(Offset.Zero).let { start ->
        OklabGradient.Flat(
            Lab(-start.y, start.x * cos(hue.radians), start.x * sin(hue.radians)),
            Lab(0f, cos(hue.radians) / fit.scaleX, sin(hue.radians) / fit.scaleX),
            Lab(-1 / fit.scaleY, 0f, 0f),
            isLimited = true,
        )
    }

    override fun place(color: PickedColor) = outline.place(Offset(color.chroma, -color.lightness.coerceAtLeast(LOWEST)))

    override fun pick(color: PickedColor, at: Offset) =
        fit.point(at).let { color.moveInside(Lch((-it.y).coerceIn(LOWEST, 1f), it.x, color.hue)) }

    override fun shown(lab: Lab): Lab {
        val chroma = min(lab.chroma, SrgbLimits.max(lab.lightness, hue))
        return Lab(lab.lightness, chroma * cos(hue.radians), chroma * sin(hue.radians))
    }

    override fun place(shown: Lab) = outline.place(Offset(shown.chroma, -shown.lightness))
}

/**
 * The closed line through [points], fitted into the [room] with evenly round corners. [fit] says where a point of the same coordinates is
 * then.
 */
private class RoundOutline(points: List<Offset>, room: Room, keepsRatio: Boolean) {
    private val line: List<Offset>
    val path = Path()
    val fit: Fit

    init {
        val first = fitted(points, room, keepsRatio)
        val even = evenlySpaced(points.map(first::place), OUTLINE_POINTS)
        val length = even.indices.sumOf { (even[(it + 1) % even.size] - even[it]).getDistance().toDouble() }.toFloat()
        var round = even
        // The average of what's around each point, twice, leaves straight parts straight and bends corners.
        repeat(2) { round = averaged(round, (SHAPE_CORNER * room.density / length * even.size).toInt()) }
        val second = fitted(round, room, keepsRatio)
        line = round.map(second::place)
        line.forEachIndexed { index, point -> if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y) }
        path.close()
        fit = Fit(first.scaleX * second.scaleX, first.scaleY * second.scaleY, second.place(first.start))
    }

    /** The colors in the corners that the round line cuts off are on that line, or their handle would be beside the field. */
    fun place(point: Offset): Offset {
        val place = fit.place(point)
        val (isInside, nearest) = beside(place)
        return if (isInside) place else nearest
    }

    /** Whether a [place] in pixels is inside, and the nearest one on the line. */
    private fun beside(place: Offset): Pair<Boolean, Offset> {
        var isInside = false
        var nearest = place
        var least = Float.MAX_VALUE
        for (index in line.indices) {
            val from = line[index]
            val to = line[(index + 1) % line.size]
            if (from.y > place.y != to.y > place.y && place.x < from.x + (place.y - from.y) / (to.y - from.y) * (to.x - from.x)) {
                isInside = !isInside
            }
            val way = to - from
            val part =
                ((place - from).let { it.x * way.x + it.y * way.y } / way.getDistanceSquared().coerceAtLeast(0.001f)).coerceIn(0f, 1f)
            val on = from + way * part
            val distance = (place - on).getDistanceSquared()
            if (distance < least) {
                least = distance
                nearest = on
            }
        }
        return isInside to nearest
    }
}

/** So that [points] fill the [room], in its middle. */
private fun fitted(points: List<Offset>, room: Room, keepsRatio: Boolean): Fit {
    val left = points.minOf { it.x }
    val top = points.minOf { it.y }
    val width = points.maxOf { it.x } - left
    val height = points.maxOf { it.y } - top
    val x = room.width / width
    val y = room.size.height / height
    val scaleX = if (keepsRatio) min(x, y) else x
    val scaleY = if (keepsRatio) min(x, y) else y
    val start = Offset((room.size.width - width * scaleX) / 2 - left * scaleX, (room.size.height - height * scaleY) / 2 - top * scaleY)
    return Fit(scaleX, scaleY, start)
}

private fun evenlySpaced(points: List<Offset>, count: Int): List<Offset> {
    val lengths = points.indices.map { (points[(it + 1) % points.size] - points[it]).getDistance() }
    val step = lengths.sum() / count
    var line = 0
    var before = 0f
    return List(count) {
        val at = it * step
        while (line < points.size - 1 && before + lengths[line] < at) before += lengths[line++]
        val part = if (lengths[line] == 0f) 0f else ((at - before) / lengths[line]).coerceIn(0f, 1f)
        lerp(points[line], points[(line + 1) % points.size], part)
    }
}

private fun averaged(points: List<Offset>, around: Int): List<Offset> {
    val count = points.size
    var sum = Offset.Zero
    for (index in -around..around) sum += points[index.mod(count)]
    return List(count) {
        val average = sum / (2f * around + 1)
        sum += points[(it + around + 1) % count] - points[(it - around).mod(count)]
        average
    }
}

private const val LIGHTNESS_POINTS = 180
private const val DARKEST_SHAPE = 0.15f
private const val LIGHTEST_SHAPE = 0.985f
private const val HUE_POINTS = 97
private const val OUTLINE_POINTS = 240

/** Darker colors have hardly any color to choose. [HIGHEST] is only for the slider: the area of one hue goes on to white. */
internal const val LOWEST = 0.35f
internal const val HIGHEST = 0.95f

/** The least strength that [StrengthField] shows. */
internal const val PALEST = 0.3f

/** Darker or lighter ones are at the edge of [StrengthField]: they'd be mostly brown, black and white. */
internal const val FIELD_LOWEST = 0.48f
internal const val FIELD_HIGHEST = 0.93f

/** In dp. */
private const val FIELD_CORNER = 28

/** How far from a corner of a shape its bend begins, half of it for each average, in dp. */
private const val SHAPE_CORNER = 18
