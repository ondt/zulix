package dev.ondt.zulix.core.licenses

import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent

/**
 * A part of a file of licenses/ as the app's licenses screen shows it. License texts stay exactly as
 * written, line for line ([Verbatim]); Zulix's own documents, written in Markdown, are drawn like
 * messages ([Document]), from the HTML the build makes of them (the root build.gradle.kts,
 * licenseDocuments). Zulix's NOTICE, and the notice above an OFL's text, are plain text in the
 * screen's font, like an index line's note ([Note]).
 */
sealed interface LicenseFile {
    data class Verbatim(val lines: List<String>) : LicenseFile
    data class Document(val content: MessageContent) : LicenseFile
    data class Note(val text: String) : LicenseFile
}

/** Zulix's NOTICE, which the app's build copies in from the repository's root (app/build.gradle.kts). */
const val ZULIX_NOTICE = "Zulix-NOTICE.txt"

/** Zulix's own documents in licenses/, which the app has as HTML. The other .md files are license texts. */
val licenseDocuments = setOf("THIRDPARTY.md", "libraries.md")

/** The asset the app reads for the file [name] of licenses/: a document's HTML, or the file itself. */
fun licenseAsset(name: String) = if (name in licenseDocuments) "$name.html" else name

/** Lays out the file [name] of licenses/, from [text], the content of its [licenseAsset]. */
fun formatLicenseFile(name: String, text: String): List<LicenseFile> = when {
    name in licenseDocuments -> listOf(LicenseFile.Document(parseMessageContent(text)))

    name == ZULIX_NOTICE -> listOf(LicenseFile.Note(formatNotice(text)))

    else -> {
        val lines = text.lines().map { it.trimEnd().replace("\t", "    ").replace("\u000C", "") }.dropLastWhile { it.isEmpty() }
        val (notice, license) = splitOflNotice(lines)
        val noticeLines = notice.dropLastWhile { it.isEmpty() }
        // The notice keeps its lines, as its authors wrote it, only not in the license's font.
        if (noticeLines.isEmpty()) {
            listOf(LicenseFile.Verbatim(license))
        } else {
            listOf(LicenseFile.Note(noticeLines.joinToString("\n")), LicenseFile.Verbatim(license))
        }
    }
}

/**
 * [lines] split where the text of the SIL Open Font License starts, at its banner, a line of dashes
 * over "SIL OPEN FONT LICENSE": the font's notice above it (its copyright and that it is under the
 * OFL, with the blank lines after it), and the license. The notice is empty for other texts.
 */
fun splitOflNotice(lines: List<String>): Pair<List<String>, List<String>> {
    val banner = lines.indices.firstOrNull { i ->
        lines[i].length >= 10 && lines[i].all { it == '-' } && lines.getOrNull(i + 1)?.startsWith("SIL OPEN FONT LICENSE") == true
    } ?: 0
    return lines.take(banner) to lines.drop(banner)
}

/**
 * Zulix's own NOTICE [text] as running text: its paragraphs, which blank lines separate, with the lines
 * the file wraps them at joined, except the first, a NOTICE's heading of name and copyright, which
 * keeps its lines. Third-party texts are never reflowed like this; they stay [LicenseFile.Verbatim].
 */
fun formatNotice(text: String): String {
    val paragraphs = text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n"))
        .map { paragraph -> paragraph.lines().map { it.trim() }.filter { it.isNotEmpty() } }
        .filter { it.isNotEmpty() }
    return paragraphs.mapIndexed { index, lines -> lines.joinToString(if (index == 0) "\n" else " ") }
        .joinToString("\n\n")
}
