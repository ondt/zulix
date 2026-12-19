package dev.ondt.zulix.core.licenses

import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent

/**
 * A file of licenses/ as the app's licenses screen shows it. License texts stay exactly as written,
 * line for line ([Verbatim]); Zulix's own documents, written in Markdown, are drawn like messages
 * ([Document]), from the HTML the build makes of them (the root build.gradle.kts, licenseDocuments);
 * Zulix's NOTICE is plain text in the screen's font, like an index line's note ([Note]).
 */
sealed interface LicenseFile {
    data class Verbatim(val lines: List<String>) : LicenseFile
    data class Document(val content: MessageContent) : LicenseFile
    data class Note(val text: String) : LicenseFile
}

/** Zulix's NOTICE, which the app's build copies in from the repository's root (app/build.gradle.kts). */
const val zulixNotice = "Zulix-NOTICE.txt"

/** Zulix's own documents in licenses/, which the app has as HTML. The other .md files are license texts. */
val licenseDocuments = setOf("THIRDPARTY.md", "libraries.md")

/** The asset the app reads for the file [name] of licenses/: a document's HTML, or the file itself. */
fun licenseAsset(name: String) = if (name in licenseDocuments) "$name.html" else name

/** Lays out the file [name] of licenses/, from [text], the content of its [licenseAsset]. */
fun formatLicenseFile(name: String, text: String): LicenseFile =
    if (name in licenseDocuments) LicenseFile.Document(parseMessageContent(text))
    else if (name == zulixNotice) LicenseFile.Note(formatNotice(text))
    else LicenseFile.Verbatim(text.lines().map { it.trimEnd().replace("\t", "    ").replace("\u000C", "") }.dropLastWhile { it.isEmpty() })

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
