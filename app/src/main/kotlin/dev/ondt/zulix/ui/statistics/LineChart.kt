package dev.ondt.zulix.ui.statistics

import android.icu.text.CompactDecimalFormat
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.core.statistics.Points
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/** One line of a chart. */
internal class ChartLine(val color: Color, val points: Points)

/**
 * [lines] over the same days, from zero up, with a few labels at the axes. A tap, a finger held or one moved sideways chooses the
 * point there, whose index [selected] has, and a tap on that one chooses none again. A single line has its area shaded.
 * With [isLastPartial] the way to the last point is dashed, as its number still grows.
 *
 * TalkBack reads [description] and [value], and steps through the points as on a slider, with none chosen after the last one.
 */
@Composable
internal fun LineChart(
    lines: List<ChartLine>,
    /** What each line has a number for, also if there's no line. */
    days: Points,
    dateLabel: (index: Int) -> String,
    selected: () -> Int?,
    onSelect: (Int?) -> Unit,
    description: String,
    value: String,
    modifier: Modifier = Modifier,
    isLastPartial: Boolean = false,
    /** Whether the numbers only change little from one point to the next. */
    isSmooth: Boolean = false,
) {
    val size = days.size
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val pointer = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val frame = remember(lines, days, measurer, style, density) {
        with(density) { ChartFrame(lines, size, dateLabel, measurer, style, LabelGap.toPx(), DotRadius.toPx() + DotRing.toPx()) }
    }
    val select by rememberUpdatedState(onSelect)
    val chosen by rememberUpdatedState(selected)
    Spacer(
        modifier.fillMaxWidth().height(ChartHeight + with(density) { frame.outside.toDp() })
            .semantics {
                contentDescription = description
                stateDescription = value
                if (size > 1) {
                    progressBarRangeInfo = ProgressBarRangeInfo((chosen() ?: size).toFloat(), 0f..size.toFloat(), size - 1)
                    setProgress { target ->
                        val from = chosen() ?: size
                        val nearest = target.roundToInt()
                        // A step may be too small to get to the next point.
                        val to = (if (nearest == from) from + sign(target - from).toInt() else nearest).coerceIn(0, size)
                        if (to != from) select(to.takeIf { it < size })
                        to != from
                    }
                }
            }
            .pointerInput(frame) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun choose(x: Float) = frame.indexAt(x, this.size.width.toFloat())
                    var isOurs = false
                    var restsUntil = viewConfiguration.longPressTimeoutMillis
                    while (true) {
                        val event = if (isOurs) awaitPointerEvent() else withTimeoutOrNull(restsUntil) { awaitPointerEvent() }
                        if (event == null) {
                            isOurs = true
                            select(choose(down.position.x))
                            continue
                        }
                        val change = event.changes.find { it.id == down.id } ?: break
                        if (change.changedToUpIgnoreConsumed()) {
                            if (!isOurs && !change.isConsumed) select(choose(change.position.x).takeIf { it != chosen() })
                            change.consume()
                            break
                        }
                        // A finger never rests entirely, so moving a little doesn't begin the time again.
                        restsUntil = viewConfiguration.longPressTimeoutMillis - (change.uptimeMillis - down.uptimeMillis)
                        val moved = change.position - down.position
                        if (!isOurs) {
                            // The page scrolls.
                            if (change.isConsumed || (abs(moved.y) > viewConfiguration.touchSlop && abs(moved.y) >= abs(moved.x))) break
                            isOurs = abs(moved.x) > viewConfiguration.touchSlop
                        }
                        if (isOurs) {
                            change.consume()
                            select(choose(change.position.x))
                        }
                    }
                }
            }
            .drawWithCache {
                val plot = frame.plot(this.size)
                // Thinner where lines up and down have hardly any room, or they would be one filled block.
                val width = LineWidth.toPx() / if (!isSmooth && size * LineWidth.toPx() * 2 > plot.width) 2 else 1
                val isDashed = isLastPartial && size > 1
                val drawn = lines.map { it.color to frame.path(it, plot, bucket = width, withLast = !isDashed) }
                val area = drawn.singleOrNull()?.takeIf { size > 1 }?.let { (color, path) ->
                    color.copy(alpha = 0.1f) to Path().apply {
                        addPath(path)
                        frame.offset(lines.single(), size - 1, plot).let { lineTo(it.x, it.y) }
                        lineTo(plot.right, plot.bottom)
                        lineTo(plot.left, plot.bottom)
                        close()
                    }
                }
                val stroke = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                onDrawBehind {
                    for ((label, value) in frame.values) {
                        val y = frame.y(value, plot)
                        drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
                        drawText(label, topLeft = Offset(plot.left - frame.gap - label.size.width, y - label.size.height / 2f))
                    }
                    for ((label, left) in frame.dates(plot)) drawText(label, topLeft = Offset(left, plot.bottom + frame.gap))
                    area?.let { (color, path) -> drawPath(path, color) }
                    for ((color, path) in drawn) drawPath(path, color, style = stroke)
                    if (isDashed) {
                        for (line in lines) {
                            val (from, to) = listOf(size - 2, size - 1).map { frame.offset(line, it, plot) }
                            drawLine(line.color, from, to, width, pathEffect = dashes)
                        }
                    }
                    // A line needs two points.
                    if (size == 1) for (line in lines) drawCircle(line.color, DotRadius.toPx(), frame.offset(line, 0, plot))
                }
            }
            // Apart from the rest, which needn't be drawn again as it moves.
            .drawBehind {
                val index = selected()?.takeIf { it < size } ?: return@drawBehind
                val plot = frame.plot(this.size)
                val x = frame.x(index, plot)
                drawLine(pointer, Offset(x, plot.top), Offset(x, plot.bottom), 1.dp.toPx())
                for (line in lines) {
                    val at = frame.offset(line, index, plot)
                    drawCircle(surface, (DotRadius + DotRing).toPx(), at)
                    drawCircle(line.color, DotRadius.toPx(), at)
                }
            },
    )
}

/** Where everything in a chart is. The labels are measured once, and take their room from the plot. */
private class ChartFrame(
    lines: List<ChartLine>,
    private val size: Int,
    dateLabel: (Int) -> String,
    measurer: TextMeasurer,
    style: TextStyle,
    val gap: Float,
    /** What a dot at the edge needs. */
    private val edge: Float,
) {
    private val step = stepFor(lines.maxOfOrNull { line -> line.points.values.maxOrNull() ?: 0 } ?: 0)
    private val top = step * ceilDiv(lines.maxOfOrNull { line -> line.points.values.maxOrNull() ?: 0 } ?: 0, step).coerceAtLeast(1)

    /** The labels of the lines across, with their values. */
    val values: List<Pair<TextLayoutResult, Long>> =
        (0..top / step).map { measurer.measure(shortCount(it * step, top), style) to it * step }
    private val labels: List<Pair<Int, TextLayoutResult>> =
        listOf(0, (size - 1) / 2, size - 1).filter { it >= 0 }.distinct().map { it to measurer.measure(dateLabel(it), style, maxLines = 1) }
    private val labelWidth = values.maxOf { it.first.size.width }
    private val labelHeight = values.first().first.size.height

    /** How much higher than the plot the chart is. */
    val outside: Float = labelHeight / 2f + gap + labelHeight

    fun plot(size: Size) = Rect(labelWidth + gap, labelHeight / 2f, size.width - edge, size.height - gap - labelHeight)

    fun x(index: Int, plot: Rect) = if (size <= 1) plot.center.x else plot.left + plot.width * index / (size - 1)

    fun y(value: Long, plot: Rect) = plot.bottom - (plot.height * (value.toDouble() / top)).toFloat()

    fun offset(line: ChartLine, index: Int, plot: Rect) = Offset(x(index, plot), y(line.points.values[index], plot))

    fun indexAt(x: Float, width: Float): Int {
        val plot = plot(Size(width, 0f))
        if (size <= 1) return 0
        return ((x - plot.left) / plot.width * (size - 1)).roundToInt().coerceIn(0, size - 1)
    }

    /** The first and last dates, each within the plot, and the one between them if it fits. */
    fun dates(plot: Rect): List<Pair<TextLayoutResult, Float>> {
        val placed = labels.map { (index, label) ->
            val width = label.size.width
            label to (x(index, plot) - width / 2f).coerceIn(plot.left, (plot.right - width).coerceAtLeast(plot.left))
        }
        fun overlaps(first: Int, second: Int) = placed[first].second + placed[first].first.size.width + gap > placed[second].second
        return when {
            placed.size == 3 && (overlaps(0, 1) || overlaps(1, 2)) -> listOf(placed[0], placed[2]).takeUnless { overlaps(0, 2) }
                ?: placed.takeLast(1)

            placed.size == 2 && overlaps(0, 1) -> placed.takeLast(1)

            else -> placed
        }
    }

    /** With more points than [bucket] pixels have room for, only the lowest and the highest of each such part are drawn. */
    fun path(line: ChartLine, plot: Rect, bucket: Float, withLast: Boolean): Path {
        val points = line.points.values
        val inBucket = ceil(points.size / (plot.width / bucket).coerceAtLeast(1f)).toInt()
        val path = Path()
        fun add(index: Int) = offset(line, index, plot).let { if (path.isEmpty) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
        if (inBucket <= 2) {
            points.indices.forEach { if (withLast || it < points.lastIndex) add(it) }
            return path
        }
        add(0)
        for (start in 1..<points.lastIndex step inBucket) {
            val part = start..<minOf(start + inBucket, points.lastIndex)
            val lowest = part.minBy { points[it] }
            val highest = part.maxBy { points[it] }
            add(minOf(lowest, highest))
            if (lowest != highest) add(maxOf(lowest, highest))
        }
        add(if (withLast) points.lastIndex else points.lastIndex - 1)
        return path
    }
}

/** Between the lines across: 1, 2 or 5 with zeros, so that there are at most four of them above zero. */
private fun stepFor(highest: Long): Long {
    val least = highest / 4.0
    if (least <= 1) return 1
    val power = 10.0.pow(floor(log10(least)))
    return (listOf(1, 2, 5, 10).first { it * power >= least } * power).toLong()
}

private fun ceilDiv(value: Long, by: Long) = (value + by - 1) / by

/** In full, or in English, as all texts, such as "20K" if the axis goes up to [highest] or if that's this number itself. */
internal fun shortCount(count: Long, highest: Long = count, digits: Int = 2): String = if (highest < 10_000) {
    NumberFormat.getIntegerInstance().format(count)
} else {
    CompactDecimalFormat.getInstance(Locale.ENGLISH, CompactDecimalFormat.CompactStyle.SHORT).apply {
        maximumSignificantDigits = digits
    }
        .format(count)
}

private val ChartHeight = 160.dp
private val LabelGap = 8.dp
private val LineWidth = 2.dp
private val DotRadius = 4.dp
private val DotRing = 2.dp
