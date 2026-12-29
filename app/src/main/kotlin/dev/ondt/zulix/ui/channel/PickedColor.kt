package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.ondt.zulix.ui.theme.Lch
import dev.ondt.zulix.ui.theme.Oklch
import java.util.Locale
import kotlin.math.min

/** With less chroma than this a color has no hue. It's just enough for what rounding leaves of a gray. */
internal const val GRAY = 0.0003f

/** Too little chroma to choose a hue by where the finger is. */
internal const val NEARLY_GRAY = 0.002f

/**
 * A color of sRGB by its [lightness], [chroma] and [hue], see [Oklch]. The sliders have the [saturation] instead of the chroma.
 * One that was typed or chosen before stays exactly as it is until one of them changes.
 */
internal class PickedColor private constructor(place: Lch, wanted: Lch, saturation: Float, strength: Float, exact: Color?) {
    constructor(color: Color) : this(Black, Black, 0f, 0f, null) {
        set(color)
    }

    private var exact by mutableStateOf(exact)
    var lightness by mutableStateOf(place.lightness)
        private set
    var chroma by mutableStateOf(place.chroma)
        private set
    var hue by mutableStateOf(place.hue)
        private set
    var saturation by mutableStateOf(saturation)
        private set

    /** What was picked last in an area. Its slider may have led to where sRGB doesn't have that, and goes back to it. */
    var wanted by mutableStateOf(wanted)
        private set

    /** What [FittedKind.SATURATION] has instead of the saturation, see [fieldChroma]. */
    var strength by mutableStateOf(strength)
        private set
    val place get() = Lch(lightness, chroma, hue)
    val color by derivedStateOf { this.exact ?: Color(this.place.argb) }
    val lab by derivedStateOf { Oklch.lab(color) }

    /** As the server has it, but without the #. */
    val hex get() = "%06X".format(Locale.ROOT, color.toArgb() and 0xFFFFFF)

    fun change(hue: Float = this.hue, saturation: Float = this.saturation, lightness: Float = this.lightness) {
        exact = null
        this.hue = hue
        this.saturation = saturation
        this.lightness = lightness
        chroma = Oklch.chroma(lightness, hue, saturation)
        settle()
    }

    /** To a [place] that sRGB has. */
    fun moveTo(place: Lch) {
        follow(place)
        wanted = place
    }

    /** To what sRGB has nearest to a [place], with less chroma if need be. A gray keeps the hue that was there. */
    fun moveInside(place: Lch) {
        val chroma = place.chroma.coerceIn(0f, Oklch.maxChroma(place.lightness, place.hue))
        moveTo(Lch(place.lightness, chroma, if (chroma < NEARLY_GRAY) hue else place.hue))
    }

    /** The same as [moveTo] for a slider that only takes the color along. */
    fun follow(place: Lch) {
        exact = null
        lightness = place.lightness
        chroma = place.chroma
        hue = place.hue
        // White and black have no saturation, and keep what was there.
        if (lightness in 0.01f..0.99f) saturation = Oklch.saturation(lightness, hue, chroma)
    }

    /** At one [strength], which stays also where that's gray. */
    fun moveInField(lightness: Float = this.lightness, hue: Float = this.hue, strength: Float = this.strength) {
        moveTo(Lch(lightness, min(fieldChroma(lightness, hue, strength), Oklch.maxChroma(lightness, hue)), hue))
        this.strength = strength
    }

    fun set(color: Color) {
        val place = Oklch.lab(color).lch
        moveTo(Lch(place.lightness.coerceIn(0f, 1f), place.chroma, if (place.chroma < GRAY) hue else place.hue))
        settle()
        exact = color
    }

    /** From now on, what was picked is what's there. */
    fun settle() {
        wanted = place
        strength = fieldStrength(lightness, hue, chroma)
    }

    companion object {
        private val Black = Lch(0f, 0f, 0f)
        private val Lch.saved get() = floatArrayOf(lightness, chroma, hue)

        private fun place(saved: Any?) = (saved as FloatArray).let { (lightness, chroma, hue) -> Lch(lightness, chroma, hue) }

        val Saver = listSaver<PickedColor, Any?>(
            { listOf(it.place.saved, it.wanted.saved, it.saturation, it.strength, it.exact?.toArgb()) },
            { PickedColor(place(it[0]), place(it[1]), it[2] as Float, it[3] as Float, (it[4] as Int?)?.let(::Color)) },
        )
    }
}
