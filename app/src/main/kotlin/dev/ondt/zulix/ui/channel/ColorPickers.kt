package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.channelSymbol
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.SrgbLimits
import dev.ondt.zulix.ui.theme.radians
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
private fun hueAxis(color: PickedColor, change: (Float) -> Unit = { color.change(hue = it) }): ColorAxis {
    val name = stringResource(R.string.color_hue)
    val text = stringResource(R.string.color_degrees)
    return remember(color, name, text) {
        ColorAxis(name, { color.hue / 360 }, { text.format(color.hue.roundToInt() % 360) }) { change((it * 360).coerceAtMost(MAX_HUE)) }
    }
}

/** 360 would be 0 again, at the other end. */
private const val MAX_HUE = 359.99f

@Composable
private fun saturationAxis(color: PickedColor): ColorAxis {
    val name = stringResource(R.string.color_saturation)
    val text = stringResource(R.string.color_percent)
    return remember(color, name, text) {
        ColorAxis(name, { color.saturation }, { text.format((color.saturation * 100).roundToInt()) }) { color.change(saturation = it) }
    }
}

@Composable
private fun lightnessAxis(
    color: PickedColor,
    lowest: Float = 0f,
    highest: Float = 1f,
    change: (Float) -> Unit = { color.change(lightness = it) },
): ColorAxis {
    val name = stringResource(R.string.color_lightness)
    val text = stringResource(R.string.color_percent)
    return remember(color, name, text) {
        ColorAxis(
            name,
            { ((color.lightness - lowest) / (highest - lowest)).coerceIn(0f, 1f) },
            { text.format((color.lightness * 100).roundToInt()) },
        ) { change(lowest + it * (highest - lowest)) }
    }
}

/** The handle of a slider is 6 dp higher than its track, so this looks like 16 dp above it. */
private val PartsGap = 18.dp

/** A line of all hues stays colorful, also while the chosen color is nearly gray, black or white. */
private fun hueColor(color: PickedColor, at: Float) =
    quickColor(color.lightness.coerceIn(0.72f, 0.8f), color.saturation.coerceIn(0.7f, 0.9f), at * 360)

private fun lightnessColor(color: PickedColor, at: Float) = quickColor(at, color.saturation, color.hue)

/** Hue from left to right, light to dark from top to bottom, and the strength of all of them below. */
@Composable
internal fun FieldPicker(color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    // A field of grays would leave nothing to choose. It's pale then, and what's picked there too.
    val strength = color.strength.coerceAtLeast(PALEST)
    val axes = listOf(
        hueAxis(color) { color.moveInField(hue = it, strength = color.strength.coerceAtLeast(PALEST)) },
        lightnessAxis(color, FIELD_LOWEST, FIELD_HIGHEST) {
            color.moveInField(lightness = it, strength = color.strength.coerceAtLeast(PALEST))
        },
    )
    ColorField(color, 260.dp, axes, { size ->
        val perPixel = 360 / size.width
        val down = (FIELD_LOWEST - FIELD_HIGHEST) / size.height
        object : FieldPlan {
            override val gradient = OklabGradient.Hues(0f, perPixel, FIELD_HIGHEST, down, strength)
            override val edge = null

            override fun place(color: PickedColor) =
                Offset(color.hue / perPixel, (color.lightness.coerceIn(FIELD_LOWEST, FIELD_HIGHEST) - FIELD_HIGHEST) / down)

            override fun pick(color: PickedColor, at: Offset) = color.moveInField(
                (FIELD_HIGHEST + at.y * down).coerceIn(FIELD_LOWEST, FIELD_HIGHEST),
                (at.x * perPixel).coerceIn(0f, MAX_HUE),
                strength,
            )
        }
    })
    val name = stringResource(R.string.color_saturation)
    val text = stringResource(R.string.color_percent)
    val axis = remember(color, name, text) {
        ColorAxis(name, { color.strength }, { text.format((color.strength * 100).roundToInt()) }) { color.moveInField(strength = it) }
    }
    ColorSlider(
        axis,
        {
            val chroma = fieldChroma(color.lightness, color.hue, it)
            Color(Oklch.argb(color.lightness, chroma * cos(color.hue.radians), chroma * sin(color.hue.radians)))
        },
    )
}

/** The least strength that the field shows. */
private const val PALEST = 0.3f

/** Darker or lighter ones are at the edge of the field: they'd be mostly brown, black and white. */
private const val FIELD_LOWEST = 0.48f
private const val FIELD_HIGHEST = 0.93f

/** Three of Material's sliders, each with what it would change the color to. */
@Composable
internal fun SlidersPicker(color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    ColorSlider(hueAxis(color), { hueColor(color, it) })
    ColorSlider(saturationAxis(color), { quickColor(color.lightness, it, color.hue) })
    ColorSlider(lightnessAxis(color), { lightnessColor(color, it) })
}

/**
 * All that sRGB has of one hue, in its real shape: grays at the left from white down to black, the strongest at the tip. Below it the hue,
 * which changes the shape.
 */
@Composable
internal fun SlicePicker(color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    val axes = listOf(saturationAxis(color), lightnessAxis(color))
    val corner = with(LocalDensity.current) { ShapeCorner.toPx() }
    ColorField(color, 280.dp, axes, { size ->
        val hue = color.hue
        // Chroma to the right, lightness up.
        val points = List(SLICE_POINTS) {
            val lightness = it / (SLICE_POINTS - 1f)
            Offset(SrgbLimits.max(lightness, hue), -lightness)
        }
        val outline = RoundOutline(points, size, corner, keepsRatio = false)
        val fit = outline.fit
        val start = fit.point(Offset.Zero)
        object : FieldPlan {
            override val gradient = OklabGradient.Cut(
                Lab(-start.y, start.x * cos(hue.radians), start.x * sin(hue.radians)),
                Lab(0f, cos(hue.radians) / fit.scaleX, sin(hue.radians) / fit.scaleX),
                Lab(-1 / fit.scaleY, 0f, 0f),
            )
            override val edge = outline.path

            override fun place(color: PickedColor) = outline.place(Offset(color.chroma, -color.lightness))

            override fun pick(color: PickedColor, at: Offset) {
                val point = fit.point(at)
                // The round corners cut off white and black themselves, so the edges of the area give them.
                val lightness = when {
                    at.y <= 0f -> 1f
                    at.y >= size.height -> 0f
                    else -> (-point.y).coerceIn(0f, 1f)
                }
                color.moveTo(lightness, point.x, color.hue)
            }
        }
    })
    ColorSlider(hueAxis(color), { hueColor(color, it) })
}

private const val SLICE_POINTS = 97

/**
 * All that sRGB has of one lightness, in its real shape: the hue goes around the gray, and further out is stronger. Equal ways look equally
 * different there, so it also marks the colors of the [others].
 */
@Composable
internal fun PlanePicker(color: PickedColor, others: List<OtherChannel>) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    val axes = listOf(hueAxis(color), saturationAxis(color))
    val icons =
        others.map {
            channelSymbol(it.channel.isPrivate, it.channel.isWebPublic, it.channel.isArchived)
        }.distinct().associateWith { painterResource(it) }
    val corner = with(LocalDensity.current) { ShapeCorner.toPx() }
    ColorField(
        color,
        280.dp,
        axes,
        { size -> PlanePlan(color.lightness, size, corner) },
        onColors = { plan -> drawSimilar(plan as PlanePlan, color, others, icons) },
    )
    ColorSlider(lightnessAxis(color), { lightnessColor(color, it) })
}

/**
 * Towards black and white the shape shrinks to a point, but hardly changes otherwise. So from [DARKEST_SHAPE] down and from [LIGHTEST_SHAPE]
 * up it's always the one of that lightness, filled with the colors that the [real] one has at the same hue and saturation.
 */
private class PlanePlan(real: Float, size: Size, corner: Float) : FieldPlan {
    /** The one that the shape and all places in it belong to. */
    val lightness = real.coerceIn(DARKEST_SHAPE, LIGHTEST_SHAPE)
    val outline: RoundOutline
    private val fit get() = outline.fit
    override val edge get() = outline.path
    override val gradient: OklabGradient

    init {
        // Green to red across, blue to yellow up.
        val points = List(PLANE_POINTS) {
            val hue = it * 360f / PLANE_POINTS
            val chroma = SrgbLimits.max(lightness, hue)
            Offset(chroma * cos(hue.radians), -chroma * sin(hue.radians))
        }
        outline = RoundOutline(points, size, corner, keepsRatio = true)
        val start = fit.point(Offset.Zero)
        // How much smaller the real shape is.
        val part = when {
            real < lightness -> real / lightness
            real > lightness -> (1 - real) / (1 - lightness)
            else -> 1f
        }
        val step = part / fit.scaleX
        gradient = OklabGradient.Cut(Lab(real, start.x * part, -start.y * part), Lab(0f, step, 0f), Lab(0f, 0f, -step))
    }

    /** Of another color, whose lightness may differ. What isn't there at this one is at the edge, [inset] inside of it. */
    fun place(lab: Lab, inset: Float): Offset {
        val most = (SrgbLimits.max(lightness, lab.hue) - inset / fit.scaleX).coerceAtLeast(0f)
        val part = if (lab.chroma > most) most / lab.chroma else 1f
        return fit.place(Offset(lab.a * part, -lab.b * part))
    }

    override fun place(color: PickedColor): Offset {
        val chroma = if (color.lightness == lightness) color.chroma else Oklch.chroma(lightness, color.hue, color.saturation)
        return outline.place(Offset(chroma * cos(color.hue.radians), -chroma * sin(color.hue.radians)))
    }

    override fun pick(color: PickedColor, at: Offset) {
        val lab = fit.point(at).let { Lab(lightness, it.x, -it.y) }
        color.moveTo(color.lightness, lab.chroma, lab.hue, chromaAt = lightness)
    }
}

private const val PLANE_POINTS = 180
private const val DARKEST_SHAPE = 0.15f
private const val LIGHTEST_SHAPE = 0.985f

/** How far from a corner of a shape its bend begins, half of it for each average. */
private val ShapeCorner = 18.dp

/** The icons of the other channels whose colors are near this lightness, and of the nearest one. Of those that would overlap, only the nearest. */
private fun DrawScope.drawSimilar(plan: PlanePlan, color: PickedColor, others: List<OtherChannel>, icons: Map<Int, Painter>) {
    val ink = if (plan.lightness > 0.565f) Color.Black else Color.White
    val nearest = others.minByOrNull { color.lab.differenceTo(it.lab) } ?: return

    fun away(other: OtherChannel) = if (other === nearest) 0f else abs(other.lab.lightness - color.lightness)
    val drawn = mutableListOf<Offset>()
    for (other in others.sortedBy(::away)) {
        if (away(other) > MARK_REACH) break
        val center = plan.place(other.lab, 14.dp.toPx())
        // Near its corners, or where little of it is left, there may be no room for one.
        if (!plan.outline.has(center, 10.dp.toPx())) continue
        if (drawn.any { (it - center).getDistance() < 20.dp.toPx() }) continue
        drawn += center
        val icon = icons.getValue(channelSymbol(other.channel.isPrivate, other.channel.isWebPublic, other.channel.isArchived))
        // Scaled, as a painter that's drawn in two sizes in the same frame mixes them up.
        scale(if (other === nearest) 1f else 0.8f, center) { draw(icon, center, 22.dp.toPx(), ink.copy(alpha = 0.8f)) }
    }
}

/** How different in lightness a color can be to still be marked. */
private const val MARK_REACH = 0.1f

private fun DrawScope.draw(painter: Painter, center: Offset, side: Float, color: Color) =
    translate(center.x - side / 2, center.y - side / 2) { with(painter) { draw(Size(side, side), colorFilter = ColorFilter.tint(color)) } }
