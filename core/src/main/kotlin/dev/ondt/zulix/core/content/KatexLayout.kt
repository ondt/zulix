package dev.ondt.zulix.core.content

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/*
 * Draws the server's KaTeX output the way a browser lays it out with katex.css, without doing
 * any TeX layout here. KaTeX has already placed everything: its HTML gives each piece's vertical
 * position in ems (the "vlist" stacks with their struts and tops), its spacing as margins, and its
 * roots, arrows and big delimiters as SVG paths. What is left is the small part of CSS that
 * katex.css uses: putting inline boxes side by side, the font each class picks, text-align in the
 * stacks, borders, and a few absolutely placed pieces. Rules quoted below are from katex.css of
 * KaTeX 0.17.0, the version Zulip 13.5 renders with.
 *
 * Lengths are in ems of the formula's own font (the .katex element's), y grows downwards and the
 * baseline is at y = 0. Anything this doesn't know makes the formula fail as a whole, so the caller
 * can show its TeX source instead of a wrong picture.
 */

/** KaTeX's fonts, with the ascent and descent of their hhea tables, which set their line boxes. */
enum class KatexFont(val fileName: String, val ascent: Float, val descent: Float) {
    AMS_REGULAR("KaTeX_AMS-Regular", 1.003f, 0.463f),
    CALIGRAPHIC_BOLD("KaTeX_Caligraphic-Bold", 0.840f, 0.164f),
    CALIGRAPHIC_REGULAR("KaTeX_Caligraphic-Regular", 0.789f, 0.143f),
    FRAKTUR_BOLD("KaTeX_Fraktur-Bold", 0.741f, 0.242f),
    FRAKTUR_REGULAR("KaTeX_Fraktur-Regular", 0.741f, 0.257f),
    MAIN_BOLD("KaTeX_Main-Bold", 0.951f, 0.268f),
    MAIN_BOLD_ITALIC("KaTeX_Main-BoldItalic", 0.761f, 0.250f),
    MAIN_ITALIC("KaTeX_Main-Italic", 0.750f, 0.250f),
    MAIN_REGULAR("KaTeX_Main-Regular", 0.903f, 0.272f),
    MATH_BOLD_ITALIC("KaTeX_Math-BoldItalic", 0.725f, 0.216f),
    MATH_ITALIC("KaTeX_Math-Italic", 0.717f, 0.218f),
    SANS_SERIF_BOLD("KaTeX_SansSerif-Bold", 0.750f, 0.250f),
    SANS_SERIF_ITALIC("KaTeX_SansSerif-Italic", 0.751f, 0.250f),
    SANS_SERIF_REGULAR("KaTeX_SansSerif-Regular", 0.750f, 0.250f),
    SCRIPT_REGULAR("KaTeX_Script-Regular", 0.735f, 0.314f),
    SIZE1_REGULAR("KaTeX_Size1-Regular", 0.850f, 0.350f),
    SIZE2_REGULAR("KaTeX_Size2-Regular", 1.360f, 0.862f),
    SIZE3_REGULAR("KaTeX_Size3-Regular", 1.450f, 0.950f),
    SIZE4_REGULAR("KaTeX_Size4-Regular", 1.750f, 1.250f),
    TYPEWRITER_REGULAR("KaTeX_Typewriter-Regular", 0.694f, 0.229f),
}

/** How wide [text] is in [font], in ems of the font. KaTeX's fonts have no kerning, so any run measures the same. */
fun interface KatexMeasurer {
    fun width(text: String, font: KatexFont): Float
}

/** Something to draw. A null color is the text color around the formula. */
sealed interface MathOp {
    /** [text] with its baseline starting at ([x], [y]), at [size] ems of the formula's font. */
    data class Glyphs(val text: String, val font: KatexFont, val size: Float, val x: Float, val y: Float, val color: Int?) : MathOp
    data class Rect(val x: Float, val y: Float, val width: Float, val height: Float, val color: Int?, val dashed: Boolean = false) : MathOp
    data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val strokeWidth: Float, val color: Int?) : MathOp

    /**
     * SVG path [data], drawn scaled by [scaleX], [scaleY] and then moved by [dx], [dy], and clipped
     * to the rectangle from ([clipLeft], [clipTop]) to ([clipRight], [clipBottom]).
     */
    data class Path(
        val data: String,
        val scaleX: Float,
        val scaleY: Float,
        val dx: Float,
        val dy: Float,
        val clipLeft: Float,
        val clipTop: Float,
        val clipRight: Float,
        val clipBottom: Float,
        val color: Int?,
    ) : MathOp
}

/** A laid out piece of a formula, [height] above its baseline and [depth] below it. */
class MathBox(val width: Float, val height: Float, val depth: Float, val ops: List<MathOp>)

/**
 * A formula as pieces in a row: in inline math each of KaTeX's .base elements, between which a
 * line may break, and where it wrote \\ or \newline, a forced break. A display formula's equation
 * number, if any, is [tag].
 */
class KatexLayout(val pieces: List<Piece>, val tag: MathBox?) {
    sealed interface Piece {
        class Box(val box: MathBox) : Piece
        data object Break : Piece
    }

    /** The whole formula as one box, its lines stacked and centered as in a display formula. */
    fun asBlock(): MathBox {
        val lines = mutableListOf<MathBox>()
        var current = mutableListOf<MathBox>()
        fun endLine() {
            lines += row(current)
            current = mutableListOf()
        }
        for (piece in pieces) {
            when (piece) {
                is Piece.Box -> current += piece.box
                Piece.Break -> endLine()
            }
        }
        endLine()
        if (lines.size == 1) return lines[0]
        val width = lines.maxOf { it.width }
        val ops = mutableListOf<MathOp>()
        var y = 0f
        lines.forEachIndexed { index, line ->
            if (index > 0) y += line.height
            ops += line.ops.map { it.moved((width - line.width) / 2, y) }
            y += line.depth
        }
        return MathBox(width, lines[0].height, y, ops)
    }

    private fun row(boxes: List<MathBox>): MathBox {
        // The line box of the .katex-html block: its own font's half-leading box, and the bases in it.
        var height = ROOT_STRUT.first
        var depth = ROOT_STRUT.second
        var x = 0f
        val ops = mutableListOf<MathOp>()
        for (box in boxes) {
            ops += box.ops.map { it.moved(x, 0f) }
            x += box.width
            height = maxOf(height, box.height)
            depth = maxOf(depth, box.depth)
        }
        return MathBox(x, height, depth, ops)
    }
}

/** Thrown for markup this doesn't know how to draw. */
class UnsupportedKatexException(message: String) : Exception(message)

/**
 * Lays out the server's KaTeX HTML for one formula: [html] is its .katex-html element, and
 * [firstEquation] the number its first automatically numbered equation gets. Returns null if it
 * uses something not handled here.
 */
fun layoutKatex(html: String, measurer: KatexMeasurer, firstEquation: Int = 1): KatexLayout? = try {
    val root = Jsoup.parseBodyFragment(html).body().children().firstOrNull { it.hasClass("katex-html") }
        ?: throw UnsupportedKatexException("No .katex-html")
    KatexLayouter(measurer, firstEquation).layoutRoot(root)
} catch (e: UnsupportedKatexException) {
    null
} catch (e: NumberFormatException) {
    null
}

private fun MathOp.moved(dx: Float, dy: Float): MathOp = if (dx == 0f && dy == 0f) {
    this
} else {
    when (this) {
        is MathOp.Glyphs -> copy(x = x + dx, y = y + dy)

        is MathOp.Rect -> copy(x = x + dx, y = y + dy)

        is MathOp.Line -> copy(x1 = x1 + dx, y1 = y1 + dy, x2 = x2 + dx, y2 = y2 + dy)

        is MathOp.Path -> copy(
            dx = this.dx + dx,
            dy = this.dy + dy,
            clipLeft = clipLeft + dx,
            clipTop = clipTop + dy,
            clipRight = clipRight + dx,
            clipBottom = clipBottom + dy,
        )
    }
}

/** Each element's text gets a line box this many times its font size tall (.katex { line-height: 1.2 }). */
private const val LINE_HEIGHT = 1.2f

/** The part of a [font] line box above and below the baseline: the glyphs' box, with the leading split evenly. */
private fun strut(font: KatexFont, size: Float): Pair<Float, Float> {
    val leading = (LINE_HEIGHT - font.ascent - font.descent) / 2
    return (font.ascent + leading) * size to (font.descent + leading) * size
}

private val ROOT_STRUT = strut(KatexFont.MAIN_REGULAR, 1f)

/** KaTeX's sizes (\tiny to \Huge), which .sizing.reset-sizeN.sizeM scale between. */
private val SIZES = floatArrayOf(0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1f, 1.2f, 1.44f, 1.728f, 2.074f, 2.488f)

private enum class Family { MAIN, MATH, AMS, CALIGRAPHIC, FRAKTUR, SANS_SERIF, SCRIPT, SIZE1, SIZE2, SIZE3, SIZE4, TYPEWRITER }

private enum class Align { LEFT, CENTER, RIGHT }

/** What an element inherits from its parent. [container] is the width percentages resolve against, once known. */
private data class Context(
    val family: Family = Family.MAIN,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val size: Float = 1f,
    val color: Int? = null,
    val align: Align = Align.LEFT,
    val container: Float? = null,
    /** Set by .delimsizing.mult .delim-sizeN for the spans inside. */
    val childFamily: Family? = null,
) {
    val font: KatexFont get() = when (family) {
        Family.MAIN -> when {
            bold && italic -> KatexFont.MAIN_BOLD_ITALIC
            bold -> KatexFont.MAIN_BOLD
            italic -> KatexFont.MAIN_ITALIC
            else -> KatexFont.MAIN_REGULAR
        }

        // The Math font has italic faces only, which a browser uses for upright text too.
        Family.MATH -> if (bold) KatexFont.MATH_BOLD_ITALIC else KatexFont.MATH_ITALIC

        Family.AMS -> KatexFont.AMS_REGULAR

        Family.CALIGRAPHIC -> if (bold) KatexFont.CALIGRAPHIC_BOLD else KatexFont.CALIGRAPHIC_REGULAR

        Family.FRAKTUR -> if (bold) KatexFont.FRAKTUR_BOLD else KatexFont.FRAKTUR_REGULAR

        Family.SANS_SERIF -> when {
            bold -> KatexFont.SANS_SERIF_BOLD
            italic -> KatexFont.SANS_SERIF_ITALIC
            else -> KatexFont.SANS_SERIF_REGULAR
        }

        Family.SCRIPT -> KatexFont.SCRIPT_REGULAR

        Family.SIZE1 -> KatexFont.SIZE1_REGULAR

        Family.SIZE2 -> KatexFont.SIZE2_REGULAR

        Family.SIZE3 -> KatexFont.SIZE3_REGULAR

        Family.SIZE4 -> KatexFont.SIZE4_REGULAR

        Family.TYPEWRITER -> KatexFont.TYPEWRITER_REGULAR
    }
}

/**
 * A box being built: its margin box is [width] wide, [height] above the baseline and [depth] below,
 * and [items] are placed relative to its left edge and baseline. [fills] says a percentage in it
 * waits for its container's width, so it has to be laid out again once that is known.
 */
private class Built(
    val width: Float,
    val height: Float,
    val depth: Float,
    val items: List<Placed>,
    val fills: Boolean,
    /** Absolutely placed: it takes no room in the line, and its items are relative to its parent's content top. */
    val absolute: Boolean = false,
)

private class Placed(val dx: Float, val dy: Float, val op: MathOp?, val box: Built?)

private fun Built.flatten(dx: Float, dy: Float, out: MutableList<MathOp>) {
    for (item in items) {
        item.op?.let { out += it.moved(dx + item.dx, dy + item.dy) }
        item.box?.flatten(dx + item.dx, dy + item.dy, out)
    }
}

private fun Built.toBox(): MathBox = MathBox(width, height, depth, mutableListOf<MathOp>().also { flatten(0f, 0f, it) })

/** An element's inline style, its lengths in ems of the element's own font. */
private class Style(element: Element) {
    val values: Map<String, String> = element.attr("style").split(';').mapNotNull { declaration ->
        val colon = declaration.indexOf(':')
        if (colon < 0) null else declaration.substring(0, colon).trim().lowercase() to declaration.substring(colon + 1).trim()
    }.toMap()

    operator fun get(name: String) = values[name]

    /** A length in ems; null if not set, and throws for a unit this doesn't know. */
    fun em(name: String): Float? = values[name]?.let(::parseEm)

    fun percent(name: String): Float? = values[name]?.takeIf { it.endsWith("%") }?.removeSuffix("%")?.trim()?.toFloat()?.div(100)

    /** margin, padding or border-width with its four sides from the shorthand and the longhands. */
    fun sides(shorthand: String, side: (String) -> String): FloatArray {
        val result = FloatArray(4)
        values[shorthand]?.let { value ->
            val parts = value.split(WHITESPACE).filter { it.isNotEmpty() }.map(::parseEm)
            val (top, right, bottom, left) = when (parts.size) {
                1 -> listOf(parts[0], parts[0], parts[0], parts[0])
                2 -> listOf(parts[0], parts[1], parts[0], parts[1])
                3 -> listOf(parts[0], parts[1], parts[2], parts[1])
                4 -> parts
                else -> throw UnsupportedKatexException("$shorthand: $value")
            }
            result[0] = top
            result[1] = right
            result[2] = bottom
            result[3] = left
        }
        listOf("top", "right", "bottom", "left").forEachIndexed { index, name -> em(side(name))?.let { result[index] = it } }
        return result
    }
}

private fun parseEm(value: String): Float {
    val text = value.trim()
    return when {
        text.endsWith("em") -> text.dropLast(2).toFloat()
        text.toFloatOrNull() == 0f -> 0f
        else -> throw UnsupportedKatexException("Length $value")
    }
}

/** Elements whose display is inline-block or another atomic inline-level box in katex.css. */
private val INLINE_BLOCKS = setOf(
    "base", "strut", "mspace", "nulldelimiter", "frac-line", "rule", "overline-line", "underline-line", "hline",
    "hdashline", "vertical-separator", "arraycolsep", "fix", "stretchy", "hide-tail", "overlay",
)

/** Classes that need layout this doesn't do: commutative diagrams. */
private val UNSUPPORTED = setOf("cd-label-left", "cd-label-right", "cd-vert-arrow")

private class KatexLayouter(private val measurer: KatexMeasurer, firstEquation: Int) {
    private var equationNumber = firstEquation - 1

    fun layoutRoot(root: Element): KatexLayout {
        val context = Context()
        val pieces = mutableListOf<KatexLayout.Piece>()
        var tag: MathBox? = null
        for (child in root.children()) {
            when {
                child.has("newline") -> pieces += KatexLayout.Piece.Break
                child.has("tag") -> tag = layoutElement(child, context, atomic = true).toBox()
                else -> pieces += KatexLayout.Piece.Box(layoutElement(child, context, atomic = true).toBox())
            }
        }
        if (root.textNodes().any { !it.isBlank }) throw UnsupportedKatexException("Text at the top level")
        return KatexLayout(pieces, tag)
    }

    /** The context inside [element], from its classes and style, in the order katex.css gives them. */
    private fun contextOf(element: Element, parent: Context): Context {
        val classes = element.classes()
        var family = parent.childFamily ?: parent.family
        var bold = parent.bold
        var italic = parent.italic
        fun has(name: String) = name in classes
        if (has("textbf")) bold = true
        if (has("textit")) italic = true
        if (has("textrm")) family = Family.MAIN
        if (has("textsf")) family = Family.SANS_SERIF
        if (has("texttt")) family = Family.TYPEWRITER
        if (has("mathnormal")) {
            family = Family.MATH
            italic = true
        }
        if (has("mathit")) {
            family = Family.MAIN
            italic = true
        }
        if (has("mathrm")) italic = false
        if (has("mathbf")) {
            family = Family.MAIN
            bold = true
        }
        if (has("boldsymbol")) {
            family = Family.MATH
            bold = true
            italic = true
        }
        if (has("amsrm") || has("mathbb") || has("textbb")) family = Family.AMS
        if (has("mathcal")) family = Family.CALIGRAPHIC
        if (has("mathfrak") || has("textfrak")) family = Family.FRAKTUR
        if (has("mathboldfrak") || has("textboldfrak")) {
            family = Family.FRAKTUR
            bold = true
        }
        if (has("mathtt")) family = Family.TYPEWRITER
        if (has("mathscr") || has("textscr")) family = Family.SCRIPT
        if (has("mathsf") || has("textsf")) family = Family.SANS_SERIF
        if (has("mathboldsf") || has("textboldsf")) {
            family = Family.SANS_SERIF
            bold = true
        }
        if (has("mathsfit") || has("mathitsf") || has("textitsf")) {
            family = Family.SANS_SERIF
            italic = true
        }
        if (has("mainrm")) {
            family = Family.MAIN
            italic = false
        }
        if (has("delimsizing")) {
            if (has("size1")) family = Family.SIZE1
            if (has("size2")) family = Family.SIZE2
            if (has("size3")) family = Family.SIZE3
            if (has("size4")) family = Family.SIZE4
        }
        if (has("op-symbol")) {
            if (has("small-op")) family = Family.SIZE1
            if (has("large-op")) family = Family.SIZE2
        }
        var size = parent.size
        if (has("sizing") || has("fontsize-ensurer")) {
            val reset =
                classes.firstNotNullOfOrNull { it.removePrefix("reset-size").takeIf { _ -> it.startsWith("reset-size") }?.toIntOrNull() }
            val to = classes.firstNotNullOfOrNull { it.removePrefix("size").takeIf { _ -> it.startsWith("size") }?.toIntOrNull() }
            if (reset != null && to != null && reset in 1..SIZES.size && to in 1..SIZES.size) {
                size *= SIZES[to - 1] / SIZES[reset - 1]
            }
        }
        var align = parent.align
        if (has("msupsub") || has("svg-align")) align = Align.LEFT
        if (has("mfrac") || has("op-limits") || has("accent") || has("col-align-c") || has("x-arrow") ||
            has("mover") || has("munder")
        ) {
            align = Align.CENTER
        }
        if (has("col-align-l")) align = Align.LEFT
        if (has("col-align-r")) align = Align.RIGHT
        val color = Style(element)["color"]?.let { parseCssColor(it) ?: throw UnsupportedKatexException("Color $it") } ?: parent.color
        val childFamily = when {
            has("delim-size1") -> Family.SIZE1
            has("delim-size4") -> Family.SIZE4
            else -> null
        }
        return Context(family, bold, italic, size, color, align, parent.container, childFamily)
    }

    /**
     * Lays out [element] as an inline-level box. [atomic] makes it an inline-block, as
     * `.vlist > span > span` does for what a stack holds.
     */
    private fun layoutElement(element: Element, parent: Context, atomic: Boolean = false): Built {
        val name = element.normalName()
        if (name != "span") throw UnsupportedKatexException("<$name>")
        val classes = element.classes()
        classes.firstOrNull { it in UNSUPPORTED }?.let { throw UnsupportedKatexException(it) }
        if ("vlist-t" in classes) return layoutStack(element, contextOf(element, parent))
        val context = contextOf(element, parent)
        val style = Style(element)
        val em = context.size
        val isAtomic = atomic || classes.any { it in INLINE_BLOCKS }

        // Padding from katex.css classes, then the element's own.
        val padding = style.sides("padding") { "padding-$it" }
        when {
            "boxpad" in classes -> {
                padding[1] = 0.3f
                padding[3] = 0.3f
            }

            "x-arrow-pad" in classes -> {
                padding[1] = 0.5f
                padding[3] = 0.5f
            }

            "cancel-pad" in classes -> {
                padding[1] = 0.2f
                padding[3] = 0.2f
            }

            "anglpad" in classes -> {
                padding[1] = 0.03889f
                padding[3] = 0.03889f
            }
        }
        style.sides("padding") { "padding-$it" }.forEachIndexed { index, value -> if (value != 0f) padding[index] = value }
        val margin = style.sides("margin") { "margin-$it" }
        if ("cancel-lap" in classes) {
            margin[1] = -0.2f
            margin[3] = -0.2f
        }
        if ("root" in classes && element.parent()?.has("sqrt") == true) {
            margin[3] = 0.2777778f
            margin[1] = -0.5555556f
        }
        if ("angl" in classes) margin[1] = 0.03889f
        if ("mtr-glue" in classes) return Built(0f, 0f, 0f, emptyList(), false)

        // Borders: katex.css gives some, and an inline style can give a style or widths.
        val border = FloatArray(4)
        val borderStyle = arrayOfNulls<String>(4)
        fun cssBorder(side: Int, width: Float?, lineStyle: String) {
            if (width != null) border[side] = width
            borderStyle[side] = lineStyle
        }
        when {
            "frac-line" in classes || "overline-line" in classes || "underline-line" in classes || "hline" in classes ->
                cssBorder(2, null, "solid")

            "hdashline" in classes -> cssBorder(2, null, "dashed")

            "sout" in classes -> cssBorder(2, 0.08f, "solid")

            "fbox" in classes || "fcolorbox" in classes -> (0..3).forEach { cssBorder(it, 0.04f, "solid") }

            "angl" in classes -> {
                cssBorder(0, 0.049f, "solid")
                cssBorder(1, 0.049f, "solid")
            }

            "rule" in classes -> (0..3).forEach { cssBorder(it, null, "solid") }
        }
        style.sides("border-width") { "border-$it-width" }.forEachIndexed { index, value ->
            if (style["border-width"] != null || style["border-${SIDE_NAMES[index]}-width"] != null) border[index] = value
        }
        style["border-style"]?.let { value -> (0..3).forEach { borderStyle[it] = value } }
        SIDE_NAMES.forEachIndexed { index, side -> style["border-$side-style"]?.let { borderStyle[index] = it } }
        for (side in 0..3) if (borderStyle[side] == null || borderStyle[side] == "none") border[side] = 0f
        val borderColor = style["border-color"]?.let { parseCssColor(it) ?: throw UnsupportedKatexException("Color $it") } ?: context.color
        val background = style["background-color"]?.let { parseCssColor(it) ?: throw UnsupportedKatexException("Color $it") }

        // Width: explicit, a percentage of the container, zero for the overlapping kinds, or the content's.
        val zeroWidth = "llap" in classes || "rlap" in classes || "clap" in classes || "thinbox" in classes ||
            ("accent-body" in classes && "accent-full" !in classes)
        val percent = when {
            style.percent("width") != null -> style.percent("width")

            "frac-line" in classes || "overline-line" in classes || "underline-line" in classes || "hline" in classes ||
                "hdashline" in classes || "stretchy" in classes || "hide-tail" in classes -> 1f

            else -> null
        }
        val explicitWidth = (style.em("width") ?: if ("nulldelimiter" in classes) 0.12f else null)?.times(em)
        val minWidth = style.em("min-width")?.times(em) ?: 0f
        val explicitHeight = style.em("height")?.times(em)

        val inner = context.copy(
            container = when {
                explicitWidth != null -> explicitWidth
                percent != null -> context.container?.times(percent)
                else -> context.container
            },
        )
        val content = layoutContent(element, inner, classes)
        val fills = content.fills || (percent != null && context.container == null)

        val contentWidth = when {
            zeroWidth -> 0f

            explicitWidth != null -> explicitWidth

            percent != null && context.container != null ->
                context.container * percent -
                    (padding[1] + padding[3] + border[1] + border[3]) * em

            else -> content.width
        }.coerceAtLeast(minWidth)
        val left = (margin[3] + border[3] + padding[3]) * em
        val boxWidth = left + contentWidth + (padding[1] + border[1] + margin[1]) * em

        // Vertical extent: an empty inline-block sits on the baseline at its own height; anything else
        // reaches as far as its content and its font's line box.
        val (strutAbove, strutBelow) = strut(context.font, em)
        val empty = content.items.none { it.box != null && !it.box.absolute } && !content.hasText
        val above: Float
        val below: Float
        if (isAtomic && empty) {
            val borderBox = "fbox" in classes || "fcolorbox" in classes || "angl" in classes
            val inside = explicitHeight ?: 0f
            above = if (borderBox) inside else inside + (padding[0] + padding[2] + border[0] + border[2]) * em
            below = 0f
        } else {
            above = maxOf(strutAbove, content.height, if (isAtomic) explicitHeight ?: 0f else 0f) + (padding[0] + border[0]) * em
            below = maxOf(strutBelow, content.depth) + (padding[2] + border[2]) * em
        }
        // vertical-align raises the box, which counts for the line; a relative position only moves the drawing.
        val raise = style.em("vertical-align")?.times(em) ?: 0f
        val dx = (style.em("left") ?: 0f) * em
        val dy = ((style.em("top") ?: 0f) - (style.em("bottom") ?: 0f)) * em - raise
        val top = -above + dy
        val borderLeft = margin[3] * em + dx
        val borderBoxWidth = boxWidth - (margin[1] + margin[3]) * em
        val borderBoxHeight = above + below

        val items = mutableListOf<Placed>()
        if (background != null) {
            items += Placed(borderLeft, top, MathOp.Rect(0f, 0f, borderBoxWidth, borderBoxHeight, background), null)
        }
        for (side in 0..3) {
            val width = border[side] * em
            if (width <= 0f) continue
            val dashed = borderStyle[side] == "dashed"
            val rect = when (side) {
                0 -> MathOp.Rect(0f, 0f, borderBoxWidth, width, borderColor, dashed)
                1 -> MathOp.Rect(borderBoxWidth - width, 0f, width, borderBoxHeight, borderColor, dashed)
                2 -> MathOp.Rect(0f, borderBoxHeight - width, borderBoxWidth, width, borderColor, dashed)
                else -> MathOp.Rect(0f, 0f, width, borderBoxHeight, borderColor, dashed)
            }
            items += Placed(borderLeft, top, rect, null)
        }
        val contentLeft = left + dx
        val contentTop = top + (padding[0] + border[0]) * em
        for (item in content.items) {
            if (item.box?.absolute == true) {
                items += Placed(contentLeft + item.dx, contentTop + item.dy, null, item.box)
            } else {
                items += Placed(contentLeft + item.dx, dy + item.dy, item.op, item.box)
            }
        }
        return Built(boxWidth, above + raise, below - raise, items, fills)
    }

    private class Content(
        val width: Float,
        val height: Float,
        val depth: Float,
        val items: List<Placed>,
        val fills: Boolean,
        val hasText: Boolean,
    )

    /** Lays out an element's children side by side on the baseline, as one line. */
    private fun layoutContent(element: Element, context: Context, classes: Set<String>): Content {
        val items = mutableListOf<Placed>()
        var x = 0f
        var height = 0f
        var depth = 0f
        var fills = false
        var hasText = false
        val lap = when {
            "llap" in classes -> -1
            "rlap" in classes -> 1
            "clap" in classes -> 0
            else -> null
        }
        // katex.css: .eqn-num::before { content: "(" counter(katexEqnNo) ")" }. A \tag is text instead.
        if (EQUATION_NUMBER in classes) {
            equationNumber++
            return textContent("($equationNumber)", context)
        }
        for (node in element.childNodes()) {
            if (node is TextNode) {
                val text = node.wholeText
                if (text.all { it == '\u200b' }) continue
                val font = context.font
                val width = measurer.width(text, font) * context.size
                items += Placed(x, 0f, MathOp.Glyphs(text, font, context.size, 0f, 0f, context.color), null)
                x += width
                hasText = true
                continue
            }
            val child = node as? Element ?: continue
            when {
                child.normalName() == "svg" -> {
                    items += Placed(0f, 0f, null, layoutSvg(child, element, context))
                    fills = fills || (context.container == null && Style(child).em("width") == null)
                }

                child.has("vlist-s") -> Unit

                lap != null && child.has("inner") -> {
                    val inner = layoutElement(child, context)
                    val dx = when (lap) {
                        -1 -> -inner.width
                        0 -> -inner.width / 2
                        else -> 0f
                    }
                    items += Placed(x + dx, 0f, null, inner)
                    fills = fills || inner.fills
                }

                child.has("halfarrow-left") || child.has("halfarrow-right") ||
                    child.has("brace-left") || child.has("brace-center") || child.has("brace-right") -> {
                    val box = layoutPart(child, context)
                    items += Placed(0f, 0f, null, box)
                    fills = fills || box.fills
                }

                else -> {
                    val box = layoutElement(child, context)
                    items += Placed(x, 0f, null, box)
                    x += box.width
                    height = maxOf(height, box.height)
                    depth = maxOf(depth, box.depth)
                    fills = fills || box.fills
                }
            }
        }
        if (hasText) {
            val (above, below) = strut(context.font, context.size)
            height = maxOf(height, above)
            depth = maxOf(depth, below)
        }
        return Content(x, height, depth, items, fills, hasText)
    }

    private fun textContent(text: String, context: Context): Content {
        val (above, below) = strut(context.font, context.size)
        val glyphs = MathOp.Glyphs(text, context.font, context.size, 0f, 0f, context.color)
        return Content(measurer.width(text, context.font) * context.size, above, below, listOf(Placed(0f, 0f, glyphs, null)), false, true)
    }

    /**
     * One part of a stretchy arrow or brace (katex.css .halfarrow-left and the like): absolutely
     * placed in its parent at a share of its width, holding an SVG as tall as itself.
     */
    private fun layoutPart(element: Element, parent: Context): Built {
        val share = when {
            element.has("halfarrow-left") || element.has("halfarrow-right") -> 0.502f
            element.has("brace-center") -> 0.5f
            else -> 0.251f
        }
        val container = parent.container
        val width = (container ?: 0f) * share
        val context = parent.copy(container = width)
        val svg = element.children().firstOrNull { it.normalName() == "svg" } ?: throw UnsupportedKatexException("Empty part")
        val box = layoutSvg(svg, element, context)
        val x = when {
            element.has("halfarrow-right") || element.has("brace-right") -> (container ?: 0f) - width
            element.has("brace-center") -> (container ?: 0f) * 0.25f
            else -> 0f
        }
        return Built(width, 0f, 0f, listOf(Placed(x, 0f, null, box)), fills = container == null, absolute = true)
    }

    /**
     * An SVG, absolutely placed at its parent's content top: katex.css gives it `width: 100%` of
     * the containing box unless its style says otherwise, and `height: inherit` from its parent.
     */
    private fun layoutSvg(svg: Element, parent: Element, context: Context): Built {
        val style = Style(svg)
        val width = style.em("width")?.times(context.size) ?: context.container ?: 0f
        val height = Style(parent).em("height")?.times(context.size) ?: parseSvgLength(svg.attr("height"), context.size)
        val items = mutableListOf<Placed>()
        val viewBox = svg.attr("viewBox").ifEmpty { svg.attr("viewbox") }.split(VIEW_BOX_SEPARATOR).filter { it.isNotEmpty() }
            .map { it.toFloat() }
        for (shape in svg.children()) {
            when (shape.normalName()) {
                "path" -> {
                    if (viewBox.size != 4) throw UnsupportedKatexException("Path without a viewBox")
                    val (minX, minY, boxWidth, boxHeight) = viewBox
                    val aspect = svg.attr("preserveAspectRatio").ifEmpty { svg.attr("preserveaspectratio") }
                        .ifEmpty { "xMidYMid meet" }.split(' ')
                    val scaleX: Float
                    val scaleY: Float
                    if (aspect[0] == "none") {
                        scaleX = width / boxWidth
                        scaleY = height / boxHeight
                    } else {
                        val slice = aspect.getOrNull(1) == "slice"
                        val scale = if (slice) maxOf(width / boxWidth, height / boxHeight) else minOf(width / boxWidth, height / boxHeight)
                        scaleX = scale
                        scaleY = scale
                    }
                    val freeX = width - boxWidth * scaleX
                    val freeY = height - boxHeight * scaleY
                    val align = aspect[0]
                    val dx = when {
                        align.startsWith("xMid") -> freeX / 2
                        align.startsWith("xMax") -> freeX
                        else -> 0f
                    } - minX * scaleX
                    val dy = when {
                        align.endsWith("YMid") -> freeY / 2
                        align.endsWith("YMax") -> freeY
                        else -> 0f
                    } - minY * scaleY
                    items +=
                        Placed(0f, 0f, MathOp.Path(shape.attr("d"), scaleX, scaleY, dx, dy, 0f, 0f, width, height, context.color), null)
                }

                "line" -> {
                    fun coordinate(name: String, extent: Float): Float {
                        val value = shape.attr(name)
                        return if (value.endsWith("%")) value.dropLast(1).toFloat() / 100 * extent else value.toFloat()
                    }
                    val stroke = parseSvgLength(shape.attr("stroke-width").ifEmpty { "0.04em" }, context.size)
                    items += Placed(
                        0f,
                        0f,
                        MathOp.Line(
                            coordinate("x1", width),
                            coordinate("y1", height),
                            coordinate("x2", width),
                            coordinate("y2", height),
                            stroke,
                            context.color,
                        ),
                        null,
                    )
                }

                else -> throw UnsupportedKatexException("<${shape.normalName()}> in an SVG")
            }
        }
        return Built(width, 0f, 0f, items, fills = false, absolute = true)
    }

    private fun parseSvgLength(value: String, size: Float): Float = when {
        value.endsWith("em") -> value.dropLast(2).toFloat() * size
        else -> throw UnsupportedKatexException("SVG length $value")
    }

    /**
     * A KaTeX stack (vlist-t): an inline-table whose first row's cell is [height] tall and bottom
     * aligned, so the stack's baseline is that cell's bottom. Each block in it is placed `top` from
     * there and starts with a strut (pstrut) as tall as the stack's largest item, so its content's
     * baseline lands at top + strut. The second row, if any, is the depth below the baseline.
     */
    private fun layoutStack(element: Element, context: Context): Built {
        val rows = element.children().filter { it.has("vlist-r") }
        val cells =
            rows.map { row -> row.children().firstOrNull { it.has("vlist") } ?: throw UnsupportedKatexException("Row without a vlist") }
        val first = cells.firstOrNull() ?: throw UnsupportedKatexException("Empty vlist")
        val height = (Style(first).em("height") ?: 0f) * context.size
        val depth = cells.getOrNull(1)?.let { (Style(it).em("height") ?: 0f) * context.size } ?: 0f

        class Entry(
            val block: Element,
            val blockContext: Context,
            val baseline: Float,
            val marginLeft: Float,
            val marginRight: Float,
            var content: Built?,
        )
        val entries = first.children().map { block ->
            val blockContext = contextOf(block, context)
            val style = Style(block)
            val em = blockContext.size
            val strut = block.children().firstOrNull { it.has("pstrut") }
            val strutHeight = strut?.let { (Style(it).em("height") ?: 0f) * em } ?: 0f
            val top = (style.em("top") ?: 0f) * em
            Entry(block, blockContext, top + strutHeight, (style.em("margin-left") ?: 0f) * em, (style.em("margin-right") ?: 0f) * em, null)
        }
        fun layoutBlock(entry: Entry, container: Float?): Built {
            val blockContext = entry.blockContext.copy(container = container)
            val pieces = entry.block.children().filter { !it.has("pstrut") }
            if (entry.block.textNodes().any { !it.isBlank }) throw UnsupportedKatexException("Text in a vlist")
            val items = mutableListOf<Placed>()
            var x = 0f
            var fills = false
            for (piece in pieces) {
                val box = layoutElement(piece, blockContext, atomic = true)
                items += Placed(x, 0f, null, box)
                x += box.width
                fills = fills || box.fills
            }
            return Built(x, 0f, 0f, items, fills)
        }
        for (entry in entries) entry.content = layoutBlock(entry, null)
        val width = entries.maxOfOrNull { it.marginLeft + it.content!!.width + it.marginRight } ?: 0f
        val items = mutableListOf<Placed>()
        for (entry in entries) {
            val available = width - entry.marginLeft - entry.marginRight
            val content = entry.content!!.let { if (it.fills) layoutBlock(entry, available) else it }
            val free = available - content.width
            val x = entry.marginLeft + when (entry.blockContext.align) {
                Align.LEFT -> 0f
                Align.CENTER -> free / 2
                Align.RIGHT -> free
            }
            items += Placed(x, entry.baseline, null, content)
        }
        // What fills the stack needs its width, which the stack's content sets, so it never waits further.
        return Built(width, height, depth, items, false)
    }
}

private val SIDE_NAMES = listOf("top", "right", "bottom", "left")

/**
 * The classes KaTeX 0.18 renamed with a "katex-" prefix. Zulip 13.5 runs 0.17, newer servers 0.18,
 * and messages keep the HTML they were rendered with, so both spellings come; this reads the old one.
 */
private val PREFIXED = setOf(
    "accent", "base", "fix", "hdashline", "hline", "inner", "newline", "overlay", "overline", "root", "rule", "sizing",
    "smash", "sout", "stretchy", "strut", "tag", "thinbox", "underline", "vbox",
)

private fun Element.classes(): Set<String> = classNames().mapTo(HashSet()) { name ->
    name.removePrefix("katex-").takeIf { name.startsWith("katex-") && it in PREFIXED } ?: name
}

private fun Element.has(name: String) = name in classes()

private val WHITESPACE = Regex("\\s+")
private val VIEW_BOX_SEPARATOR = Regex("[\\s,]+")
