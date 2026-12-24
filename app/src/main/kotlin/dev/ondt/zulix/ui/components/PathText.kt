package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * "# channel > topic" as one text that wraps, as in the web app: the channel's symbol in its color, its quieter name, a
 * chevron, and [end], which is the topic or what's shown of the channel. Without an [end] it's the channel alone.
 *
 * In [maxLines] lines, the start of [end] always shows: the channel's name is cut short once it would take the last of
 * them too, or once it's wider than [maxChannelWidth]. Then [end] is cut. The [mark], such as of a followed topic, comes
 * right behind the last word, or behind the "…" of what's cut, but never goes away and never to a line of its own.
 *
 * Text can't measure what it cuts, so this lays the text out itself and draws it, with the symbols placed in it.
 */
@Composable
fun PathText(
    channel: Channel?,
    end: AnnotatedString?,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current,
    channelWeight: FontWeight = FontWeight.Normal,
    channelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    endWeight: FontWeight = FontWeight.Medium,
    endStyle: FontStyle? = null,
    maxChannelWidth: Dp = Dp.Unspecified,
    /** Puts [end] on lines of its own below the channel's one, unless all of it fits on that. */
    splits: Boolean = false,
    mark: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val symbol = with(density) { 18.sp.toDp() }
    val chevron = with(density) { 16.sp.toDp() }
    val markSize = markSize
    val name = channel?.name ?: stringResource(R.string.unknown_channel)
    val archived = if (channel?.isArchived == true) stringResource(R.string.archived_mark) else null
    val measurer = rememberTextMeasurer()
    val color = style.color.takeOrElse { LocalContentColor.current }
    val path = remember(
        name, archived, end, maxLines, style, channelWeight, channelColor, endWeight, endStyle, maxChannelWidth, splits, density,
        color, colors.onSurfaceVariant, mark != null,
    ) {
        Path(
            name,
            archived,
            end?.withoutBreakAfterCheck(),
            SpanStyle(channelColor, fontWeight = channelWeight),
            SpanStyle(colors.onSurfaceVariant),
            SpanStyle(color, fontWeight = endWeight, fontStyle = endStyle),
            style,
            maxLines,
            with(density) { if (maxChannelWidth.isSpecified) maxChannelWidth.roundToPx() else Constraints.Infinity },
            splits,
            // Spaces that don't break are around them. The first gets a little more.
            with(density) { slot((symbol + 2.dp).toSp(), symbol.toSp()) },
            with(density) { slot(chevron.toSp(), chevron.toSp()) },
            if (mark == null) null else with(density) { slot(markSize.toSp(), markSize.toSp()) },
            measurer,
        )
    }
    val drawing = remember { Drawing() }
    Layout(
        content = {
            ChannelIcon(channel, size = symbol)
            if (end != null) AppIcon(R.drawable.ic_symbol_chevron_right, size = chevron, tint = colors.onSurfaceVariant)
            if (mark != null) Box { mark() }
        },
        modifier = modifier
            // One text: of several, only the first gets to TalkBack.
            .semantics { text = AnnotatedString(listOfNotNull(listOfNotNull(name, archived).joinToString(" "), end?.text).joinToString()) }
            .drawBehind { drawing.text?.let { drawText(it) } },
        measurePolicy = remember(path) { PathMeasurePolicy(path, drawing) },
    )
}

/** Two fit in a top bar of the usual height, which large text makes higher. */
val barTitleLines: Int @Composable get() = if (isLargeFont()) 3 else 2

/** The title of a top bar about a channel: "# channel", or "# channel > Unresolved" with how what's below is filtered. */
@Composable
fun ChannelBarTitle(channel: Channel?, modifier: Modifier = Modifier, filters: String = "") {
    // Not known yet.
    if (channel == null) return
    PathText(
        channel,
        filters.takeIf { it.isNotEmpty() }?.let(::AnnotatedString),
        modifier,
        maxLines = barTitleLines,
        style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.primary),
        channelWeight = if (filters.isEmpty()) FontWeight.Medium else FontWeight.Normal,
        channelColor = if (filters.isEmpty()) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
        splits = isLargeFont(),
    )
}

private class Drawing {
    var text by mutableStateOf<TextLayoutResult?>(null)
}

private class PathMeasurePolicy(private val path: Path, private val drawing: Drawing) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val text = path.fit(constraints.maxWidth)
        drawing.text = text
        val slots = measurables.map { it.measure(Constraints()) }
        val width = text.size.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = text.size.height.coerceIn(constraints.minHeight, constraints.maxHeight)
        val baselines =
            mapOf<AlignmentLine, Int>(FirstBaseline to text.firstBaseline.roundToInt(), LastBaseline to text.lastBaseline.roundToInt())
        return layout(width, height, baselines) {
            slots.forEachIndexed { index, slot ->
                // Without a place if it's in what was cut.
                val place = text.placeholderRects.getOrNull(index) ?: return@forEachIndexed
                slot.place(place.left.roundToInt(), (place.center.y - slot.height / 2f).roundToInt())
            }
        }
    }

    // The library's own would measure as above, which draws the text for the wrong width.
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = path.minWidth

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = path.maxWidth

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = path.fit(width).size.height

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) = path.fit(width).size.height
}

/** A resolved topic's check stays on the line of the name's first word. */
private fun AnnotatedString.withoutBreakAfterCheck(): AnnotatedString {
    if (!text.startsWith(RESOLVED_TOPIC_PREFIX) || length <= RESOLVED_TOPIC_PREFIX.length) return this
    val original = this
    return buildAnnotatedString {
        append(original.subSequence(0, RESOLVED_TOPIC_PREFIX.length - 1))
        append('\u00A0')
        append(original.subSequence(RESOLVED_TOPIC_PREFIX.length, original.length))
    }
}

/** The room for a symbol in the text. */
private fun slot(width: TextUnit, height: TextUnit) = Placeholder(width, height, PlaceholderVerticalAlign.TextCenter)

/** The texts a [PathText] is made of, and how much of them fits. */
private class Path(
    private val name: String,
    private val archived: String?,
    private val end: AnnotatedString?,
    private val nameStyle: SpanStyle,
    private val archivedStyle: SpanStyle,
    private val endStyle: SpanStyle,
    private val style: TextStyle,
    private val maxLines: Int,
    private val maxNameWidth: Int,
    private val splits: Boolean,
    private val symbol: Placeholder,
    private val chevron: Placeholder,
    private val mark: Placeholder?,
    private val measurer: TextMeasurer,
) {
    private var width = -1
    private var fitted: TextLayoutResult? = null

    /** The same again for the same [maxWidth]. */
    fun fit(maxWidth: Int): TextLayoutResult = fitted?.takeIf { width == maxWidth } ?: cutFor(maxWidth).also {
        width = maxWidth
        fitted = it
    }

    val maxWidth by lazy(LazyThreadSafetyMode.NONE) { text(name, end).measure(Constraints.Infinity).size.width }

    val minWidth by lazy(LazyThreadSafetyMode.NONE) {
        ceil(text(name, end).measure(Constraints.Infinity).multiParagraph.intrinsics.minIntrinsicWidth).toInt()
    }

    private fun cutFor(maxWidth: Int): TextLayoutResult {
        var isSplit = false
        fun fits(name: String, end: AnnotatedString?, lines: Int = maxLines) =
            !text(name, end, isSplit).measure(maxWidth, lines).hasVisualOverflow

        val short = if (maxNameWidth == Constraints.Infinity) name else longest(name.length, name::cut) { nameWidth(it) <= maxNameWidth }
        var whole = text(short, end).measure(maxWidth)
        if (splits && end != null && whole.lineCount > 1) {
            isSplit = true
            whole = text(short, end, isSplit).measure(maxWidth)
        }
        if (!whole.hasVisualOverflow) return whole
        if (end == null) return text(longest(short.length, short::cut) { fits(it, null) }, null).measure(maxWidth)
        // The last line is for what comes after the channel.
        val channel = longest(short.length, short::cut) { fits(it, NOTHING, if (isSplit) 1 else (maxLines - 1).coerceAtLeast(1)) }
        // Without a mark, the text can cut its end itself.
        if (mark == null) return text(channel, end, isSplit).measure(maxWidth, overflow = TextOverflow.Ellipsis)
        return text(channel, longest(end.length, end::cut) { fits(channel, it) }, isSplit).measure(maxWidth)
    }

    private fun nameWidth(name: String) =
        measurer.measure(AnnotatedString(name, nameStyle), style, maxLines = 1, softWrap = false).size.width

    private class Slotted(val text: AnnotatedString, val slots: List<AnnotatedString.Range<Placeholder>>)

    private fun Slotted.measure(maxWidth: Int, maxLines: Int = this@Path.maxLines, overflow: TextOverflow = TextOverflow.Clip) =
        measurer.measure(text, style, overflow, maxLines = maxLines, placeholders = slots, constraints = Constraints(maxWidth = maxWidth))

    /** The spaces that don't break keep each symbol on the line of the word beside it. */
    private fun text(name: String, end: AnnotatedString?, isSplit: Boolean = false): Slotted {
        val slots = mutableListOf<AnnotatedString.Range<Placeholder>>()
        val text = buildAnnotatedString {
            fun append(slot: Placeholder) {
                slots += AnnotatedString.Range(slot, length, length + 1)
                append(SLOT)
            }
            append(symbol)
            append(NO_BREAK)
            withStyle(nameStyle) { append(name) }
            if (archived != null) {
                withStyle(archivedStyle) {
                    // Its dot ends a line rather than starting one.
                    append(NO_BREAK)
                    append(archived)
                }
            }
            if (end != null) {
                append(NO_BREAK)
                append(chevron)
                if (end !== NOTHING) append(if (isSplit) '\n' else ' ')
                withStyle(endStyle) { append(end) }
            }
            if (mark != null && end !== NOTHING) {
                append(NO_BREAK)
                append(mark)
            }
        }
        return Slotted(text, slots)
    }

    private companion object {
        /** Measures the channel with its chevron. */
        val NOTHING = AnnotatedString("")
        const val NO_BREAK = '\u00A0'
        const val SLOT = '\uFFFD'
    }
}

/** The longest [cut] of something [length] long that [fits]: all of it if that does, and one character if nothing does. */
private inline fun <T> longest(length: Int, cut: (Int) -> T, fits: (T) -> Boolean): T {
    val whole = cut(length)
    if (length <= 1 || fits(whole)) return whole
    var low = 1
    var high = length - 1
    while (low < high) {
        val middle = (low + high + 1) / 2
        if (fits(cut(middle))) low = middle else high = middle - 1
    }
    return cut(low)
}

private fun String.cut(length: Int) = if (length >= this.length) this else take(whole(length)).trimEnd() + ELLIPSIS

private fun AnnotatedString.cut(length: Int): AnnotatedString {
    if (length >= this.length) return this
    val kept = text.take(text.whole(length)).trimEnd().length
    return subSequence(0, kept) + AnnotatedString(ELLIPSIS)
}

/** Not between the two halves of a character. */
private fun String.whole(length: Int) = if (Character.isLowSurrogate(this[length])) length - 1 else length

private const val ELLIPSIS = "\u2026"
