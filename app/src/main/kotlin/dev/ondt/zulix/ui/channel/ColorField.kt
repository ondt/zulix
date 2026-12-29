package dev.ondt.zulix.ui.channel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.toSize
import dev.ondt.zulix.ui.theme.contrast
import kotlinx.coroutines.launch
import kotlin.math.pow
import kotlin.math.sqrt

/** What of a color changes, from 0 to 1. */
internal class ColorAxis(val name: String, val value: () -> Float, val text: () -> String, val change: (Float) -> Unit)

/**
 * An [area] of colors with a handle that follows the finger, and a bubble above it, which the finger doesn't cover. If it
 * [showsDots], the web app's colors are on it, and a tap on one picks exactly that color. For TalkBack it's one slider for each of the
 * two [axes], and arrow keys move it too.
 */
@Composable
internal fun ColorField(area: ColorArea<*>, height: Dp, axes: List<ColorAxis>, showsDots: Boolean, modifier: Modifier = Modifier) {
    val color = area.color
    val hasDots by rememberUpdatedState(showsDots)
    val painter = remember { OklabPainter() }
    val outline = colorOutline()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    var isPressed by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }

    /** How far the handle still is from its place, after a tap somewhere else. */
    val way = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val pressed by animateFloatAsState(if (isPressed) 1f else 0f, motion.fastSpatialSpec())
    // In a low window, as in landscape, some room beside it stays to scroll by.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Box(
        modifier.fillMaxWidth().height(min(height, window * 0.4f)).onSizeChanged {
            area.size = it.toSize()
        }.onFocusChanged { isFocused = it.isFocused }.onKeyEvent { event ->
            val direction = event.direction ?: return@onKeyEvent false
            if (event.type == KeyEventType.KeyDown) {
                area.move(direction * (area.size.width * KEY_STEP))
            }
            true
        }.focusable().pointerInput(area) {
            val ticks = Ticks(haptics)

            fun glide(from: Offset) {
                val jump = from - area.plan.place(color)
                scope.launch {
                    way.snapTo(jump)
                    way.animateTo(Offset.Zero, motion.fastSpatialSpec())
                }
            }
            awaitEachGesture {
                // Taken from the first touch on, or a drag would scroll the sheet or pull it down.
                val down = awaitFirstDown()
                down.consume()
                val before = area.plan.place(color) + way.value
                // In some areas a touch of the handle doesn't move it yet.
                val isHeld = area.isHandleHeld && (down.position - before).getDistance() <= HandleRadius.toPx()
                var offset = if (isHeld) before - down.position else Offset.Zero
                if (!isHeld) {
                    area.plan.pick(color, down.position)
                    glide(before)
                }
                ticks.start(axes)
                isPressed = true
                var isTap = true
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                        if (!change.pressed) {
                            // On the handle, only a dot that's clearly nearer than its middle.
                            val reach = if (isHeld) offset.getDistance() / 2 else DotTouch.toPx()
                            val dot = if (isTap && hasDots) area.plan.dots.nearest(down.position, reach) else null
                            if (dot != null) {
                                val from = area.plan.place(color) + way.value
                                color.set(dot.color)
                                glide(from)
                            }
                            break
                        }
                        change.consume()
                        if (isTap && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            isTap = false
                            // It moves from where it is.
                            if (isHeld) offset += down.position - change.position
                        }
                        if (!(isHeld && isTap) && change.position != change.previousPosition) {
                            area.plan.pick(color, change.position + offset)
                            ticks.move(axes)
                        }
                    }
                } finally {
                    isPressed = false
                }
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
                val plan = area.plan
                drawPath(plan.path, painter.brush(plan.gradient, size))
                // Half of it is outside and isn't drawn.
                drawPath(plan.path, plan.gradient.line(size, outline), style = Stroke(2.dp.toPx()), blendMode = BlendMode.SrcAtop)
            },
        )
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (hasDots) area.plan.dots.forEach { drawDot(it) }
                val place = area.plan.place(color) + way.value
                drawHandle(place, (HandleRadius * (1 + 0.25f * pressed)).toPx(), color.color)
                if (isFocused) {
                    drawCircle(Color.Black, (HandleRadius + 5.dp).toPx(), place, alpha = 0.5f, style = Stroke(4.dp.toPx()))
                    drawCircle(Color.White, (HandleRadius + 5.dp).toPx(), place, style = Stroke(2.dp.toPx()))
                }
                if (pressed > 0.01f) {
                    // Above the finger. At the top it stays nearer, or it would be cut off.
                    val top = (place.y - BubbleAbove.toPx()).coerceAtLeast(-BubbleOut.toPx())
                    val center = Offset(place.x.coerceIn(BubbleRadius.toPx(), size.width - BubbleRadius.toPx()), top)
                    drawBubble(place + (center - place) * pressed, (BubbleRadius * pressed).toPx(), place, color.color)
                }
            },
        )
        // They have no gestures, so that touches reach the area.
        Column(Modifier.fillMaxSize()) { axes.forEach { Box(Modifier.weight(1f).fillMaxWidth().axis(it)) } }
    }
}

private val KeyEvent.direction
    get() = when (key) {
        Key.DirectionLeft -> Offset(-1f, 0f)
        Key.DirectionRight -> Offset(1f, 0f)
        Key.DirectionUp -> Offset(0f, -1f)
        Key.DirectionDown -> Offset(0f, 1f)
        else -> null
    }

private fun Modifier.axis(axis: ColorAxis) = semantics {
    contentDescription = axis.name
    stateDescription = axis.text()
    progressBarRangeInfo = ProgressBarRangeInfo(axis.value().coerceIn(0f, 1f), 0f..1f)
    setProgress {
        axis.change(it.coerceIn(0f, 1f))
        true
    }
}

/** The nearest one within [reach]. One that's about to go doesn't count. */
private fun List<Dot>.nearest(place: Offset, reach: Float): Dot? =
    filter { it.strength >= LEAST_DOT && (it.place - place).getDistance() <= reach }.minByOrNull { (it.place - place).getDistance() }

/** Its own color in a white ring and a dark one, so that it shows on every color. */
private fun DrawScope.drawDot(dot: Dot) {
    // Not fainter from the start, as a large one that lets other colors through looks like a stain.
    val scale = dot.strength.coerceAtLeast(LEAST_DOT)
    val alpha = ((dot.strength - GONE_DOT) / (LEAST_DOT - GONE_DOT)).coerceAtMost(1f)
    drawCircle(Color.Black, (DotRadius + 1.dp).toPx() * scale, dot.place, alpha = 0.5f * alpha)
    drawCircle(Color.White, DotRadius.toPx() * scale, dot.place, alpha = alpha)
    drawCircle(dot.color, (DotRadius - 1.5.dp).toPx() * scale, dot.place, alpha = alpha)
}

/** The color in a white ring, with a shadow, so that it shows on every color. */
private fun DrawScope.drawHandle(center: Offset, radius: Float, color: Color) {
    if (radius <= 0f) return
    val shadow = 6.dp.toPx()
    val below = center + Offset(0f, 1.dp.toPx())
    drawCircle(
        Brush.radialGradient(
            (radius - shadow).coerceAtLeast(0f) / (radius + shadow) to Color.Black.copy(alpha = 0.4f),
            1f to Color.Transparent,
            center = below,
            radius = radius + shadow,
        ),
        radius + shadow,
        below,
    )
    // The shadow alone is too faint for the ring on white.
    drawCircle(Color.Black, radius + 1.dp.toPx(), center, alpha = 0.5f)
    drawCircle(Color.White, radius, center)
    drawCircle(color, radius - 4.dp.toPx(), center)
}

/** A handle with a tip towards the real one at [handle], so that it doesn't look like another one. */
private fun DrawScope.drawBubble(center: Offset, radius: Float, handle: Offset, color: Color) {
    val way = handle - center
    val distance = way.getDistance()
    val tip = distance - (HandleRadius * 1.25f - 2.dp).toPx()
    drawHandle(center, radius, color)
    if (radius <= 4.dp.toPx() || tip <= radius) return
    val towards = way / distance
    val beside = Offset(-towards.y, towards.x)
    // Where lines from the tip touch the circle.
    val along = radius * radius / tip
    val out = sqrt(radius * radius - along * along)
    val drop = Path().apply {
        (center + towards * along + beside * out).let { moveTo(it.x, it.y) }
        (center + towards * tip).let { lineTo(it.x, it.y) }
        (center + towards * along - beside * out).let { lineTo(it.x, it.y) }
        close()
    }
    drawPath(drop, Color.White)
    drawCircle(color, radius - 4.dp.toPx(), center)
}

/** Ticks as Android's sliders have them: a light one each time an axis passes another part of its way, and a clear one at its ends. */
internal class Ticks(private val haptics: HapticFeedback) {
    private var last = emptyList<Int>()

    fun start(axes: List<ColorAxis>) {
        last = axes.map(::part)
    }

    fun move(axes: List<ColorAxis>) {
        val parts = axes.map(::part)
        val moved = parts.indices.filter { parts[it] != last.getOrNull(it) }
        last = parts
        when {
            moved.isEmpty() -> return
            moved.any { parts[it] == 0 || parts[it] == PARTS } -> haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            else -> haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }

    private fun part(axis: ColorAxis) = when (val value = axis.value()) {
        0f -> 0
        1f -> PARTS
        else -> (value * PARTS).toInt().coerceIn(1, PARTS - 1)
    }

    private companion object {
        const val PARTS = 24
    }
}

/**
 * The line around colors, by the luminance of what's inside it. Dark and light ones would run into the sheet, so it has 3:1 itself where
 * they have less.
 */
@Composable
internal fun colorOutline(): (Float) -> Color {
    val soft = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val strong = MaterialTheme.colorScheme.outline
    val sheet = MaterialTheme.colorScheme.surfaceContainerLow.luminance()
    return remember(soft, strong, sheet) { { if (contrast(it, sheet) < 3) strong else soft } }
}

/** The colors of the line around an area, which go with the lightness: a gray's luminance is that cubed. */
private fun OklabGradient.line(size: Size, outline: (Float) -> Color): Brush {
    fun at(x: Float, y: Float) = outline(lab(x, y).lightness.coerceIn(0f, 1f).pow(3))
    val parts = List(OUTLINE_STOPS) { it / (OUTLINE_STOPS - 1f) }
    return if (lab(0f, 0f).lightness == lab(size.width, 0f).lightness) {
        Brush.verticalGradient(parts.map { at(0f, size.height * it) }, endY = size.height)
    } else {
        Brush.horizontalGradient(parts.map { at(size.width * it, 0f) }, endX = size.width)
    }
}

private const val OUTLINE_STOPS = 33
private val HandleRadius = 16.dp
private val DotRadius = 5.dp

/** How far from its middle a tap still picks it. More would leave too little of the field to tap. */
private val DotTouch = 16.dp
private val BubbleRadius = 32.dp
private val BubbleAbove = 80.dp
private val BubbleOut = 36.dp

/** How far an arrow key goes, in parts of the width. */
private const val KEY_STEP = 0.02f
