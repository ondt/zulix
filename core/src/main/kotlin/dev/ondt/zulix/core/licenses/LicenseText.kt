package dev.ondt.zulix.core.licenses

import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent

/**
 * A file of licenses/ as the app's licenses screen shows it. License texts stay exactly as written,
 * line for line ([Verbatim]); Zulix's own documents, written in Markdown, are drawn like messages
 * ([Document]), from the HTML the build makes of them (the root build.gradle.kts, licenseDocuments).
 */
sealed interface LicenseFile {
    data class Verbatim(val lines: List<String>) : LicenseFile
    data class Document(val content: MessageContent) : LicenseFile
}

/** Zulix's own documents in licenses/, which the app has as HTML. The other .md files are license texts. */
val licenseDocuments = setOf("THIRDPARTY.md", "libraries.md")

/** The asset the app reads for the file [name] of licenses/: a document's HTML, or the file itself. */
fun licenseAsset(name: String) = if (name in licenseDocuments) "$name.html" else name

/** Lays out the file [name] of licenses/, from [text], the content of its [licenseAsset]. */
fun formatLicenseFile(name: String, text: String): LicenseFile =
    if (name in licenseDocuments) LicenseFile.Document(parseMessageContent(text))
    else LicenseFile.Verbatim(text.lines().map { it.trimEnd().replace("\t", "    ").replace("\u000C", "") }.dropLastWhile { it.isEmpty() })
