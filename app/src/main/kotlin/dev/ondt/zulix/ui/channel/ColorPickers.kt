package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.theme.Lch
import dev.ondt.zulix.ui.theme.Oklch
import java.util.Locale
import kotlin.math.roundToInt

@Composable
private fun hueAxis(color: PickedColor, change: (Float) -> Unit = { color.change(hue = it) }): ColorAxis {
    val name = stringResource(R.string.color_hue)
    val text = stringResource(R.string.color_degrees)
    return remember(color, name, text) {
        ColorAxis(name, { color.hue / 360 }, { text.format(color.hue.roundToInt() % 360) }) { change((it * 360).coerceAtMost(MAX_HUE)) }
    }
}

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

@Composable
private fun strengthAxis(color: PickedColor): ColorAxis {
    val name = stringResource(R.string.color_saturation)
    val text = stringResource(R.string.color_percent)
    return remember(color, name, text) {
        ColorAxis(name, { color.strength }, { text.format((color.strength * 100).roundToInt()) }) { color.moveInField(strength = it) }
    }
}

@Composable
private fun chromaAxis(color: PickedColor, change: (Float) -> Unit): ColorAxis {
    val name = stringResource(R.string.color_chroma)
    val text = stringResource(R.string.color_chroma_value)
    return remember(color, name, text) {
        ColorAxis(name, { color.chroma / Oklch.MOST_CHROMA }, { text.format(Locale.ROOT, color.chroma) }) { change(it * Oklch.MOST_CHROMA) }
    }
}

/** The handle of a slider is 6 dp higher than its track, so this looks like 16 dp above it. */
private val PartsGap = 18.dp

/** The same for all, so that little moves when another picker is chosen. */
private val FieldHeight = 280.dp

/** Free beside the shape, as the pressed handle is wider than the sheet's margin, which would cut it off at the shape's ends. In dp. */
private const val FIELD_SIDE = 12

/** A line of all hues stays colorful, also while the chosen color is nearly gray, black or white. */
private fun hueColor(color: PickedColor, at: Float) =
    quickColor(color.lightness.coerceIn(0.72f, 0.8f), color.saturation.coerceIn(0.7f, 0.9f), at * 360)

private fun lightnessColor(color: PickedColor, lightness: Float) = quickColor(lightness, color.saturation, color.hue)

/** Three of Material's sliders, each with what it would change the color to. */
@Composable
internal fun SlidersPicker(color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    ColorSlider(hueAxis(color), { hueColor(color, it) })
    ColorSlider(saturationAxis(color), { quickColor(color.lightness, it, color.hue) })
    ColorSlider(lightnessAxis(color), { lightnessColor(color, it) })
}

/** An area of colors, and below it a slider for what's the same in all of it. */
@Composable
internal fun AreaPicker(kind: AreaKind, color: PickedColor, showsDots: Boolean) =
    Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
        val density = LocalDensity.current.density
        when (kind) {
            is ColorCut -> CutPicker(remember(kind, color, density) { CutArea(kind, color, FIELD_SIDE * density) }, showsDots)

            is FittedKind -> FittedPicker(
                kind,
                remember(kind, color, density) { FittedArea(kind, color, FIELD_SIDE * density, density) },
                showsDots,
            )
        }
    }

/** One of OKLCH's three values on the slider, and all colors that sRGB has at it above. */
@Composable
private fun CutPicker(area: CutArea, showsDots: Boolean) {
    val color = area.color
    val slide = { value: Float -> area.slide(value / area.cut.most) }
    // The track has the colors that the slider gives, except for hues.
    val track = { at: Float -> Color(area.track()[(at * (TRACK_STOPS - 1)).roundToInt()]) }
    when (area.cut) {
        LightnessCut -> {
            ColorField(area, FieldHeight, listOf(hueAxis(color), saturationAxis(color)), showsDots)
            ColorSlider(lightnessAxis(color, change = slide), track)
        }

        ChromaCut -> {
            val hue = hueAxis(color) { area.step(Offset(it, color.lightness)) }
            val lightness = lightnessAxis(color) { area.step(Offset(color.hue, it)) }
            ColorField(area, FieldHeight, listOf(hue, lightness), showsDots)
            ColorSlider(chromaAxis(color, slide), track)
        }

        HueCut -> {
            ColorField(area, FieldHeight, listOf(lightnessAxis(color), saturationAxis(color)), showsDots)
            ColorSlider(hueAxis(color, slide), { hueColor(color, it) })
        }
    }
}

/** The slider changes the color's own value here, and the others stay. */
@Composable
private fun FittedPicker(kind: FittedKind, area: FittedArea, showsDots: Boolean) {
    val color = area.color
    when (kind) {
        FittedKind.LIGHTNESS -> {
            ColorField(area, FieldHeight, listOf(hueAxis(color), saturationAxis(color)), showsDots)
            ColorSlider(lightnessAxis(color, LOWEST, HIGHEST), { lightnessColor(color, LOWEST + it * (HIGHEST - LOWEST)) })
        }

        FittedKind.SATURATION -> {
            val hue = hueAxis(color) { color.moveInField(hue = it, strength = color.strength.coerceAtLeast(PALEST)) }
            val lightness = lightnessAxis(color, FIELD_LOWEST, FIELD_HIGHEST) {
                color.moveInField(lightness = it, strength = color.strength.coerceAtLeast(PALEST))
            }
            ColorField(area, FieldHeight, listOf(hue, lightness), showsDots)
            ColorSlider(strengthAxis(color), { Color(Lch(color.lightness, fieldChroma(color.lightness, color.hue, it), color.hue).argb) })
        }

        FittedKind.HUE -> {
            ColorField(area, FieldHeight, listOf(saturationAxis(color), lightnessAxis(color, lowest = LOWEST)), showsDots)
            ColorSlider(hueAxis(color), { hueColor(color, it) })
        }
    }
}
