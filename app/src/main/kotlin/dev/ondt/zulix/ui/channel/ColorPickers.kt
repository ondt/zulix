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
private fun lightnessAxis(color: PickedColor, change: (Float) -> Unit = { color.change(lightness = it) }): ColorAxis {
    val name = stringResource(R.string.color_lightness)
    val text = stringResource(R.string.color_percent)
    return remember(color, name, text) {
        ColorAxis(name, { color.lightness }, { text.format((color.lightness * 100).roundToInt()) }, change)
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

/** Free beside the shape, as the pressed handle is wider than the sheet's margin, which would cut it off at the shape's ends. */
private val FieldSide = 12.dp

/** A line of all hues stays colorful, also while the chosen color is nearly gray, black or white. */
private fun hueColor(color: PickedColor, at: Float) =
    quickColor(color.lightness.coerceIn(0.72f, 0.8f), color.saturation.coerceIn(0.7f, 0.9f), at * 360)

/** Three of Material's sliders, each with what it would change the color to. */
@Composable
internal fun SlidersPicker(color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    ColorSlider(hueAxis(color), { hueColor(color, it) })
    ColorSlider(saturationAxis(color), { quickColor(color.lightness, it, color.hue) })
    ColorSlider(lightnessAxis(color), { quickColor(it, color.saturation, color.hue) })
}

/** One of OKLCH's three values on a slider, and all colors that sRGB has at it in the area above. */
@Composable
internal fun CutPicker(cut: ColorCut, color: PickedColor) = Column(verticalArrangement = Arrangement.spacedBy(PartsGap)) {
    val side = with(LocalDensity.current) { FieldSide.toPx() }
    val field = remember(cut, color, side) { CutField(cut, color, side) }
    val slide = { value: Float -> field.slide(value / cut.most) }
    // The track has the colors that the slider gives, except for hues.
    val track = { at: Float -> Color(field.track()[(at * (TRACK_STOPS - 1)).roundToInt()]) }
    when (cut) {
        LightnessCut -> {
            ColorField(field, FieldHeight, listOf(hueAxis(color), saturationAxis(color)))
            ColorSlider(lightnessAxis(color, slide), track)
        }

        ChromaCut -> {
            val hue = hueAxis(color) { field.step(Offset(it, color.lightness)) }
            val lightness = lightnessAxis(color) { field.step(Offset(color.hue, it)) }
            ColorField(field, FieldHeight, listOf(hue, lightness))
            ColorSlider(chromaAxis(color, slide), track)
        }

        HueCut -> {
            ColorField(field, FieldHeight, listOf(lightnessAxis(color), saturationAxis(color)))
            ColorSlider(hueAxis(color, slide), { hueColor(color, it) })
        }
    }
}
