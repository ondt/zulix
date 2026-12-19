package dev.ondt.zulix.core

import dev.ondt.zulix.core.licenses.LicenseBlock
import dev.ondt.zulix.core.licenses.LicenseLine
import dev.ondt.zulix.core.licenses.LicenseSpan
import dev.ondt.zulix.core.licenses.formatLicenseFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseTextTest {
    private fun lines(blocks: List<LicenseBlock>) = blocks.map { block ->
        when (block) {
            is LicenseBlock.Heading -> listOf("#${block.level} " + block.spans.joinToString("") { it.text })
            is LicenseBlock.Paragraph -> block.lines.map { line ->
                (if (line.isBullet) "• " else "") + line.spans.joinToString("") { it.text }
            }
            is LicenseBlock.Preformatted -> block.lines
        }
    }

    @Test fun licenseTextsKeepEveryLineAsWritten() {
        val text = "   1. Definitions.\n\n      \"Work\" shall mean the work,\n      whether in Source\n# not a heading **kept**\n\n"
        assertEquals(listOf(LicenseBlock.Preformatted(text.lines().dropLast(2))), formatLicenseFile("Apache-2.0.txt", text))
    }

    @Test fun markdownLicenseTextsAreNotReadAsMarkdown() {
        val file = File("../licenses/FontAwesome-OFL.md")
        assertEquals(listOf(LicenseBlock.Preformatted(file.readText().lines().map { it.trimEnd() }.dropLastWhile { it.isEmpty() })),
            formatLicenseFile(file.name, file.readText()))
    }

    @Test fun documentsGetHeadingsJoinedParagraphsListsAndInlineStyles() {
        val blocks = formatLicenseFile("libraries.md",
            "# Title\n\nSome `code` and **bold**,\na [link](https://x.org).\n\n- one\n  more\n- two")
        assertEquals(listOf(
            LicenseBlock.Heading(1, listOf(LicenseSpan("Title"))),
            LicenseBlock.Paragraph(listOf(LicenseLine(listOf(LicenseSpan("Some "), LicenseSpan("code", isCode = true),
                LicenseSpan(" and "), LicenseSpan("bold", isBold = true), LicenseSpan(", a "), LicenseSpan("link"),
                LicenseSpan("."))))),
            LicenseBlock.Paragraph(listOf(LicenseLine(listOf(LicenseSpan("one more")), isBullet = true),
                LicenseLine(listOf(LicenseSpan("two")), isBullet = true)))), blocks)
    }

    @Test fun documentTablesBecomeOneBlockPerRow() = assertEquals(
        listOf(listOf("Lucide", "Files: 23", "License: ISC"), listOf("Feather", "Files: 17", "License: MIT")),
        lines(formatLicenseFile("THIRDPARTY.md",
            "| From | Files | License |\n| --- | --- | --- |\n| Lucide | 23 | ISC |\n| Feather | 17 | MIT |")))

    @Test fun documentFencedBlocksKeepTheirLines() = assertEquals(
        listOf(listOf("Files: a.xml", "       b.xml", "Comment: One", " two."), listOf("After")),
        lines(formatLicenseFile("THIRDPARTY.md", "```text\nFiles: a.xml\n       b.xml\nComment: One\n two.\n```\nAfter")))

    @Test fun theRealDocumentsParse() {
        for (name in listOf("THIRDPARTY.md", "libraries.md")) {
            val blocks = formatLicenseFile(name, File("../licenses/$name").readText())
            assert(blocks.any { it is LicenseBlock.Heading } && blocks.none { b ->
                b is LicenseBlock.Paragraph && b.lines.any { l -> l.spans.any { it.text.contains("`") || it.text.contains("**") } }
            }) { name }
        }
    }

    @Test fun everyFileLaysOut() {
        for (file in File("../licenses").listFiles()!!) {
            val blocks = formatLicenseFile(file.name, file.readText())
            assert(blocks.isNotEmpty()) { file.name }
        }
    }

    @Test fun formFeedsAreLeftOut() = assertEquals(listOf(LicenseBlock.Preformatted(listOf("a", "", "b"))),
        formatLicenseFile("notices.txt", "a\n\u000C\nb"))
}
