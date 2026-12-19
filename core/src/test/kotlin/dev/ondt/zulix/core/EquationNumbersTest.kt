package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.KatexMeasurer
import dev.ondt.zulix.core.content.MathOp
import dev.ondt.zulix.core.content.layoutKatex
import dev.ondt.zulix.core.content.parseMessageContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * KaTeX numbers {equation}, {align} and the like with a CSS counter; Zulix counts them through
 * each message. The fixtures are KaTeX 0.17.0's display output for each environment.
 */
class EquationNumbersTest {
    private val measurer = KatexMeasurer { text, _ -> text.length * 0.5f }

    private val katex: Map<String, String> by lazy {
        val json = javaClass.getResource("/katex_numbering.json")!!.readText()
        Json.parseToJsonElement(json).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    /** The numbers and tags shown beside each display formula of [html], in order. */
    private fun numbers(html: String): List<List<String>> = parseMessageContent(html).blocks
        .filterIsInstance<Block.MathBlock>()
        .map { block ->
            val layout = layoutKatex(block.katexHtml!!, measurer, block.firstEquation)!!
            // The tag's text, split where each number or tag starts.
            val text = layout.tag?.ops?.filterIsInstance<MathOp.Glyphs>()?.joinToString("") { it.text }.orEmpty()
            Regex("""\([^()]*\)""").findAll(text).map { it.value }.toList()
        }

    @Test fun countsThroughTheMessage() {
        val html = "<p>${katex["equation"]}</p><p>Then</p><p>${katex["tag"]}</p><p>${katex["align"]}</p>" +
            "<p>${katex["nonumber"]}</p>"
        assertEquals(listOf(listOf("(1)"), listOf("(A)"), listOf("(2)", "(3)"), listOf("(4)")), numbers(html))
    }

    @Test fun startsAgainInEachMessage() {
        assertEquals(listOf(listOf("(1)"), listOf("(2)", "(3)")), numbers("<p>${katex["equation"]}</p><p>${katex["align"]}</p>"))
        assertEquals(listOf(listOf("(1)", "(2)")), numbers("<p>${katex["align"]}</p>"))
    }

    @Test fun countsFormulasNestedInOtherBlocks() {
        val html = "<blockquote><p>${katex["align"]}</p></blockquote><ul><li><p>${katex["equation"]}</p></li></ul>"
        val blocks = parseMessageContent(html).blocks
        val quoted = (blocks[0] as Block.Quote).blocks.single() as Block.MathBlock
        val listed = (blocks[1] as Block.ItemList).items.single().single() as Block.MathBlock
        assertEquals(1, quoted.firstEquation)
        assertEquals(3, listed.firstEquation)
    }

    @Test fun leavesMessagesWithoutNumbersAlone() {
        val blocks = parseMessageContent("<p>${katex["tag"]}</p><p>${katex["tag"]}</p>").blocks
        assertEquals(listOf(1, 1), blocks.map { (it as Block.MathBlock).firstEquation })
    }
}
