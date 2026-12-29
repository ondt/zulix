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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.toSize
import dev.ondt.zulix.ui.theme.Lab
import dev.ondt.zulix.ui.theme.Oklch
import dev.ondt.zulix.ui.theme.contrast
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** What an area shows at its present size and color, and where in it a color is. */
internal interface FieldPlan {
    val gradient: OklabGradient

    /** The colors that sRGB has, or null if they fill the area. */
    val edge: Path?

    fun place(color: PickedColor): Offset

    fun pick(color: PickedColor, at: Offset)

    /** What the area shows that comes nearest to a color, or null if it has no place there. */
    fun shown(lab: Lab): Lab?

    /** Where that is. */
    fun place(shown: Lab): Offset
}

/** One of the web app's colors, with its place in OKLab. */
private class StandardColor(val color: Color, val lab: Lab)

private val StandardColors by lazy { ChannelPalette.flatten().mapNotNull(::hexColor).map { StandardColor(it, Oklch.lab(it)) } }

/** The mark of a [StandardColor]: how large it is, from 0 to 1 with the smallest at [LEAST_DOT], tells how near that is to the color at its place. */
private class Dot(val color: Color, val place: Offset, val strength: Float)

private fun FieldPlan.dots(): List<Dot> = StandardColors.mapNotNull { standard ->
    val shown = shown(standard.lab) ?: return@mapNotNull null
    val strength = dotStrength(standard, shown)
    if (strength > GONE_DOT) Dot(standard.color, place(shown), strength) else null
}

private fun dotStrength(standard: StandardColor, shown: Lab) = (2 - 2 * standard.lab.differenceTo(shown) / DOT_REACH).coerceAtMost(1f)

/** Whether [PlanePicker] has any dot at a [lightness]. The other areas always have some: a gray is in every hue. */
internal fun hasDots(lightness: Float) = StandardColors.any { dotStrength(it, planeShown(lightness, it.lab)) > GONE_DOT }

/** How different in OKLab the color at a dot's place may be. From half of it on, the dot gets smaller, and fades quickly at the end. */
private const val DOT_REACH = 0.1f
private const val LEAST_DOT = 0.4f
private const val GONE_DOT = 0.3f

/** The plan of an area and its dots, worked out again only for another [cut] or size, as that takes longer than drawing them. */
private class FieldPlans(private val cut: () -> Float, private val plan: (cut: Float, size: Size) -> FieldPlan) {
    private class Kept(val cut: Float, val size: Size, val plan: FieldPlan) {
        val dots by lazy(LazyThreadSafetyMode.NONE) { plan.dots() }
    }

    private var kept: Kept? = null

    private fun at(size: Size): Kept {
        // Read each time, so that whoever draws it draws again when it changes.
        val cut = cut()
        return kept?.takeIf { it.cut == cut && it.size == size } ?: Kept(cut, size, plan(cut, size)).also { kept = it }
    }

    fun plan(size: Size) = at(size).plan

    fun dots(size: Size) = at(size).dots
}

/** What of a color changes, from 0 to 1. */
internal class ColorAxis(val name: String, val value: () -> Float, val text: () -> String, val change: (Float) -> Unit)

/**
 * An area of colors with a handle that follows the finger, and a bubble above it, which the finger doesn't cover. [plan] gets its
 * size and the [cut], the one value of the color that changes what the area shows. The web app's colors are dots on it, and a tap on one picks exactly that color. For TalkBack it's one slider for each of the
 * two [axes], and arrow keys move it too.
 */
@Composable
internal fun ColorField(
    color: PickedColor,
    height: Dp,
    axes: List<ColorAxis>,
    cut: () -> Float,
    plan: (cut: Float, size: Size) -> FieldPlan,
    modifier: Modifier = Modifier,
) {
    val now by rememberUpdatedState(remember(cut, plan) { FieldPlans(cut, plan) })
    val painter = remember { OklabPainter() }
    val outline = colorOutline()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    var isPressed by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    var area by remember { mutableStateOf(IntSize.Zero) }

    /** How far the handle still is from its place, after a tap somewhere else. */
    val way = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val pressed by animateFloatAsState(if (isPressed) 1f else 0f, motion.fastSpatialSpec())
    // In a low window, as in landscape, some room beside it stays to scroll by.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Box(
        modifier.fillMaxWidth().height(min(height, window * 0.4f)).onSizeChanged {
            area = it
        }.onFocusChanged { isFocused = it.isFocused }.onKeyEvent { event ->
            val direction = event.direction ?: return@onKeyEvent false
            if (event.type == KeyEventType.KeyDown) {
                val field = now.plan(area.toSize())
                field.pick(color, field.place(color) + direction * (area.width * KEY_STEP))
            }
            true
        }.focusable().pointerInput(color) {
            val ticks = Ticks(haptics)

            fun glide(from: Offset) {
                val jump = from - now.plan(size.toSize()).place(color)
                scope.launch {
                    way.snapTo(jump)
                    way.animateTo(Offset.Zero, motion.fastSpatialSpec())
                }
            }
            awaitEachGesture {
                // Taken from the first touch on, or a drag would scroll the sheet or pull it down.
                val down = awaitFirstDown()
                down.consume()
                val before = now.plan(size.toSize()).place(color) + way.value
                now.plan(size.toSize()).pick(color, down.position)
                glide(before)
                ticks.start(axes)
                isPressed = true
                var isTap = true
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                        if (!change.pressed) {
                            val dot = if (isTap) now.dots(size.toSize()).nearest(down.position, DotTouch.toPx()) else null
                            if (dot != null) {
                                val from = now.plan(size.toSize()).place(color) + way.value
                                color.set(dot.color)
                                glide(from)
                            }
                            break
                        }
                        change.consume()
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) isTap = false
                        now.plan(size.toSize()).pick(color, change.position)
                        ticks.move(axes)
                    }
                } finally {
                    isPressed = false
                }
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
                val field = now.plan(size)
                val brush = painter.brush(field.gradient, size)
                val edge = field.edge
                if (edge == null) {
                    drawRoundRect(brush, cornerRadius = CornerRadius(FieldCorner.toPx()))
                } else {
                    drawPath(edge, brush)
                }
                // Half of it is outside and isn't drawn. The colors are as light at one height, and a gray's luminance is that cubed.
                val line = Stroke(2.dp.toPx())
                val around = Brush.verticalGradient(
                    List(OUTLINE_STOPS) { outline(field.gradient.lab(0f, size.height * it / (OUTLINE_STOPS - 1)).lightness.pow(3)) },
                    endY = size.height,
                )
                if (edge == null) {
                    drawRoundRect(around, cornerRadius = CornerRadius(FieldCorner.toPx()), style = line, blendMode = BlendMode.SrcAtop)
                } else {
                    drawPath(edge, around, style = line, blendMode = BlendMode.SrcAtop)
                }
            },
        )
        Box(
            Modifier.fillMaxSize().drawBehind {
                now.dots(size).forEach { drawDot(it) }
                val place = now.plan(size).place(color) + way.value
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

/** The closed line through [points], fitted into the [size] with evenly round corners. [fit] says where a point of the same coordinates is then. */
internal class RoundOutline(points: List<Offset>, size: Size, radius: Float, keepsRatio: Boolean) {
    private val line: List<Offset>
    val path = Path()
    val fit: Fit

    init {
        val first = Fit.of(points, size, keepsRatio)
        val even = evenlySpaced(points.map(first::place), OUTLINE_POINTS)
        val length = even.indices.sumOf { (even[(it + 1) % even.size] - even[it]).getDistance().toDouble() }.toFloat()
        var round = even
        // The average of what's around each point, twice, leaves straight parts straight and bends corners.
        repeat(2) { round = averaged(round, (radius / length * even.size).toInt()) }
        val second = Fit.of(round, size, keepsRatio)
        line = round.map(second::place)
        line.forEachIndexed { index, point -> if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y) }
        path.close()
        fit = Fit(
            first.scaleX * second.scaleX,
            first.scaleY * second.scaleY,
            Offset(first.start.x * second.scaleX, first.start.y * second.scaleY) + second.start,
        )
    }

    /** The colors in the corners that the round line cuts off are on that line, or their handle would be beside the field. */
    fun place(point: Offset): Offset {
        val place = fit.place(point)
        val (isInside, nearest) = beside(place)
        return if (isInside) place else nearest
    }

    /** Whether a [place] in pixels is inside, and the nearest one on the line. */
    private fun beside(place: Offset): Pair<Boolean, Offset> {
        var isInside = false
        var nearest = place
        var least = Float.MAX_VALUE
        for (index in line.indices) {
            val from = line[index]
            val to = line[(index + 1) % line.size]
            if (from.y > place.y != to.y > place.y && place.x < from.x + (place.y - from.y) / (to.y - from.y) * (to.x - from.x)) {
                isInside = !isInside
            }
            val way = to - from
            val part =
                ((place - from).let { it.x * way.x + it.y * way.y } / way.getDistanceSquared().coerceAtLeast(0.001f)).coerceIn(0f, 1f)
            val on = from + way * part
            val distance = (place - on).getDistanceSquared()
            if (distance < least) {
                least = distance
                nearest = on
            }
        }
        return isInside to nearest
    }
}

/** From some coordinates to pixels. */
internal class Fit(val scaleX: Float, val scaleY: Float, val start: Offset) {
    fun place(point: Offset) = Offset(start.x + point.x * scaleX, start.y + point.y * scaleY)

    fun point(place: Offset) = Offset((place.x - start.x) / scaleX, (place.y - start.y) / scaleY)

    companion object {
        fun of(points: List<Offset>, size: Size, keepsRatio: Boolean): Fit {
            val left = points.minOf { it.x }
            val top = points.minOf { it.y }
            val width = points.maxOf { it.x } - left
            val height = points.maxOf { it.y } - top
            val x = size.width / width
            val y = size.height / height
            val scaleX = if (keepsRatio) min(x, y) else x
            val scaleY = if (keepsRatio) min(x, y) else y
            return Fit(
                scaleX,
                scaleY,
                Offset((size.width - width * scaleX) / 2 - left * scaleX, -top * scaleY),
            )
        }
    }
}

private fun evenlySpaced(points: List<Offset>, count: Int): List<Offset> {
    val lengths = points.indices.map { (points[(it + 1) % points.size] - points[it]).getDistance() }
    val step = lengths.sum() / count
    var line = 0
    var before = 0f
    return List(count) {
        val at = it * step
        while (line < points.size - 1 && before + lengths[line] < at) before += lengths[line++]
        val part = if (lengths[line] == 0f) 0f else ((at - before) / lengths[line]).coerceIn(0f, 1f)
        lerp(points[line], points[(line + 1) % points.size], part)
    }
}

private fun averaged(points: List<Offset>, around: Int): List<Offset> {
    val count = points.size
    var sum = Offset.Zero
    for (index in -around..around) sum += points[index.mod(count)]
    return List(count) {
        val average = sum / (2f * around + 1)
        sum += points[(it + around + 1) % count] - points[(it - around).mod(count)]
        average
    }
}

private const val OUTLINE_POINTS = 240
private const val OUTLINE_STOPS = 17
private val FieldCorner = 28.dp
private val HandleRadius = 16.dp
private val DotRadius = 5.dp

/** How far from its middle a tap still picks it. More would leave too little of the field to tap. */
private val DotTouch = 16.dp
private val BubbleRadius = 32.dp
private val BubbleAbove = 80.dp
private val BubbleOut = 36.dp

/** How far an arrow key goes, in parts of the width. */
private const val KEY_STEP = 0.02f
