package dev.ondt.zulix.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A place in OKLab. */
internal class Lab(val lightness: Float, val a: Float, val b: Float) {
    val chroma get() = hypot(a, b)

    /** In degrees, from 0 to 360. */
    val hue get() = (atan2(b, a) * 180f / PI.toFloat()).mod(360f)
    val lch get() = Lch(lightness, chroma, hue)

    /** How different the two look. */
    fun differenceTo(other: Lab): Float {
        val a = a - other.a
        val b = b - other.b
        val lightness = lightness - other.lightness
        return sqrt(lightness * lightness + a * a + b * b)
    }
}

/** A place in OKLCH, with the hue in degrees. */
internal class Lch(val lightness: Float, val chroma: Float, val hue: Float) {
    val argb get() = Oklch.argb(lightness, chroma * cos(hue.radians), chroma * sin(hue.radians))
}

/**
 * Colors in OKLCH: lightness from 0 to 1, chroma and hue in degrees. Equal steps look equally large there, and another hue
 * doesn't change how light a color looks. What sRGB doesn't have gets less chroma at the same lightness and hue, as cutting off
 * its red, green or blue would change both.
 * Saturation is Okhsl's (Björn Ottosson, "Okhsv and Okhsl"): 1 is the strongest color of sRGB, whose edge has creases, and 0.8 one
 * that changes evenly over all hues and lightnesses.
 */
internal object Oklch {
    fun color(lightness: Float, chroma: Float, hue: Float): Color {
        val inside = min(chroma, maxChroma(lightness, hue))
        return Color(argb(lightness, inside * cos(hue.radians), inside * sin(hue.radians)))
    }

    /** What rounding leaves outside of sRGB, less than a 255th, is cut off. */
    fun argb(lightness: Float, a: Float, b: Float): Int {
        val l = cube(lightness + 0.39633778f * a + 0.21580376f * b)
        val m = cube(lightness - 0.105561346f * a - 0.06385417f * b)
        val s = cube(lightness - 0.08948418f * a - 1.2914855f * b)
        val red = encoded(4.0767417f * l - 3.3077116f * m + 0.23096994f * s)
        val green = encoded(-1.268438f * l + 2.6097574f * m - 0.34131938f * s)
        val blue = encoded(-0.0041960863f * l - 0.7034186f * m + 1.7076147f * s)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    fun lab(color: Color): Lab {
        val red = decoded(color.red)
        val green = decoded(color.green)
        val blue = decoded(color.blue)
        val l = cbrt(0.41222147f * red + 0.53633254f * green + 0.051445995f * blue)
        val m = cbrt(0.2119035f * red + 0.6806995f * green + 0.10739696f * blue)
        val s = cbrt(0.08830246f * red + 0.28171884f * green + 0.6299787f * blue)
        return Lab(
            0.21045426f * l + 0.7936178f * m - 0.004072047f * s,
            1.9779985f * l - 2.4285922f * m + 0.4505937f * s,
            0.025904037f * l + 0.78277177f * m - 0.80867577f * s,
        )
    }

    /** Red, yellow, green, cyan, blue and magenta, the furthest from gray. */
    val corners = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta).map { lab(it).lch }

    /** Magenta's. */
    val MOST_CHROMA = corners.maxOf { it.chroma }

    fun isInSrgb(color: Lch) =
        isInSrgb(color.lightness, color.chroma * cos(color.hue.radians), color.chroma * sin(color.hue.radians), room(color.hue))

    /** Which of red, green and blue ends sRGB at a [color] on its edge: 0 to 2 for the least of it, 3 to 5 for the most. */
    fun limitAt(color: Lch): Int {
        val a = color.chroma * cos(color.hue.radians)
        val b = color.chroma * sin(color.hue.radians)
        val l = cube(color.lightness + 0.39633778f * a + 0.21580376f * b)
        val m = cube(color.lightness - 0.105561346f * a - 0.06385417f * b)
        val s = cube(color.lightness - 0.08948418f * a - 1.2914855f * b)
        val red = 4.0767417f * l - 3.3077116f * m + 0.23096994f * s
        val green = -1.268438f * l + 2.6097574f * m - 0.34131938f * s
        val blue = -0.0041960863f * l - 0.7034186f * m + 1.7076147f * s
        val least = min(red, min(green, blue))
        val most = max(red, max(green, blue))
        return if (least < 1 - most) {
            if (least == red) {
                0
            } else if (least == green) {
                1
            } else {
                2
            }
        } else {
            if (most == red) {
                3
            } else if (most == green) {
                4
            } else {
                5
            }
        }
    }

    /** The strongest chroma of sRGB. */
    fun maxChroma(lightness: Float, hue: Float): Float = maxChroma(lightness, cos(hue.radians), sin(hue.radians), room(hue))

    private fun maxChroma(lightness: Float, cos: Float, sin: Float, room: Float): Float {
        if (lightness <= 0f || lightness >= 1f) return 0f
        var inside = 0f
        var outside = 0.4f
        repeat(CHROMA_STEPS) {
            val middle = (inside + outside) / 2
            if (isInSrgb(lightness, middle * cos, middle * sin, room)) inside = middle else outside = middle
        }
        return inside
    }

    /** The last lightness on the way [from] one that sRGB has with this [chroma] and [hue]. */
    fun lastLightness(from: Float, to: Float, chroma: Float, hue: Float): Float {
        val a = chroma * cos(hue.radians)
        val b = chroma * sin(hue.radians)
        val room = room(hue)
        var inside = from
        var outside = to
        repeat(LIGHTNESS_STEPS) {
            val middle = (inside + outside) / 2
            if (isInSrgb(middle, a, b, room)) inside = middle else outside = middle
        }
        return inside
    }

    /** Where a hue has its strongest color: its lightness and chroma. */
    fun cusp(hue: Float): Pair<Float, Float> {
        val cos = cos(hue.radians)
        val sin = sin(hue.radians)
        val room = room(hue)
        var low = 0f
        var high = 1f
        // Chroma only rises before it and only falls behind it.
        repeat(CUSP_STEPS) {
            val third = (high - low) / 3
            if (maxChroma(low + third, cos, sin, room) < maxChroma(high - third, cos, sin, room)) low += third else high -= third
        }
        val lightness = (low + high) / 2
        return lightness to maxChroma(lightness, cos, sin, room)
    }

    /** The chroma of a [saturation]. */
    fun chroma(lightness: Float, hue: Float, saturation: Float): Float =
        chroma(lightness, saturation, middleChroma(lightness, hue, cusp(hue)), maxChroma(lightness, hue))

    /** The same with the chroma at the saturations 0.8 and 1. */
    fun chroma(lightness: Float, saturation: Float, middle: Float, most: Float): Float {
        if (most <= 0f || middle <= 0f) return 0f
        val gray = grayChroma(lightness)
        return if (saturation < MIDDLE) {
            val t = saturation / MIDDLE
            val start = MIDDLE * gray
            t * start / (1 - (1 - start / middle) * t)
        } else {
            val t = (saturation - MIDDLE) / (1 - MIDDLE)
            val start = (1 - MIDDLE) * (middle / MIDDLE).pow(2) / gray
            val rest = most - middle
            if (rest <= 0f) middle else middle + t * start / (1 - (1 - start / rest) * t)
        }
    }

    /** The other way round. */
    fun saturation(lightness: Float, hue: Float, chroma: Float): Float {
        val most = maxChroma(lightness, hue)
        val middle = middleChroma(lightness, hue, cusp(hue))
        if (most <= 0f || middle <= 0f) return 0f
        val gray = grayChroma(lightness)
        return if (chroma < middle) {
            val start = MIDDLE * gray
            chroma / (start + (1 - start / middle) * chroma) * MIDDLE
        } else {
            val start = (1 - MIDDLE) * (middle / MIDDLE).pow(2) / gray
            val rest = most - middle
            if (rest <= 0f) MIDDLE else MIDDLE + (1 - MIDDLE) * (chroma - middle) / (start + (1 - start / rest) * (chroma - middle))
        }.coerceIn(0f, 1f)
    }

    /** The chroma at the saturation 0.8, which follows the limit of sRGB without its creases. */
    fun middleChroma(lightness: Float, hue: Float, cusp: Pair<Float, Float>): Float {
        if (lightness <= 0f || lightness >= 1f) return 0f
        val a = cos(hue.radians)
        val b = sin(hue.radians)
        val s =
            0.11516993f +
                1 /
                (
                    7.4477897f + 4.1590124f * b +
                        a *
                        (
                            -2.1955736f + 1.751984f * b +
                                a * (-2.137049f - 10.023011f * b + a * (-4.2489457f + 5.387708f * b + 4.69891f * a))
                            )
                    )
        val t =
            0.11239642f +
                1 /
                (
                    1.6132032f - 0.6812438f * b +
                        a *
                        (
                            0.40370612f + 0.9014812f * b +
                                a * (-0.27087943f + 0.6122399f * b + a * (0.00299215f - 0.45399568f * b - 0.14661872f * a))
                            )
                    )
        val triangle = min(lightness * cusp.second / cusp.first, (1 - lightness) * cusp.second / (1 - cusp.first))
        val scale = maxChroma(lightness, hue) / triangle
        return 0.9f * scale * sqrt(sqrt(1 / (1 / (lightness * s).pow(4) + 1 / ((1 - lightness) * t).pow(4))))
    }

    private fun grayChroma(lightness: Float) = sqrt(1 / (1 / (lightness * 0.4f).pow(2) + 1 / ((1 - lightness) * 0.8f).pow(2)))

    private fun isInSrgb(lightness: Float, a: Float, b: Float, room: Float): Boolean {
        val l = cube(lightness + 0.39633778f * a + 0.21580376f * b)
        val m = cube(lightness - 0.105561346f * a - 0.06385417f * b)
        val s = cube(lightness - 0.08948418f * a - 1.2914855f * b)
        // Relative to a gray of that lightness, or nearly black ones would get far more chroma than sRGB has.
        val lowest = -room * cube(lightness)
        val highest = 1 + ROOM
        return (4.0767417f * l - 3.3077116f * m + 0.23096994f * s) in lowest..highest &&
            (-1.268438f * l + 2.6097574f * m - 0.34131938f * s) in lowest..highest &&
            (-0.0041960863f * l - 0.7034186f * m + 1.7076147f * s) in lowest..highest
    }

    private fun cube(value: Float) = value * value * value

    private fun decoded(value: Float) = if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

    /** From a table, as the power of every channel would take most of the time of a gradient. */
    private fun encoded(value: Float): Int = ENCODED[(value.coerceIn(0f, 1f) * (ENCODED.size - 1) + 0.5f).toInt()].toInt() and 0xFF

    private val ENCODED = ByteArray(1 shl 14) {
        val value = it / ((1 shl 14) - 1f)
        val encoded = if (value <= 0.0031308f) value * 12.92f else 1.055f * value.pow(1 / 2.4f) - 0.055f
        (encoded * 255 + 0.5f).toInt().toByte()
    }

    /** How far linear light may be outside of sRGB: what rounding leaves of a color at its edge. */
    private const val ROOM = 0.00002f

    /**
     * The edge from black to blue isn't quite straight. For the hues right beside it sRGB ends, and begins again a bit further. Closing that
     * gap adds less than a dp to a color picker's shape and gives each hue a single range of chromas and of lightnesses.
     */
    private const val BLUE_ROOM = 0.008f
    private val besideBlue = 264.05f..264.21f

    private fun room(hue: Float) = if (hue in besideBlue) BLUE_ROOM else ROOM

    /** Halves the way often enough for less than a ten-thousandth of chroma. */
    private const val CHROMA_STEPS = 14
    private const val CUSP_STEPS = 16
    private const val LIGHTNESS_STEPS = 13
    private const val MIDDLE = 0.8f
}

/**
 * The strongest chroma of sRGB, the one at the saturation 0.8, and an even one, for every degree of hue and many lightnesses. Sliders and
 * gradients read it, as working it out for each of their colors would take longer than a frame. Making it takes some milliseconds, so
 * that's done before.
 * The even one is nearly the same for every hue, and bends to the limit of sRGB without a crease. At the limit itself, yellow, cyan and
 * magenta would stand out as bright stripes.
 */
internal object SrgbLimits {
    const val HUES = 360
    const val LIGHTNESSES = 129
    const val KINDS = 3
    private const val EVEN = 0.145f

    /** How many degrees each way count for the even one. */
    private const val AROUND = 25

    /** The three of each place, row by row, a row for each lightness. */
    val chromas: FloatArray by lazy {
        val cusps = Array(HUES) { Oklch.cusp(it.toFloat()) }
        FloatArray(HUES * LIGHTNESSES * KINDS).also {
            for (row in 0 until LIGHTNESSES) {
                val lightness = row / (LIGHTNESSES - 1f)
                val middles = FloatArray(HUES) { hue -> Oklch.middleChroma(lightness, hue.toFloat(), cusps[hue]) }
                for (hue in 0 until HUES) {
                    val at = (row * HUES + hue) * KINDS
                    val most = Oklch.maxChroma(lightness, hue.toFloat())
                    it[at] = most
                    it[at + 1] = middles[hue]
                    var around = 0f
                    for (other in hue - AROUND..hue + AROUND) around += middles[other.mod(HUES)]
                    around /= 2 * AROUND + 1
                    it[at + 2] = min(most, around / sqrt(sqrt(1 + (around / EVEN).pow(4))))
                }
            }
        }
    }

    fun max(lightness: Float, hue: Float) = at(lightness, hue, 0)

    fun middle(lightness: Float, hue: Float) = at(lightness, hue, 1)

    fun even(lightness: Float, hue: Float) = at(lightness, hue, 2)

    private fun at(lightness: Float, hue: Float, which: Int): Float {
        val y = lightness.coerceIn(0f, 1f) * (LIGHTNESSES - 1)
        val row = min(y.toInt(), LIGHTNESSES - 2)
        val column = floor(hue)
        val x = hue - column
        val left = column.toInt().mod(HUES)
        val right = (left + 1) % HUES

        fun of(row: Int, hue: Int) = chromas[(row * HUES + hue) * KINDS + which]
        val above = of(row, left) * (1 - x) + of(row, right) * x
        val below = of(row + 1, left) * (1 - x) + of(row + 1, right) * x
        return above + (below - above) * (y - row)
    }
}

internal val Float.radians get() = this * PI.toFloat() / 180f
