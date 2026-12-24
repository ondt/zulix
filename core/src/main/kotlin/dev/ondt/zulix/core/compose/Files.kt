package dev.ondt.zulix.core.compose

import dev.ondt.zulix.core.content.isSameOrigin

/** The Markdown of a file that's on the server: a link, or with an exclamation mark a picture or a player. */
data class FileLink(val text: String, val url: String, val isShown: Boolean) {
    val markdown: String get() = (if (isShown) "!" else "") + "[$text]($url)"
}

/** The types that the message shows itself (upload.ts SUPPORTED_IMAGE_TYPES). */
private val IMAGE_TYPES = setOf("image/avif", "image/gif", "image/heic", "image/jpeg", "image/png", "image/tiff", "image/webp")

/** The types that the message has a player for (upload.ts SUPPORTED_AUDIO_TYPES). */
private val AUDIO_TYPES = setOf(
    "audio/aac",
    "audio/flac",
    "audio/mp4",
    "audio/mpeg",
    "audio/vnd.wave",
    "audio/wav",
    "audio/webm",
    "audio/x-wav",
)

fun isPictureType(type: String?): Boolean = type in IMAGE_TYPES

/** The link to a file just uploaded, as the web app writes it (upload.ts upload-success). */
fun uploadedLink(name: String, url: String, type: String?) = FileLink(linkText(name), url, type in IMAGE_TYPES || type in AUDIO_TYPES)

/** [name] as the text of a link, which can't have brackets. */
fun linkText(name: String): String = name.filter { it != '[' && it != ']' && it != '\n' }

private val LINK = Regex("""(!?)\[([^\[\]\n]*)]\(([^()\s]+)\)""")
private const val UPLOADS = "/user_uploads/"

/** The links in [text] to files on the server at [realmUrl], and where they are. Not those in code, which are only text. */
fun findFileLinks(text: String, realmUrl: String): List<Pair<IntRange, FileLink>> {
    if (UPLOADS !in text) return emptyList()
    return LINK.findAll(text).mapNotNull { match ->
        val (mark, label, url) = match.destructured
        val isUpload = url.startsWith(UPLOADS) ||
            (UPLOADS in url && url.substringBefore(UPLOADS).let { it.count { char -> char == '/' } == 2 && isSameOrigin(it, realmUrl) })
        if (!isUpload || isInCode(text, match.range.first) || isInCodeSpan(text, match.range.first)) return@mapNotNull null
        match.range to FileLink(label, url, mark.isNotEmpty())
    }.toList()
}

/** Whether [position] is in code within a line, or after a backquote that starts some (compose_ui.ts cursor_inside_inline_code_span). */
fun isInCodeSpan(text: String, position: Int): Boolean {
    val line = text.substring(text.lastIndexOf('\n', position - 1) + 1, position)
    var open = 0
    for (marks in BACKQUOTES.findAll(line)) {
        if (open == 0) {
            open = marks.value.length
        } else if (open == marks.value.length) {
            open = 0
        }
    }
    return open > 0
}

private val BACKQUOTES = Regex("`+")

// In a message being written, each file is one character of [text], which stands for its Markdown.

/** Puts [files] in place of what's selected, each on a line of its own, and goes on below them (compose_ui.ts smart_insert_block). */
fun Writing.insertFiles(files: String): Writing = if (files.isEmpty()) this else insertLines(files.toList().joinToString("\n"))

/** The same for [lines] of Markdown. */
fun Writing.insertLines(lines: String): Writing {
    val before = if (hasLineBefore) "\n" else ""
    val after = if (end == text.length || hasLineAfter) "\n" else ""
    return replaceSelected(before + lines + after)
}

private fun lineAt(text: String, position: Int): IntRange {
    val start = text.lastIndexOf('\n', position - 1) + 1
    val end = text.indexOf('\n', position).let { if (it < 0) text.length else it }
    return start until end
}

/** Whether the file at [at] has nothing beside it. */
fun isAloneOnLine(text: CharSequence, at: Int): Boolean =
    (at == 0 || text[at - 1] == '\n') && (at == text.length - 1 || text[at + 1] == '\n')

/**
 * The text without the character at [at]: without its line if that was all in it, or without one of the spaces it had on
 * both sides. The start or end of a line beside it stays.
 */
private fun without(text: String, at: Int): Pair<String, IntRange> {
    val before = text.getOrNull(at - 1)
    val after = text.getOrNull(at + 1)
    val gone = when {
        isAloneOnLine(text, at) -> if (after != null) at..at + 1 else (at - 1).coerceAtLeast(0)..at
        !before.isGap() || !after.isGap() -> at..at
        before == ' ' -> at - 1..at
        else -> at..at + 1
    }
    return text.removeRange(gone) to gone
}

private fun Char?.isGap() = this == null || this == ' ' || this == '\n'

/** Where a file goes: [at] in the text, on a line of its own or among the words. */
data class FilePlace(val at: Int, val hasOwnLine: Boolean)

/** The place closest to [position]: a line of its own before or after a line, or between two words. */
fun filePlace(text: String, position: Int): FilePlace {
    val line = lineAt(text, position)
    val start = line.first
    val end = line.last + 1
    if (text.substring(start, position).isBlank()) return FilePlace(start, hasOwnLine = true)
    if (text.substring(position, end).isBlank()) return FilePlace(end, hasOwnLine = true)
    val left = (position downTo start).first { it == start || text[it - 1].isWhitespace() }
    val right = (position..end).first { it == end || text[it].isWhitespace() }
    val at = if (position - left <= right - position) left else right
    return FilePlace(at, hasOwnLine = at == start || at == end)
}

/** Moves the file at [from] to [place]. The cursor goes after it. */
fun moveFile(text: String, from: Int, place: FilePlace): Writing {
    val file = text[from]
    val (rest, gone) = without(text, from)
    val at = when {
        place.at > gone.last -> place.at - (gone.last - gone.first + 1)
        place.at > gone.first -> gone.first
        else -> place.at
    }.coerceIn(0, rest.length)
    if (!place.hasOwnLine) {
        val before = if (at > 0 && !rest[at - 1].isWhitespace()) " " else ""
        val after = if (at < rest.length && !rest[at].isWhitespace()) " " else ""
        return Writing(rest, at).replaceSelected("$before$file$after").cursorAt(at + before.length + 1)
    }
    val isStart = at == 0 || rest[at - 1] == '\n'
    val isEnd = at == rest.length || rest[at] == '\n'
    // An empty line takes it as it is.
    val before = if (isStart) "" else "\n"
    return Writing(rest, at).replaceSelected(before + file + if (isEnd) "" else "\n").cursorAt(at + before.length + 1)
}

/** The file at [at] one line up or down, or null where there's nothing to pass. Out of a line of words, it gets a line of its own. */
fun moveFileByLine(text: String, at: Int, up: Boolean): Writing? {
    val line = lineAt(text, at)
    if (!isAloneOnLine(text, at)) {
        // Its line without it may have another start or end, but the same neighbors.
        return moveFile(text, at, FilePlace(if (up) line.first else line.last + 1, hasOwnLine = true))
    }
    if (up) {
        val above = text.substring(0, line.first).trimEnd()
        if (above.isEmpty()) return null
        return moveFile(text, at, FilePlace(lineAt(text, above.length - 1).first, hasOwnLine = true))
    }
    val below = (line.last + 1 until text.length).firstOrNull { !text[it].isWhitespace() } ?: return null
    return moveFile(text, at, FilePlace(lineAt(text, below).last + 1, hasOwnLine = true))
}

private fun Writing.cursorAt(position: Int) = Writing(text, position)
