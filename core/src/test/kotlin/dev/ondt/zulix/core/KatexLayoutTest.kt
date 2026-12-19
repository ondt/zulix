package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.KatexFont
import dev.ondt.zulix.core.content.KatexLayout
import dev.ondt.zulix.core.content.KatexMeasurer
import dev.ondt.zulix.core.content.MathBox
import dev.ondt.zulix.core.content.MathOp
import dev.ondt.zulix.core.content.layoutKatex
import dev.ondt.zulix.core.content.parseMessageContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KaTeX 0.17.0's output, as Zulip 13.5 sends it, laid out as katex.css would. The corpus is
 * KaTeX's rendering of a list of formulas using most of what it supports, inline and as display.
 */
class KatexLayoutTest {
    /** Every character half an em wide, so positions are easy to work out. */
    private val measurer = KatexMeasurer { text, _ -> text.length * 0.5f }

    private class Case(val tex: String, val display: Boolean, val html: String)

    private val corpus: List<Case> by lazy {
        val json = javaClass.getResource("/katex_corpus.json")!!.readText()
        Json.parseToJsonElement(json).jsonArray.map {
            val case = it.jsonObject
            Case(
                case.getValue("tex").jsonPrimitive.content,
                case.getValue("display").jsonPrimitive.boolean,
                case.getValue("html").jsonPrimitive.content,
            )
        }
    }

    private fun katexHtml(html: String) = Jsoup.parseBodyFragment(html).apply { outputSettings().prettyPrint(false) }
        .selectFirst(".katex-html")!!.outerHtml()

    private fun layout(tex: String, display: Boolean = false): KatexLayout {
        val case = corpus.first { it.tex == tex && it.display == display }
        return assertNotNull(layoutKatex(katexHtml(case.html), measurer))
    }

    private fun <T> assertNotNull(value: T?): T {
        assertNotNull(null, value)
        return value!!
    }

    private fun KatexLayout.boxes() = pieces.filterIsInstance<KatexLayout.Piece.Box>().map { it.box }

    private fun MathBox.glyph(text: String) = ops.filterIsInstance<MathOp.Glyphs>().first { it.text == text }

    @Test fun laysOutEverythingButCommutativeDiagrams() {
        val failed = corpus.filter { layoutKatex(katexHtml(it.html), measurer) == null }.map { it.tex }
        assertEquals(listOf("\\begin{CD} A @>a>> B \\\\ @VbVV @AAcA \\\\ C @= D \\end{CD}"), failed)
    }

    @Test fun placesEverythingAtFinitePositions() {
        for (case in corpus) {
            val layout = layoutKatex(katexHtml(case.html), measurer) ?: continue
            for (box in layout.boxes() + listOfNotNull(layout.tag)) {
                assertTrue(case.tex, box.width.isFinite() && box.height.isFinite() && box.depth.isFinite())
                for (op in box.ops) {
                    val numbers = when (op) {
                        is MathOp.Glyphs -> listOf(op.x, op.y, op.size)
                        is MathOp.Rect -> listOf(op.x, op.y, op.width, op.height)
                        is MathOp.Line -> listOf(op.x1, op.y1, op.x2, op.y2)
                        is MathOp.Path -> listOf(op.scaleX, op.scaleY, op.dx, op.dy, op.clipLeft, op.clipRight)
                    }
                    assertTrue("${case.tex}: $op", numbers.all { it.isFinite() })
                }
            }
        }
    }

    @Test fun placesAFractionAsKatexSays() {
        // \frac{a}{b} + x^2_i: a null delimiter of 0.12em each side, then the fraction's stack.
        val fraction = layout("\\frac{a}{b} + x^2_i").boxes().first()
        // The numerator: top -3.394em on a 3em strut, at the script size 0.7.
        val a = fraction.glyph("a")
        assertEquals(-0.394f, a.y, 1e-4f)
        assertEquals(0.7f, a.size, 1e-4f)
        assertEquals(KatexFont.MATH_ITALIC, a.font)
        // Centered over the line, which is as wide as the wider of the two: both 0.35em here.
        assertEquals(0.12f, a.x, 1e-4f)
        val b = fraction.glyph("b")
        assertEquals(0.345f, b.y, 1e-4f)
        // The line: its 0.04em bottom border ends at top -3.23em + 3em.
        val line = fraction.ops.filterIsInstance<MathOp.Rect>().single()
        assertEquals(-0.23f - 0.04f, line.y, 1e-4f)
        assertEquals(0.04f, line.height, 1e-4f)
        assertEquals(0.12f, line.x, 1e-4f)
        assertEquals(0.35f, line.width, 1e-4f)
        // The strut gives the base its depth; its height is that of KaTeX_Main's 1.2em line box,
        // which reaches higher: (1.2 + 0.903 - 0.272) / 2.
        assertEquals(0.9155f, fraction.height, 1e-4f)
        assertEquals(0.345f, fraction.depth, 1e-4f)
    }

    @Test fun placesScriptsAndSpacing() {
        val base = layout("\\frac{a}{b} + x^2_i").boxes()
        // The first base ends with the + and its medium spaces of 0.2222em on each side.
        val plus = base[0].glyph("+")
        assertEquals(0.12f + 0.35f + 0.12f + 0.2222f, plus.x, 1e-4f)
        assertEquals(KatexFont.MAIN_REGULAR, plus.font)
        val scripts = base[1]
        assertEquals(-0.363f, scripts.glyph("2").y, 1e-4f)
        assertEquals(0.2587f, scripts.glyph("i").y, 1e-4f)
        assertEquals(0.5f, scripts.glyph("2").x, 1e-4f)
    }

    @Test fun splitsInlineMathWhereALineMayBreak() {
        assertEquals(2, layout("\\frac{a}{b} + x^2_i").boxes().size)
        // \\ in inline math is a forced break.
        val breaks = layout("a \\\\ b").pieces
        assertTrue(breaks.any { it == KatexLayout.Piece.Break })
        val block = layout("a \\\\ b").asBlock()
        assertTrue(block.depth > 1f)
    }

    @Test fun usesTheFontsOfKatexClasses() {
        val box = layout("\\mathbb{R} \\mathcal{F} \\mathfrak{g} \\mathscr{L} \\mathrm{d} \\mathbf{v} \\mathit{x} \\mathsf{S} \\mathtt{t}")
            .asBlock()
        val fonts = box.ops.filterIsInstance<MathOp.Glyphs>().associate { it.text to it.font }
        assertEquals(KatexFont.AMS_REGULAR, fonts["R"])
        assertEquals(KatexFont.CALIGRAPHIC_REGULAR, fonts["F"])
        assertEquals(KatexFont.FRAKTUR_REGULAR, fonts["g"])
        assertEquals(KatexFont.SCRIPT_REGULAR, fonts["L"])
        assertEquals(KatexFont.MAIN_REGULAR, fonts["d"])
        assertEquals(KatexFont.MAIN_BOLD, fonts["v"])
        assertEquals(KatexFont.MAIN_ITALIC, fonts["x"])
        assertEquals(KatexFont.SANS_SERIF_REGULAR, fonts["S"])
        assertEquals(KatexFont.TYPEWRITER_REGULAR, fonts["t"])
    }

    @Test fun drawsBigOperatorsInTheirSizeFont() {
        val sum = layout("\\sum_{i=1}^{n} i^2", display = true).asBlock().glyph("∑")
        assertEquals(KatexFont.SIZE2_REGULAR, sum.font)
        // Its limits are centered on it and use the script size.
        val n = layout("\\sum_{i=1}^{n} i^2", display = true).asBlock().glyph("n")
        assertEquals(0.7f, n.size, 1e-4f)
        assertEquals(-4.3f + 3.05f, n.y, 1e-4f)
    }

    @Test fun stretchesTheRootOverItsContent() {
        val root = layout("\\sqrt{x}").asBlock()
        val path = root.ops.filterIsInstance<MathOp.Path>().single()
        // KaTeX's viewBox is 400000 by 1080 units for a 1.08em tall root: 1/1000 em a unit.
        assertEquals(0.001f, path.scaleX, 1e-6f)
        // Clipped to the content's width plus the 0.833em the root sign takes.
        assertEquals(0.833f + 0.5f, path.clipRight - path.clipLeft, 1e-4f)
        assertEquals(1.08f, path.clipBottom - path.clipTop, 1e-4f)
        // Its block's baseline is at top -2.7603em on a 3em strut, and it hangs 1.08em above that.
        assertEquals(0.2397f - 1.08f, path.clipTop, 1e-4f)
    }

    @Test fun centersMatrixColumns() {
        val matrix = layout("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}").asBlock()
        val a = matrix.glyph("a")
        val c = matrix.glyph("c")
        assertEquals(a.x, c.x, 1e-4f)
        assertTrue(c.y > a.y)
        // The parentheses are big delimiters, drawn from the Size fonts.
        assertEquals(KatexFont.SIZE3_REGULAR, matrix.glyph("(").font)
    }

    @Test fun keepsExplicitColors() {
        val box = layout("\\color{red}{x} + \\textcolor{blue}{y}").asBlock()
        assertEquals(0xFFFF0000.toInt(), box.glyph("x").color)
        assertEquals(0xFF0000FF.toInt(), box.glyph("y").color)
        // \color applies to the rest of its group, as in LaTeX.
        assertEquals(0xFFFF0000.toInt(), box.glyph("+").color)
        assertNull(layout("\\frac{a}{b} + x^2_i").asBlock().glyph("a").color)
    }

    /** The corpus leaves out KaTeX's MathML; this puts back the part with the TeX. */
    private fun withSource(case: Case) = case.html.replaceFirst(
        "<span class=\"katex\">",
        "<span class=\"katex\"><span class=\"katex-mathml\"><math><semantics><mrow></mrow>" +
            "<annotation encoding=\"application/x-tex\">${case.tex}</annotation></semantics></math></span>",
    )

    @Test fun readsMathFromMessages() {
        val inline = withSource(corpus.first { it.tex == "\\sqrt{x}" && !it.display })
        val display = withSource(corpus.first { it.tex == "\\sqrt{x}" && it.display })
        val blocks = parseMessageContent(
            "<p>root $inline.</p><p>$display</p>" +
                "<p><span class=\"tex-error\">$$\\error{a}$$</span></p>",
        ).blocks
        val math = (blocks[0] as Block.Paragraph).inlines[1] as Inline.Math
        assertEquals("\\sqrt{x}", math.tex)
        assertNotNull(layoutKatex(math.katexHtml!!, measurer))
        val block = blocks[1] as Block.MathBlock
        assertEquals("\\sqrt{x}", block.tex)
        assertNotNull(layoutKatex(block.katexHtml!!, measurer))
        assertEquals(Inline.Math("$$\\error{a}$$", isError = true), (blocks[2] as Block.Paragraph).inlines.single())
        // Copying gives the TeX.
        assertEquals(
            "root \\sqrt{x}.\n\\sqrt{x}\n$$\\error{a}$$",
            parseMessageContent(
                "<p>root $inline.</p><p>$display</p><p><span class=\"tex-error\">$$\\error{a}$$</span></p>",
            ).plainText,
        )
    }

    @Test fun readsEveryServerFixtureWithMath() {
        val json = javaClass.getResource("/markdown_test_cases.json")!!.readText()
        val cases = Json.parseToJsonElement(json).jsonObject.getValue("regular_tests").jsonArray
        var count = 0
        for (case in cases) {
            val html = case.jsonObject.getValue("expected_output").jsonPrimitive.content
            if ("katex-html" !in html) continue
            for (block in parseMessageContent(html).blocks) {
                val sources = when (block) {
                    is Block.MathBlock -> listOf(block.katexHtml)
                    is Block.Paragraph -> block.inlines.filterIsInstance<Inline.Math>().map { it.katexHtml }
                    else -> emptyList()
                }
                for (source in sources.filterNotNull()) {
                    assertNotNull(case.jsonObject["name"].toString(), layoutKatex(source, measurer))
                    count++
                }
            }
        }
        assertTrue(count >= 10)
    }

    @Test fun refusesWhatItCannotDraw() {
        assertNull(layoutKatex("<span class=\"katex-html\"><span class=\"base\"><img src=\"x\"></span></span>", measurer))
        assertNull(layoutKatex("<span class=\"katex-html\"><span class=\"base\" style=\"height:1cm\"></span></span>", measurer))
        assertNull(layoutKatex("<p>not KaTeX</p>", measurer))
    }

    /** KaTeX 0.18, on newer servers, prefixes 20 of its classes with "katex-"; both spellings must draw the same. */
    @Test fun readsKatex18ClassNames() {
        val renamed = listOf(
            "accent", "base", "fix", "hdashline", "hline", "inner", "newline", "overlay", "overline", "root",
            "rule", "sizing", "smash", "sout", "stretchy", "strut", "tag", "thinbox", "underline", "vbox",
        )
        for (case in corpus.filter { it.tex.startsWith("\\sqrt[3]") || it.tex.startsWith("\\not=") || it.tex.startsWith("\\hat{x}") }) {
            val old = katexHtml(case.html)
            val new = Regex("class=\"([^\"]*)\"").replace(old) { match ->
                "class=\"" + match.groupValues[1].split(' ').joinToString(" ") { if (it in renamed) "katex-$it" else it } + "\""
            }
            assertTrue(new != old)
            val before = layoutKatex(old, measurer)!!.asBlock()
            val after = layoutKatex(new, measurer)!!.asBlock()
            assertEquals(case.tex, before.ops, after.ops)
            assertEquals(before.width, after.width, 0f)
        }
    }

    @Test fun putsTheEquationNumberAside() {
        val layout = layout("\\tag{1} E = mc^2", display = true)
        assertEquals("(", layout.tag!!.ops.filterIsInstance<MathOp.Glyphs>().first().text)
        assertTrue(layout.asBlock().ops.none { it is MathOp.Glyphs && it.text == "(" })
    }

    @Test fun readsEachParagraphOfAMathBlock() {
        // The server renders each paragraph of a math block on its own, all in one <p>.
        val one = withSource(corpus.first { it.tex == "\\sqrt{x}" && it.display })
        val two = withSource(corpus.first { it.tex == "\\sqrt[3]{x+y}" && it.display })
        val blocks = parseMessageContent("<p>$one\n\n$two</p>").blocks
        assertEquals(listOf("\\sqrt{x}", "\\sqrt[3]{x+y}"), blocks.map { (it as Block.MathBlock).tex })
    }

    @Test fun drawsStretchyArrowsInTwoHalves() {
        val arrows = layout("\\overrightarrow{AB} \\overleftarrow{CD} \\overleftrightarrow{EF}").boxes()
            .flatMap { it.ops }.filterIsInstance<MathOp.Path>()
        // Two single arrows and the double one's two halves, each clipped to its own half.
        assertEquals(4, arrows.size)
        val (left, right) = arrows.takeLast(2)
        assertEquals(left.clipRight - left.clipLeft, right.clipRight - right.clipLeft, 1e-4f)
        assertTrue(right.clipLeft < left.clipRight)
    }
}
