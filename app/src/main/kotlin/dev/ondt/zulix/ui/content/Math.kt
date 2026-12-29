package dev.ondt.zulix.ui.content

import android.content.res.AssetManager
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.KatexFont
import dev.ondt.zulix.core.content.KatexLayout
import dev.ondt.zulix.core.content.KatexMeasurer
import dev.ondt.zulix.core.content.MathBox
import dev.ondt.zulix.core.content.MathOp
import dev.ondt.zulix.core.content.layoutKatex
import dev.ondt.zulix.ui.theme.WEB_EM
import dev.ondt.zulix.ui.theme.ZulixColors
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/*
 * Math as the web app shows it: the server's KaTeX layout (see core's KatexLayout.kt), drawn with
 * KaTeX's own fonts at 1.21 times the text's size (katex.css .katex), in the text's color unless the
 * TeX gave one. Formulas this can't draw show their TeX source as code, as before.
 */

/** The size of KaTeX's font next to the text around it: `.katex { font: normal 1.21em KaTeX_Main }`. */
private const val KATEX_EM = 1.21f

/** KaTeX's fonts, bundled in assets/katex, and their widths for the layout. */
internal class KatexFonts private constructor(private val assets: AssetManager) : KatexMeasurer {
    private val typefaces = EnumMap<KatexFont, Typeface>(KatexFont::class.java)

    fun typeface(font: KatexFont): Typeface = synchronized(typefaces) {
        typefaces.getOrPut(font) { Typeface.createFromAsset(assets, "katex/${font.fileName}.ttf") }
    }

    // Measured large and unhinted, so the widths are the fonts' own.
    private val measuring = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
        .apply { textSize = MEASURE_SIZE }

    override fun width(text: String, font: KatexFont): Float = synchronized(measuring) {
        measuring.typeface = typeface(font)
        measuring.measureText(text) / MEASURE_SIZE
    }

    /** Laid out formulas by their KaTeX HTML, null for those that can't be drawn. */
    private val layouts = LruCache<Pair<String, Int>, Result>(200)
    private class Result(val layout: KatexLayout?)

    /** [firstEquation] is the number of its first automatically numbered equation, counted in its message. */
    fun layout(html: String, firstEquation: Int = 1): KatexLayout? {
        val key = html to firstEquation
        layouts.get(key)?.let { return it.layout }
        return layoutKatex(html, this, firstEquation).also { layouts.put(key, Result(it)) }
    }

    /** SVG paths of roots, arrows and big delimiters, parsed once. */
    private val paths = LruCache<String, Path>(64)

    fun path(data: String): Path = paths.get(data) ?: PathParser().parsePathString(data).toPath().also { paths.put(data, it) }

    companion object {
        private const val MEASURE_SIZE = 256f

        @Volatile private var instance: KatexFonts? = null

        fun get(assets: AssetManager): KatexFonts = instance ?: synchronized(this) { instance ?: KatexFonts(assets).also { instance = it } }
    }
}

@Composable
private fun katexFonts(): KatexFonts {
    val context = LocalContext.current
    return remember(context) { KatexFonts.get(context.applicationContext.assets) }
}

/** Draws [box] with its left edge at [left] and its baseline at [baseline], [em] pixels to KaTeX's em. */
private fun DrawScope.drawMath(box: MathBox, left: Float, baseline: Float, em: Float, color: Color, fonts: KatexFonts, paint: Paint) {
    val onePixel = 1f
    for (op in box.ops) {
        val opColor = when (op) {
            is MathOp.Glyphs -> op.color
            is MathOp.Rect -> op.color
            is MathOp.Line -> op.color
            is MathOp.Path -> op.color
        }?.let { Color(it) } ?: color
        if (opColor.alpha == 0f) continue
        when (op) {
            is MathOp.Glyphs -> {
                paint.typeface = fonts.typeface(op.font)
                paint.textSize = op.size * em
                paint.color = opColor.toArgb()
                drawContext.canvas.nativeCanvas.drawText(op.text, left + op.x * em, baseline + op.y * em, paint)
            }

            is MathOp.Rect -> {
                // As in a browser, a rule never gets thinner than a pixel; it keeps its bottom edge.
                val width = max(op.width * em, onePixel)
                val height = max(op.height * em, onePixel)
                val x = left + op.x * em
                val y = baseline + (op.y + op.height) * em - height
                if (op.dashed) {
                    val horizontal = width >= height
                    val thickness = if (horizontal) height else width
                    val dash = PathEffect.dashPathEffect(floatArrayOf(3 * thickness, 3 * thickness))
                    if (horizontal) {
                        drawLine(opColor, Offset(x, y + height / 2), Offset(x + width, y + height / 2), thickness, pathEffect = dash)
                    } else {
                        drawLine(opColor, Offset(x + width / 2, y), Offset(x + width / 2, y + height), thickness, pathEffect = dash)
                    }
                } else {
                    drawRect(opColor, Offset(x, y), Size(width, height))
                }
            }

            is MathOp.Line -> drawLine(
                opColor,
                Offset(left + op.x1 * em, baseline + op.y1 * em),
                Offset(left + op.x2 * em, baseline + op.y2 * em),
                max(op.strokeWidth * em, onePixel),
            )

            is MathOp.Path -> {
                val path = fonts.path(op.data)
                clipRect(left + op.clipLeft * em, baseline + op.clipTop * em, left + op.clipRight * em, baseline + op.clipBottom * em) {
                    translate(left + op.dx * em, baseline + op.dy * em) {
                        scale(op.scaleX * em, op.scaleY * em, pivot = Offset.Zero) { drawPath(path, opColor) }
                    }
                }
            }
        }
    }
}

private fun mathPaint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

/**
 * A display formula as the web app shows it (rendered_markdown.css .katex-display, katex.css):
 * centered, and scrolling sideways when wider than the message. Its equation number, if any, sits
 * at the right edge. [fallback] shows it when it can't be drawn.
 */
@Composable
fun MathBlockView(block: Block.MathBlock, fallback: @Composable () -> Unit) {
    val fonts = katexFonts()
    val layout = remember(block.katexHtml, block.firstEquation, fonts) { block.katexHtml?.let { fonts.layout(it, block.firstEquation) } }
    if (layout == null) {
        fallback()
        return
    }
    val box = remember(layout) { layout.asBlock() }
    val tag = layout.tag
    val style = LocalTextStyle.current
    val color = style.color.takeOrElse { LocalContentColor.current }
    val em =
        with(LocalDensity.current) { (if (style.fontSize.isSpecified) style.fontSize else 16.sp).toPx() } * WEB_EM * KATEX_EM
    val paint = remember { mathPaint() }
    fun DrawScope.draw() {
        val baseline = max(box.height, tag?.height ?: 0f) * em
        drawMath(box, (size.width - box.width * em) / 2, baseline, em, color, fonts, paint)
        if (tag != null) drawMath(tag, size.width - tag.width * em, baseline, em, color, fonts, paint)
    }

    // At least as wide as the message, which the scrolling leaves as the minimum.
    fun widthIn(message: Int) = max(ceil((box.width + 2 * (tag?.width ?: 0f)) * em).toInt(), message)
    val height = ceil((max(box.height, tag?.height ?: 0f) + max(box.depth, tag?.depth ?: 0f)) * em).toInt()
    // Math reads left to right in any language, and scrolls from its left edge.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        if (LocalSelectable.current != null) {
            SelectableMath(block, ::widthIn, height) { draw() }
            return@CompositionLocalProvider
        }
        val room = remember { Ref<Int>() }
        // The empty room beside the formula and its number isn't part of them.
        val held = { at: Offset ->
            val whole = (room.value ?: 0).toFloat()
            val isOnFormula = abs(at.x - whole / 2) <= box.width * em / 2
            val isOnTag = tag != null && at.x >= whole - tag.width * em
            if (isOnFormula || isOnTag) HeldMath(block.tex) else null
        }
        Spacer(
            Modifier
                .fillMaxWidth()
                .partScroll(block)
                .holds(held)
                .wholePart()
                .layout { measurable, constraints ->
                    val width = widthIn(constraints.minWidth)
                    room.value = width
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(width, height) { placeable.place(0, 0) }
                }
                .semantics { contentDescription = block.tex }
                .drawBehind { draw() },
        )
    }
}

/** A display formula to select as one character of a text, copied as its TeX. */
@Composable
private fun SelectableMath(block: Block.MathBlock, widthIn: (message: Int) -> Int, height: Int, draw: DrawScope.() -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val placeholder = with(LocalDensity.current) {
            Placeholder(widthIn(constraints.maxWidth).toSp(), height.toSp(), PlaceholderVerticalAlign.Center)
        }
        val tex = block.tex
        val text = remember(tex) {
            buildAnnotatedString {
                pushStringAnnotation(COPIED_AS, tex)
                // A line break here would break the line the formula is on.
                appendInlineContent(BLOCK, tex.replace('\n', ' '))
                pop()
            }
        }
        Text(
            text.selectable(owner = block),
            Modifier.horizontalScroll(rememberScrollState()),
            inlineContent = mapOf(
                BLOCK to InlineTextContent(placeholder) {
                    Spacer(Modifier.fillMaxSize().semantics { contentDescription = tex }.drawBehind(draw))
                },
            ),
            softWrap = false,
            style = LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified),
        )
    }

private const val BLOCK = "math"

/**
 * Inline math in a paragraph: each of KaTeX's pieces (between which a line may break, as in the
 * web app) is a placeholder in the text, drawn on the text's baseline.
 */
internal class InlineMath(
    private val pieces: Map<Triple<String, Int, Boolean>, List<String?>>,
    val inlineContent: Map<String, InlineTextContent>,
    /** Some piece is taller than a line, so lines with math must grow as they do in a browser. */
    private val tall: Boolean,
) {
    /**
     * Writes [math] into [out]; false if it can't be drawn, for the caller to show its source. Screen readers get the source
     * too, unless it's to be [selected], where each piece is one character.
     */
    fun append(out: AnnotatedString.Builder, math: Inline.Math, inLink: Boolean, colors: ZulixColors, selected: Boolean): Boolean {
        if (math.isError) {
            out.withStyle(SpanStyle(color = colors.brokenMath)) { append(math.tex) }
            return true
        }
        val keys = math.katexHtml?.let { pieces[Triple(it, math.firstEquation, inLink)] } ?: return false
        // A line break in it would break the line the piece is on.
        val source = if (selected) "" else math.tex.trim().replace('\n', ' ')
        // The widest piece has all of it: a table's column is at least as wide as each word of the text, and only the longest
        // words are measured, which may all be from the source. Each measures as the piece it's on.
        val spoken = keys.indices.filter { keys[it] != null }.maxByOrNull { inlineContent.getValue(keys[it]!!).placeholder.width.value }
        keys.forEachIndexed { index, key ->
            // U+FFFC lets a line break before and after each piece, as between KaTeX's inline blocks. In a layout, the source
            // counts as that too.
            val text = source.takeIf { index == spoken }.orEmpty().ifEmpty { "\uFFFC" }
            if (key == null) out.append('\n') else out.appendInlineContent(key, text)
        }
        return true
    }

    /**
     * Lines that hold math taller than the line grow to fit it, as a browser's would, instead of
     * keeping the text's fixed line height and overlapping their neighbors.
     */
    fun lineStyle(style: TextStyle): TextStyle = if (!tall) {
        style
    } else {
        style.copy(lineHeightStyle = (style.lineHeightStyle ?: LineHeightStyle.Default).copy(mode = LineHeightStyle.Mode.PerLine))
    }

    companion object {
        val None = InlineMath(emptyMap(), emptyMap(), false)
    }
}

/**
 * The math in [inlines], ready for [InlineText]. Compose can't put a placeholder across the text's
 * baseline, so each piece either stands on it or is centered on the text, and is drawn with its
 * own baseline on the text's.
 */
@Composable
internal fun rememberInlineMath(inlines: List<Inline>, style: TextStyle): InlineMath {
    val found = remember(inlines) { mutableListOf<Pair<Inline.Math, Boolean>>().also { inlines.collectMath(false, it) } }
    if (found.none { !it.first.isError && it.first.katexHtml != null }) return InlineMath.None
    val fonts = katexFonts()
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val colors = ZulixTheme.colors
    val textColor = style.color.takeOrElse { LocalContentColor.current }
    val fontSize = if (style.fontSize.isSpecified) style.fontSize else 16.sp
    val fontPx = with(density) { fontSize.toPx() }
    val typeface = resolver.resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal, style.fontStyle ?: FontStyle.Normal)
        .value as? Typeface
    val lineHeightPx = with(density) { if (style.lineHeight.isSpecified) style.lineHeight.toPx() else fontPx * 1.4f }
    return remember(found, fonts, fontPx, typeface, textColor, colors.link, lineHeightPx) {
        // The text's ascent and descent as Compose's placeholder span reads them, from the same paint.
        val metrics = Paint().apply {
            this.typeface = typeface
            textSize = fontPx
        }.fontMetricsInt
        val em = fontPx * WEB_EM * KATEX_EM
        // How far the text's line reaches below the baseline: its descent and half the leading.
        val lineBelow = metrics.descent + max(0f, lineHeightPx - (metrics.descent - metrics.ascent)) / 2
        val pieces = HashMap<Triple<String, Int, Boolean>, List<String?>>()
        val content = HashMap<String, InlineTextContent>()
        var tall = false
        for ((math, inLink) in found) {
            val html = math.katexHtml ?: continue
            val pieceKey = Triple(html, math.firstEquation, inLink)
            if (math.isError || pieceKey in pieces) continue
            val layout = fonts.layout(html, math.firstEquation) ?: continue
            val color = if (inLink) colors.link else textColor
            val id = pieces.size
            pieces[pieceKey] = layout.pieces.mapIndexed { index, piece ->
                val box = (piece as? KatexLayout.Piece.Box)?.box ?: return@mapIndexed null
                val above = box.height * em
                val below = box.depth * em
                val align: PlaceholderVerticalAlign
                val heightPx: Int
                val baseline: Float
                if (below <= lineBelow) {
                    // Most pieces reach no lower than the text's own line: one standing on the baseline
                    // lets the line grow only upwards, as the web app's does.
                    align = PlaceholderVerticalAlign.AboveBaseline
                    heightPx = ceil(above).toInt()
                    baseline = heightPx.toFloat()
                } else {
                    // A deeper one is centered on the text instead (TextCenter puts its top at
                    // baseline + (ascent + descent - height) / 2, in whole pixels), tall enough to
                    // reach the formula's top and bottom, so the line grows both ways.
                    align = PlaceholderVerticalAlign.TextCenter
                    heightPx =
                        ceil(max(2 * above + metrics.ascent + metrics.descent, 2 * below - metrics.ascent - metrics.descent)).toInt() + 2
                    baseline = -((metrics.ascent + metrics.descent - heightPx) / 2).toFloat()
                }
                if (heightPx > lineHeightPx) tall = true
                val key = "math:$id:$index"
                val paint = mathPaint()
                content[key] = InlineTextContent(Placeholder((box.width * WEB_EM * KATEX_EM).em, ((heightPx - 0.01f) / fontPx).em, align)) {
                    Spacer(Modifier.fillMaxSize().drawBehind { drawMath(box, 0f, baseline, em, color, fonts, paint) })
                }
                key
            }
        }
        InlineMath(pieces, content, tall)
    }
}

private fun List<Inline>.collectMath(inLink: Boolean, out: MutableList<Pair<Inline.Math, Boolean>>) {
    for (inline in this) {
        when (inline) {
            is Inline.Math -> out += inline to inLink
            is Inline.Styled -> inline.children.collectMath(inLink, out)
            is Inline.Link -> inline.children.collectMath(true, out)
            else -> Unit
        }
    }
}
