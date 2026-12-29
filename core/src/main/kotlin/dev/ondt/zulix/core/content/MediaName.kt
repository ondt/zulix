package dev.ondt.zulix.core.content

/** What to call it, see [mediaName]. */
val Image.name: String get() = mediaName(title, originalUrl, kind)

/**
 * What to call an image or video: its [title] on one line, else the name of the file at [url], else empty. The web app falls back to
 * the whole URL (lightbox.ts). The server lets a title through that shows nothing, such as a zero-width space in a link or a space in
 * an image's alt text.
 */
fun mediaName(title: String, url: String, kind: MediaKind): String {
    val given = title.onOneLine()
    if (given.isVisible()) return given
    // The page of a site's video isn't a file.
    if (kind != MediaKind.IMAGE && kind != MediaKind.VIDEO) return ""
    return fileNameIn(url)?.onOneLine()?.takeIf { it.isVisible() }.orEmpty()
}

private fun fileNameIn(url: String): String? {
    val name = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfterLast('/', "")
    // Bytes that aren't UTF-8 stay encoded.
    return (decoded(name)?.takeUnless { '\uFFFD' in it } ?: name).takeIf { '.' in it.trim('.') }
}

private fun String.onOneLine() = trim().replace(LINE_BREAKS, " ")

private val LINE_BREAKS = Regex("\\s*\\R\\s*")

/** Whether any of its characters draws something. */
private fun String.isVisible() = codePoints().anyMatch { char ->
    char !in BLANK_LETTERS && !Character.isWhitespace(char) && !Character.isSpaceChar(char) && when (Character.getType(char).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.NON_SPACING_MARK -> false
        else -> true
    }
}

/** The Hangul fillers and the empty Braille pattern, which Unicode counts as letters and a symbol. */
private val BLANK_LETTERS = setOf(0x115F, 0x1160, 0x2800, 0x3164, 0xFFA0)
