package dev.ondt.zulix.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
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
import androidx.compose.ui.unit.takeOrElse
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.content.forEachPiece
import dev.ondt.zulix.ui.content.underline
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.webEm
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * "# channel > topic" as one text that wraps, as in the web app: the channel's symbol in its color, its quieter name, a
 * chevron, and [end], which is the topic or what's shown of the channel. Without an [end] it's the channel alone.
 *
 * In [maxLines] lines, the start of [end] always shows: the channel's name is cut short once it would take the last of
 * them too, or once it's wider than [maxChannelWidth]. Then [end] is cut. The icon of the [state], such as of a followed topic,
 * comes right behind the last word, or behind the "…" of what's cut, but never goes away and never to a line of its own.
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
    channelColor: Color = rowDetailsColor,
    endWeight: FontWeight = FontWeight.Medium,
    endStyle: FontStyle? = null,
    maxChannelWidth: Dp = Dp.Unspecified,
    /** Puts [end] on lines of its own below the channel's one, unless all of it fits on that. */
    splits: Boolean = false,
    /** Without the channel's symbol, where that's in a column of its own. */
    hasSymbol: Boolean = true,
    /** As of the other [PathText]. */
    isSteady: Boolean = false,
    /** Of the topic, or of a channel that's alone. */
    state: TopicVisibility? = null,
    /** Whether the [state] is the channel's although it has an [end], such as how its topics are filtered. */
    isStateOfChannel: Boolean = false,
    keepsStateRoom: Boolean = false,
    onStateClick: (() -> Unit)? = null,
) {
    val name = channel?.name ?: stringResource(R.string.unknown_channel)
    val archived = if (channel?.isArchived == true) stringResource(R.string.archived_mark) else null
    PathText(
        name,
        end,
        listOfNotNull(name, archived).joinToString(" "),
        modifier,
        maxLines,
        style,
        channelWeight,
        channelColor,
        endWeight,
        endStyle,
        maxChannelWidth,
        splits,
        isSteady,
        archived,
        if (hasSymbol) ({ ChannelIcon(channel, size = it) }) else null,
        state,
        isStateOfChannel,
        keepsStateRoom,
        onStateClick,
    )
}

/** The same for what isn't in a channel, with its [name] in the channel's place, or only the [end] if that's empty. */
@Composable
fun PathText(
    name: String,
    end: AnnotatedString?,
    /** What TalkBack says instead of the [name]. */
    spokenName: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current,
    nameWeight: FontWeight = FontWeight.Normal,
    nameColor: Color = rowDetailsColor,
    endWeight: FontWeight = FontWeight.Medium,
    endStyle: FontStyle? = null,
    maxNameWidth: Dp = Dp.Unspecified,
    splits: Boolean = false,
    /** Breaks its lines where they'd break in bold, so that it stays as tall when it turns bold or back. */
    isSteady: Boolean = false,
    archived: String? = null,
    symbol: (@Composable (Dp) -> Unit)? = null,
    state: TopicVisibility? = null,
    isStateOfName: Boolean = false,
    /** Whether the icon's room is there also without a [state], so that nothing moves when it changes. */
    keepsStateRoom: Boolean = false,
    /** What a tap on the icon does. What it says is then up to the row it's in. */
    onStateClick: (() -> Unit)? = null,
) {
    val details = rowDetailsColor
    val density = LocalDensity.current
    // They're characters of the text, so as large as it is.
    val chevron = with(density) { style.fontSize.takeOrElse { 16.sp }.toDp() }
    val symbolSize = chevron * 1.125f
    val hasMark = state != null || keepsStateRoom
    val measurer = rememberTextMeasurer()
    val color = style.color.takeOrElse { LocalContentColor.current }
    val path = remember(
        name, archived, end, maxLines, style, nameWeight, nameColor, endWeight, endStyle, maxNameWidth, splits, isSteady,
        density, color, details, symbol != null, hasMark, isStateOfName,
    ) {
        fun styles(nameWeight: FontWeight, endWeight: FontWeight) = PathStyles(
            SpanStyle(nameColor, fontWeight = nameWeight),
            SpanStyle(color, fontWeight = endWeight, fontStyle = endStyle),
        )
        val shown = styles(nameWeight, endWeight)
        Path(
            name,
            archived,
            end?.withoutBreakAfterCheck(),
            shown,
            if (isSteady) styles(maxOf(nameWeight, FontWeight.Medium), maxOf(endWeight, FontWeight.Bold)) else shown,
            SpanStyle(details),
            style,
            maxLines,
            with(density) { if (maxNameWidth.isSpecified) maxNameWidth.roundToPx() else Constraints.Infinity },
            splits,
            // Spaces that don't break are around them. The first gets a little more.
            if (symbol == null) null else with(density) { slot((symbolSize + chevron / 8).toSp(), symbolSize.toSp()) },
            with(density) { slot(chevron.toSp(), chevron.toSp()) },
            if (hasMark) with(density) { slot(symbolSize.toSp(), symbolSize.toSp()) } else null,
            isStateOfName,
            with(density) { symbolSize.roundToPx() },
            measurer,
        )
    }
    val drawing = remember { Drawing() }
    // Marked in the end by [withLinks].
    val links = LocalNameLinks.current?.takeIf { end != null && end.hasStringAnnotations(NAME_LINK, 0, end.length) }
    val linkColor = ZulixTheme.colors.link
    val linkActions = links?.links?.map { link ->
        val label = stringResource(R.string.topic_open_link, end!!.text.substring(link.start, link.end))
        CustomAccessibilityAction(label) {
            links.onOpen(link.url)
            true
        }
    }
    val pressShade = MaterialTheme.colorScheme.onSurface.copy(alpha = RippleDefaults.RippleAlpha.pressedAlpha)
    Layout(
        content = {
            if (symbol != null) symbol(symbolSize)
            val mark = @Composable {
                if (hasMark) {
                    Box {
                        if (state != null) {
                            val touch = if (onStateClick == null) {
                                Modifier
                            } else {
                                // Compose widens its touch target to 48dp.
                                Modifier.clearAndSetSemantics {}.clip(MaterialTheme.shapes.extraSmall)
                                    .onHold(onHold = onStateClick).clickable(onClick = onStateClick)
                            }
                            StateIcon(state, symbolSize, touch)
                        }
                    }
                }
            }
            // In the order of their rooms in the text.
            if (isStateOfName) mark()
            if (end != null && name.isNotEmpty()) {
                AppIcon(R.drawable.ic_symbol_chevron_right, size = chevron, tint = details)
            }
            if (!isStateOfName) mark()
        },
        modifier = modifier
            // One text: of several, only the first gets to TalkBack.
            .semantics {
                text = AnnotatedString(listOfNotNull(spokenName.ifEmpty { null }, end?.text).joinToString())
                if (linkActions != null) customActions = linkActions
            }
            .then(if (links == null) Modifier else Modifier.tapSpots(links.areas) { drawing.linkSpots(links, end?.text.orEmpty()) })
            .drawBehind {
                val fitted = drawing.text ?: return@drawBehind
                for (link in fitted.links) if (link.url == drawing.pressedLink) drawRect(pressShade, link.place.topLeft, link.place.size)
                drawText(fitted.text)
                for (link in fitted.links) drawRect(linkColor.copy(alpha = 0.3f), link.underline.topLeft, link.underline.size)
            },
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
        state = channel.shownVisibility,
        isStateOfChannel = true,
    )
}

private class Drawing {
    var text by mutableStateOf<Fitted?>(null)
    var pressedLink by mutableStateOf<String?>(null)

    fun linkSpots(links: NameLinks, name: String): List<TapSpot> = text?.links.orEmpty().map { link ->
        val whole = links.links.first { it.url == link.url }.let { name.substring(it.start, it.end) }
        val press = TapPress {
            pressedLink = link.url
            { pressedLink = null }
        }
        TapSpot(link.place, press, link.touch, { links.onHold(link.url, whole) }) { links.onOpen(link.url) }
    }
}

/** What a link of the name has on one line: all of the line's height, its [underline], and the [touch] area it keeps to. */
private class LinkPiece(val url: String, val place: Rect, val underline: Rect, val touch: Rect)

private class PathMeasurePolicy(private val path: Path, private val drawing: Drawing) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val fitted = path.fit(constraints.maxWidth)
        val text = fitted.text
        drawing.text = fitted
        val width = fitted.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = text.size.height.coerceIn(constraints.minHeight, constraints.maxHeight)
        val baselines =
            mapOf<AlignmentLine, Int>(FirstBaseline to text.firstBaseline.roundToInt(), LastBaseline to text.lastBaseline.roundToInt())
        // The icons may be a little larger or smaller than their room.
        val slots = measurables.map { it.measure(Constraints()) }
        return layout(width, height, baselines) {
            slots.forEachIndexed { index, slot ->
                // Without a place if it's in what was cut.
                val place = text.placeholderRects.getOrNull(index)
                if (place != null) {
                    slot.place(place.left.roundToInt(), (place.center.y - slot.height / 2f).roundToInt())
                } else if (fitted.markLeft != null && index == measurables.lastIndex) {
                    slot.place(fitted.markLeft, ((text.getLineTop(0) + text.getLineBottom(0) - slot.height) / 2f).roundToInt())
                }
            }
        }
    }

    // The library's own would measure as above, which draws the text for the wrong width.
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = path.minWidth

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) = path.maxWidth

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        path.fit(width).text.size.height

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int) =
        path.fit(width).text.size.height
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

private class PathStyles(val name: SpanStyle, val end: SpanStyle)

/** The [text] that fits. Its mark is behind it at [markLeft] where the text itself has no room for it, as it's cut there. */
private class Fitted(val text: TextLayoutResult, val markLeft: Int? = null, val width: Int = text.size.width) {
    /** What's there of the links in the name, as what's cut can't be tapped. */
    val links: List<LinkPiece> by lazy(LazyThreadSafetyMode.NONE) {
        val shown = text.layoutInput.text
        val style = text.layoutInput.style
        val em = with(text.layoutInput.density) { style.fontSize.takeOrElse { 16.sp }.toPx() } * style.webEm
        buildList {
            for (link in shown.getStringAnnotations(NAME_LINK, 0, shown.length)) {
                text.forEachPiece(link.start, link.end) { line, left, right, _, _ ->
                    val place = Rect(left, text.getLineTop(line), right, text.getLineBottom(line))
                    // The words beside it and on the lines above and below do something else.
                    val touch = Rect(
                        left,
                        if (line == 0) Float.NEGATIVE_INFINITY else place.top,
                        right,
                        if (line == text.lineCount - 1) Float.POSITIVE_INFINITY else place.bottom,
                    )
                    add(LinkPiece(link.item, place, underline(left, right, text.getLineBaseline(line), em), touch))
                }
            }
        }
    }
}

/** The texts a [PathText] is made of, and how much of them fits. */
private class Path(
    private val name: String,
    private val archived: String?,
    private val end: AnnotatedString?,
    private val shown: PathStyles,
    /** What decides where lines break and what's cut: [shown], or bolder. */
    private val measured: PathStyles,
    private val archivedStyle: SpanStyle,
    private val style: TextStyle,
    private val maxLines: Int,
    private val maxNameWidth: Int,
    private val splits: Boolean,
    private val symbol: Placeholder?,
    private val chevron: Placeholder,
    private val mark: Placeholder?,
    private val isMarkOfName: Boolean,
    private val markWidth: Int,
    private val measurer: TextMeasurer,
) {
    private var width = -1
    private var fitted: Fitted? = null

    /** The same again for the same [maxWidth]. */
    fun fit(maxWidth: Int): Fitted = fitted?.takeIf { width == maxWidth } ?: cutFor(maxWidth).also {
        width = maxWidth
        fitted = it
    }

    val maxWidth by lazy(LazyThreadSafetyMode.NONE) { text(name, end).measure(Constraints.Infinity).size.width }

    val minWidth by lazy(LazyThreadSafetyMode.NONE) {
        ceil(text(name, end).measure(Constraints.Infinity).multiParagraph.intrinsics.minIntrinsicWidth).toInt()
    }

    private fun cutFor(maxWidth: Int): Fitted {
        var isSplit = false
        fun fits(name: String, end: AnnotatedString?, lines: Int = maxLines) =
            !text(name, end, isSplit).measure(maxWidth, lines).hasVisualOverflow

        fun drawn(name: String, end: AnnotatedString?, measured: TextLayoutResult? = null, overflow: TextOverflow = TextOverflow.Clip) =
            Fitted(
                draw(name, end, isSplit, maxWidth, overflow, measured ?: text(name, end, isSplit).measure(maxWidth, overflow = overflow)),
            )

        val short = if (maxNameWidth == Constraints.Infinity) name else longest(name.length, name::cut) { nameWidth(it) <= maxNameWidth }
        var whole = text(short, end).measure(maxWidth)
        if (splits && end != null && whole.lineCount > 1) {
            isSplit = true
            whole = text(short, end, isSplit).measure(maxWidth)
        }
        if (!whole.hasVisualOverflow) return drawn(short, end, whole)
        val marksEnd = mark != null && !isMarkOfName
        if (end == null && marksEnd && maxLines == 1) return cutBeforeMark(short, null, maxWidth)
        if (end == null) return drawn(longest(short.length, short::cut) { fits(it, null) }, null)
        // The last line is for what comes after the channel.
        val channel = longest(short.length, short::cut) { fits(it, NOTHING, if (isSplit) 1 else (maxLines - 1).coerceAtLeast(1)) }
        // Without a mark, the text can cut its end itself.
        if (!marksEnd) return drawn(channel, end, overflow = TextOverflow.Ellipsis)
        if (maxLines == 1) return cutBeforeMark(channel, end, maxWidth)
        return drawn(channel, longest(end.length, end::cut) { fits(channel, it) })
    }

    /** On a single line, the text can cut itself before the mark, which takes less than trying how much of it fits. */
    private fun cutBeforeMark(name: String, end: AnnotatedString?, maxWidth: Int): Fitted {
        val room = measurer.measure(AnnotatedString("$NO_BREAK$SLOT"), style, placeholders = listOf(AnnotatedString.Range(mark!!, 1, 2)))
            .size.width
        val width = (maxWidth - room).coerceAtLeast(0)
        val layout = text(name, end, hasMark = false).measure(width, overflow = TextOverflow.Ellipsis)
        val text = if (measured === shown) {
            layout
        } else {
            text(name, end, styles = shown, hasMark = false).measure(width, overflow = TextOverflow.Ellipsis)
        }
        // The text is as wide as it may be, but what's left of it ends before that.
        val right = ceil(text.getLineRight(0)).toInt().coerceAtMost(width)
        return Fitted(text, right + room - markWidth, right + room)
    }

    /** What's [shown] of the text laid out as [layout], with the lines breaking in the same places. */
    private fun draw(
        name: String,
        end: AnnotatedString?,
        isSplit: Boolean,
        maxWidth: Int,
        overflow: TextOverflow,
        layout: TextLayoutResult,
    ): TextLayoutResult {
        val text = text(name, end, isSplit, shown)
        return if (measured === shown) layout else text.brokenAs(layout).measure(maxWidth, overflow = overflow)
    }

    private fun Slotted.brokenAs(layout: TextLayoutResult): Slotted {
        val breaks = (0 until layout.lineCount - 1).map { layout.getLineEnd(it) }.filter { text[it - 1] != '\n' }
        if (breaks.isEmpty()) return this
        val broken = buildAnnotatedString {
            var start = 0
            for (end in breaks) {
                append(text.subSequence(start, end))
                append('\n')
                start = end
            }
            append(text.subSequence(start, text.length))
        }
        fun moved(offset: Int) = offset + breaks.count { it <= offset }
        return Slotted(broken, slots.map { AnnotatedString.Range(it.item, moved(it.start), moved(it.end - 1) + 1) })
    }

    private fun nameWidth(name: String) =
        measurer.measure(AnnotatedString(name, measured.name), style, maxLines = 1, softWrap = false).size.width

    private class Slotted(val text: AnnotatedString, val slots: List<AnnotatedString.Range<Placeholder>>)

    private fun Slotted.measure(maxWidth: Int, maxLines: Int = this@Path.maxLines, overflow: TextOverflow = TextOverflow.Clip) =
        measurer.measure(text, style, overflow, maxLines = maxLines, placeholders = slots, constraints = Constraints(maxWidth = maxWidth))

    /** The spaces that don't break keep each symbol on the line of the word beside it. */
    private fun text(
        name: String,
        end: AnnotatedString?,
        isSplit: Boolean = false,
        styles: PathStyles = measured,
        hasMark: Boolean = true,
    ): Slotted {
        val slots = mutableListOf<AnnotatedString.Range<Placeholder>>()
        val text = buildAnnotatedString {
            fun append(slot: Placeholder) {
                slots += AnnotatedString.Range(slot, length, length + 1)
                append(SLOT)
            }
            if (symbol != null) {
                append(symbol)
                append(NO_BREAK)
            }
            withStyle(styles.name) { append(name) }
            if (archived != null) {
                withStyle(archivedStyle) {
                    append(' ')
                    append(archived)
                }
            }
            if (mark != null && hasMark && isMarkOfName) {
                append(NO_BREAK)
                append(mark)
            }
            if (end != null) {
                if (name.isNotEmpty()) {
                    append(NO_BREAK)
                    append(chevron)
                    // Two names written from right to left still follow each other from left to right.
                    append(LEFT_TO_RIGHT)
                    if (end !== NOTHING) append(if (isSplit) '\n' else ' ')
                }
                withStyle(styles.end) { append(end) }
            }
            if (mark != null && hasMark && !isMarkOfName && end !== NOTHING) {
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
        const val LEFT_TO_RIGHT = '\u200E'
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
