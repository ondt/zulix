package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import dev.ondt.zulix.ui.theme.Oklch

/** What an area of colors has at each value of the slider below it. */
internal sealed interface AreaKind

/** What an area shows at one value of its slider. */
internal interface AreaPlan {
    val gradient: OklabGradient

    /** Around all colors that it has. */
    val path: Path
    val dots: List<Dot>

    fun place(color: PickedColor): Offset

    /** Changes the [color] to the one at a place, or to the nearest one. */
    fun pick(color: PickedColor, at: Offset)
}

/** An area with the [color]'s place on it, and its last plan, as working that out takes longer than drawing it. */
internal abstract class ColorArea<P : AreaPlan>(val color: PickedColor) {
    private class Kept<P>(val value: Float, val size: Size, val plan: P)

    /** In pixels. */
    var size by mutableStateOf(Size.Zero)
    private var kept: Kept<P>? = null

    /** Whether the handle keeps its distance to a finger that touches it. If not, it's always right below the finger. */
    abstract val isHandleHeld: Boolean

    /** The slider's value, or what it means for the area. */
    protected abstract val value: Float

    protected abstract fun newPlan(value: Float): P

    val plan: P get() = plan(value)

    protected fun plan(value: Float): P =
        (kept?.takeIf { it.value == value && it.size == size } ?: Kept(value, size, newPlan(value)).also { kept = it }).plan

    /** Moves the color some pixels in a direction. */
    open fun move(way: Offset) = plan.let { it.pick(color, it.place(color) + way) }
}

/** One of the web app's colors, with its place in OKLab and in OKLCH. */
internal class StandardColor(val color: Color) {
    val lab = Oklch.lab(color)
    val place = lab.lch
}

private val StandardColors by lazy { ChannelPalette.flatten().mapNotNull(::hexColor).map(::StandardColor) }

/** The mark of a [StandardColor]. How large it is, from 0 to 1 with the smallest at [LEAST_DOT], tells how near the area is to that color. */
internal class Dot(val color: Color, val place: Offset, val strength: Float)

/** [distance] is how different in OKLab a color is from the one that the area has at its [place], or null if it has no place there. */
internal fun standardDots(distance: (StandardColor) -> Float?, place: (StandardColor) -> Offset): List<Dot> =
    StandardColors.mapNotNull { standard ->
        val strength = (2 - 2 * (distance(standard) ?: return@mapNotNull null) / DOT_REACH).coerceAtMost(1f)
        if (strength > GONE_DOT) Dot(standard.color, place(standard), strength) else null
    }

/** How far in OKLab a dot's color may be from the area. From half of it on, the dot gets smaller, and fades quickly at the end. */
private const val DOT_REACH = 0.1f
internal const val LEAST_DOT = 0.4f
internal const val GONE_DOT = 0.3f
