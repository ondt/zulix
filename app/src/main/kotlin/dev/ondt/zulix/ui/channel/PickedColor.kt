package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.ondt.zulix.ui.theme.Oklch
import java.util.Locale

/** With less chroma than this a color has no hue. */
internal const val GRAY = 0.002f

/**
 * A color by its [hue] in degrees, its [saturation] and its [lightness], see [Oklch].
 * One that was typed or chosen before stays exactly as it is until one of them changes.
 */
internal class PickedColor private constructor(hue: Float, saturation: Float, lightness: Float, strength: Float, exact: Color?) {
    constructor(color: Color) : this(0f, 0f, 0f, 0f, null) {
        set(color)
    }

    private var exact by mutableStateOf(exact)
    var hue by mutableStateOf(hue)
        private set
    var saturation by mutableStateOf(saturation)
        private set
    var lightness by mutableStateOf(lightness)
        private set

    /** What [FieldPicker] has instead of the saturation, see [fieldChroma]. The other pickers leave it as it is, so see [beginField]. */
    var strength by mutableStateOf(strength)
        private set
    val chroma by derivedStateOf { Oklch.chroma(this.lightness, this.hue, this.saturation) }
    val color by derivedStateOf { this.exact ?: Oklch.color(this.lightness, chroma, this.hue) }
    val lab by derivedStateOf { Oklch.lab(color) }

    /** As the server has it, but without the #. */
    val hex get() = "%06X".format(Locale.ROOT, color.toArgb() and 0xFFFFFF)

    fun change(hue: Float = this.hue, saturation: Float = this.saturation, lightness: Float = this.lightness) {
        exact = null
        this.hue = hue
        this.saturation = saturation
        this.lightness = lightness
    }

    /**
     * By its place in OKLCH. Where sRGB has less [chroma], it gets that. Nearly black and nearly white ones have too little of it to tell
     * them apart, so it may be the one that the same saturation has at another lightness, [chromaAt].
     */
    fun moveTo(lightness: Float, chroma: Float, hue: Float, chromaAt: Float = lightness) {
        val inside = chroma.coerceIn(0f, Oklch.maxChroma(chromaAt, hue))
        val isGray = inside < GRAY
        // White and black have no saturation, and grays no hue. They keep what was there.
        val saturation = if (chromaAt < 0.01f || chromaAt > 0.99f) saturation else Oklch.saturation(chromaAt, hue, inside)
        change(if (isGray) this.hue else hue, saturation, lightness)
    }

    fun moveInField(lightness: Float = this.lightness, hue: Float = this.hue, strength: Float = this.strength) {
        moveTo(lightness, fieldChroma(lightness, hue, strength), hue)
        // Also if it's gray at this strength.
        this.hue = hue
        this.strength = strength
    }

    fun set(color: Color) {
        val lab = Oklch.lab(color)
        moveTo(lab.lightness.coerceIn(0f, 1f), lab.chroma, lab.hue)
        beginField()
        exact = color
    }

    /** For going on with [FieldPicker] after another one. */
    fun beginField() {
        strength = fieldStrength(lightness, hue, chroma)
    }

    companion object {
        val Saver = listSaver<PickedColor, Any?>(
            { listOf(it.hue, it.saturation, it.lightness, it.strength, it.exact?.toArgb()) },
            { PickedColor(it[0] as Float, it[1] as Float, it[2] as Float, it[3] as Float, (it[4] as Int?)?.let(::Color)) },
        )
    }
}
