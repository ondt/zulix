package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.SrgbLimits
import dev.ondt.zulix.ui.theme.radians
import kotlin.math.cos
import kotlin.math.sin

/**
 * Material's slider with a thick track that shows what each place of it gives: [colorAt] from 0 to 1. The track is
 * drawn here, with Material's gap around the handle and its corners, as Material's own takes only plain colors. Where it has less
 * than 3:1 on the sheet, as at a dark or light end, its outline has more.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColorSlider(axis: ColorAxis, colorAt: (Float) -> Color, modifier: Modifier = Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val outline = colorOutline()
    val painter = remember { NoisePainter() }
    val haptics = LocalHapticFeedback.current
    val ticks = remember(haptics) { Ticks(haptics) }
    Column(modifier, Arrangement.spacedBy(2.dp)) {
        Text(
            axis.name,
            Modifier.clearAndSetSemantics {},
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall,
        )
        val state = rememberSliderState(axis.value().coerceIn(0f, 1f))
        SideEffect { state.value = axis.value().coerceIn(0f, 1f) }
        Slider(
            state,
            {
                ticks.move(listOf(axis))
                axis.change(it)
            },
            Modifier.fillMaxWidth().semantics {
                contentDescription = axis.name
                stateDescription = axis.text()
            },
            interactionSource = interactions,
            thumb = {
                SliderDefaults.Thumb(
                    interactions,
                    colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface),
                    thumbSize = DpSize(4.dp, TrackHeight + 12.dp),
                )
            },
            track = {
                Box(
                    Modifier.fillMaxWidth().height(TrackHeight).drawBehind {
                        drawTrack(axis.value().coerceIn(0f, 1f), outline, painter, colorAt)
                    },
                )
            },
        )
    }
}

private fun DrawScope.drawTrack(value: Float, outline: (Float) -> Color, painter: NoisePainter, colorAt: (Float) -> Color) {
    // Material puts the track between the centers of the handle at both ends. Drawn to its outer edges, it's as wide as everything else.
    val beside = (4.dp.roundToPx() / 2).toFloat()
    val gap = 8.dp.toPx()
    val handle = value * size.width
    val colors = List(TRACK_STOPS) { colorAt(it / (TRACK_STOPS - 1f)) }
    val brush = painter.brush(LinearGradientShader(Offset.Zero, Offset(size.width, 0f), colors))
    val outer = CornerRadius(12.dp.toPx())
    val inner = CornerRadius(2.dp.toPx())
    val path = Path()
    val left = handle - gap
    if (left > -beside) path.addRoundRect(RoundRect(-beside, 0f, left, size.height, outer, inner, inner, outer))
    val right = handle + gap
    if (right < size.width + beside) path.addRoundRect(RoundRect(right, 0f, size.width + beside, size.height, inner, outer, outer, inner))
    drawPath(path, brush)
    // All of the line is inside.
    clipPath(path) { drawPath(path, Brush.horizontalGradient(colors.map { outline(it.luminance()) }), style = Stroke(2.dp.toPx())) }
}

private val TrackHeight = 40.dp

/** For gradients of one line, which need no more than some exact colors with short ways between them. */
internal fun quickColor(lightness: Float, saturation: Float, hue: Float): Color {
    val chroma = Oklch.chroma(lightness, saturation, SrgbLimits.middle(lightness, hue), SrgbLimits.max(lightness, hue))
    return Color(Oklch.argb(lightness, chroma * cos(hue.radians), chroma * sin(hue.radians)))
}

/** How many exact colors a track has. */
internal const val TRACK_STOPS = 49
