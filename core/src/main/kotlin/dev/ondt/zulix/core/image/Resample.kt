package dev.ondt.zulix.core.image

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Scales a picture to [width] by [height] with a bicubic (Catmull-Rom) filter, which keeps edges
 * sharper than the bilinear filter the screen uses, and which takes in every pixel when it makes
 * a picture smaller, where the bilinear one skips some and leaves jagged edges.
 *
 * [pixels] has 4 bytes per pixel with premultiplied alpha last, as Android keeps them in
 * ARGB_8888 bitmaps (red, green, blue, alpha in memory), row by row.
 */
fun resizePremultiplied(pixels: ByteArray, sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): ByteArray {
    require(pixels.size == sourceWidth * sourceHeight * 4) { "Not $sourceWidth by $sourceHeight" }
    require(width > 0 && height > 0)
    if (width == sourceWidth && height == sourceHeight) return pixels.copyOf()
    val across = Filter(sourceWidth, width)
    val down = Filter(sourceHeight, height)

    // Across each row first, into floats, then down each column.
    val rows = FloatArray(width * sourceHeight * 4)
    for (y in 0 until sourceHeight) {
        for (x in 0 until width) {
            val out = (y * width + x) * 4
            for (tap in across.taps(x)) {
                val weight = across.weights[tap]
                val from = (y * sourceWidth + across.sources[tap]) * 4
                for (channel in 0 until 4) rows[out + channel] += weight * (pixels[from + channel].toInt() and 0xFF)
            }
        }
    }
    val result = ByteArray(width * height * 4)
    val sum = FloatArray(4)
    for (y in 0 until height) {
        for (x in 0 until width) {
            sum.fill(0f)
            for (tap in down.taps(y)) {
                val weight = down.weights[tap]
                val from = (down.sources[tap] * width + x) * 4
                for (channel in 0 until 4) sum[channel] += weight * rows[from + channel]
            }
            // The filter overshoots a little at edges; colors can't be stronger than their alpha allows.
            val alpha = sum[3].roundToInt().coerceIn(0, 255)
            val out = (y * width + x) * 4
            for (channel in 0 until 3) result[out + channel] = sum[channel].roundToInt().coerceIn(0, alpha).toByte()
            result[out + 3] = alpha.toByte()
        }
    }
    return result
}

/** For each output pixel along one side, which source pixels it takes and how much of each. */
private class Filter(source: Int, target: Int) {
    private val starts = IntArray(target + 1)
    val sources: IntArray
    val weights: FloatArray

    init {
        val scale = target.toDouble() / source
        // Making it smaller, the filter widens, so that every source pixel counts.
        val stretch = if (scale < 1) 1 / scale else 1.0
        val reach = 2 * stretch
        val allSources = ArrayList<Int>()
        val allWeights = ArrayList<Float>()
        for (i in 0 until target) {
            val center = (i + 0.5) / scale - 0.5
            val first = ceil(center - reach).toInt()
            val last = floor(center + reach).toInt()
            val taps = (first..last).map { it to catmullRom((it - center) / stretch) }.filter { it.second != 0.0 }
            val total = taps.sumOf { it.second }
            starts[i] = allSources.size
            for ((at, weight) in taps) {
                allSources += at.coerceIn(0, source - 1) // the edge pixels go on outward
                allWeights += (weight / total).toFloat()
            }
        }
        starts[target] = allSources.size
        sources = allSources.toIntArray()
        weights = allWeights.toFloatArray()
    }

    fun taps(i: Int) = starts[i] until starts[i + 1]
}

private fun catmullRom(x: Double): Double {
    val t = abs(x)
    return when {
        t < 1 -> 1.5 * t * t * t - 2.5 * t * t + 1
        t < 2 -> -0.5 * t * t * t + 2.5 * t * t - 4 * t + 2
        else -> 0.0
    }
}
