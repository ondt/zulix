package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.licenses.LicenseFile
import dev.ondt.zulix.core.licenses.formatLicenseFile
import dev.ondt.zulix.core.licenses.formatNotice
import dev.ondt.zulix.core.licenses.licenseAsset
import dev.ondt.zulix.core.licenses.licenseDocuments
import dev.ondt.zulix.core.licenses.zulixNotice
import java.io.File
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseTextTest {
    /** The HTML the root project's licenseDocuments makes; core's build.gradle.kts passes its folder. */
    private val html = File(System.getProperty("zulix.licenseDocuments"))

    @Test fun licenseTextsKeepEveryLineAsWritten() {
        val text = "   1. Definitions.\n\n      \"Work\" shall mean the work,\n      whether in Source\n# not a heading **kept**\n\n"
        assertEquals(LicenseFile.Verbatim(text.lines().dropLast(2)), formatLicenseFile("Apache-2.0.txt", text))
    }

    @Test fun markdownLicenseTextsAreLicenseTexts() {
        val file = File("../licenses/FontAwesome-OFL.md")
        assertEquals("FontAwesome-OFL.md", licenseAsset(file.name))
        assertEquals(LicenseFile.Verbatim(file.readText().lines().map { it.trimEnd() }.dropLastWhile { it.isEmpty() }),
            formatLicenseFile(file.name, file.readText()))
    }

    @Test fun documentsAreReadFromTheirHtml() = assertEquals("THIRDPARTY.md.html", licenseAsset("THIRDPARTY.md"))

    /** Every heading, table and fenced block of the Markdown comes out as the block a message would have. */
    @Test fun theDocumentsHtmlIsMessageHtml() {
        val known = setOf("p", "h1", "h2", "h3", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td",
            "pre", "code", "strong", "em", "a", "br")
        for (name in licenseDocuments) {
            val source = File("../licenses/$name").readText()
            val text = html.resolve(licenseAsset(name)).readText()
            val tags = Jsoup.parseBodyFragment(text).body().select("*").drop(1).map { it.normalName() }.toSet()
            assertTrue("$name has ${tags - known}", (tags - known).isEmpty())

            val blocks = (formatLicenseFile(name, text) as LicenseFile.Document).content.blocks
            val lines = source.lines()
            assertEquals(name, lines.count { it.startsWith("#") }, blocks.count { it is Block.Heading })
            assertEquals(name, lines.count { it.startsWith("```") } / 2, blocks.count { it is Block.Code })
            assertEquals(name, lines.count { it.startsWith("| ---") }, blocks.count { it is Block.Table })
            assertTrue(name, blocks.all { it is Block.Heading || it is Block.Paragraph || it is Block.ItemList ||
                it is Block.Code || it is Block.Table })
            // Nothing of the Markdown is left over as text.
            val shown = Jsoup.parseBodyFragment(text).body().select("p, li, td, th, h1, h2, h3").text()
            assertTrue(name, listOf("```", "**", "| ---", "](").none { it in shown })
            // A paragraph's lines are joined, not broken where the file wraps them.
            assertTrue(name, Jsoup.parseBodyFragment(text).body().select("p, li").none { "\n" in it.wholeText() })
        }
    }

    @Test fun everyFileLaysOut() {
        for (file in File("../licenses").listFiles()!!) {
            val text = if (file.name in licenseDocuments) html.resolve(licenseAsset(file.name)).readText() else file.readText()
            when (val laidOut = formatLicenseFile(file.name, text)) {
                is LicenseFile.Verbatim -> assertTrue(file.name, laidOut.lines.isNotEmpty())
                is LicenseFile.Document -> assertTrue(file.name, laidOut.content.blocks.isNotEmpty())
                is LicenseFile.Note -> assertTrue(file.name, laidOut.text.isNotEmpty())
            }
        }
    }

    @Test fun formFeedsAreLeftOut() =
        assertEquals(LicenseFile.Verbatim(listOf("a", "", "b")), formatLicenseFile("notices.txt", "a\n\u000C\nb"))

    /** The NOTICE's heading keeps its lines; its other paragraphs are joined where the file wraps them. */
    @Test fun theNoticeIsRunningText() {
        val text = "Zulix\nCopyright 2026 Someone\n\nLicensed under the License\n(see LICENSE).\n\n\nMore, listed in\n  a/b.md and c.md.\n"
        assertEquals("Zulix\nCopyright 2026 Someone\n\nLicensed under the License (see LICENSE).\n\nMore, listed in a/b.md and c.md.",
            formatNotice(text))
        assertEquals(LicenseFile.Note(formatNotice(text)), formatLicenseFile(zulixNotice, text))
        assertEquals("a\nb\n\nc d", formatNotice("a\r\nb\r\n \r\nc\r\nd\r\n"))
    }

    @Test fun theRepositorysNoticeLaysOut() {
        val notice = formatNotice(File("../NOTICE").readText())
        assertTrue(notice, notice.startsWith("Zulix\nCopyright "))
        // Every paragraph after the heading is one line.
        assertTrue(notice, notice.split("\n\n").drop(1).let { it.isNotEmpty() && it.none { "\n" in it } })
    }
}
