package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import dev.ondt.zulix.core.compose.FileLink
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.compose.findFileLinks
import dev.ondt.zulix.core.compose.insertFiles
import dev.ondt.zulix.core.compose.isAloneOnLine
import dev.ondt.zulix.core.compose.linkText
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.data.UploadState

/** The characters that stand for files. The font file_space.ttf has them all, with nothing to see. */
internal val FILE_CHARACTERS = '\uE100'..'\uE1FF'

/** Files that left the text in one go: the text [before] that and [after] it, and where the cursor was. */
class RemovedFiles(val files: Map<Char, AttachedFile>, val before: Writing, val after: String)

/**
 * A message being written. In [field], each of its files is one character, so that it's typed around, deleted, cut and
 * undone like any other, and everything else that works with the text can leave it alone. [markdown] is the message with
 * the files' links in their place: what's sent, kept as a draft, copied and counted. Everything that needs that takes it
 * from here.
 */
@Stable
class MessageText(val uploads: FileUploads, markdown: String = "") {
    val field = TextFieldState()

    /** By their character. Those that aren't in the text now are here too, as undoing brings them back. */
    private val files = mutableStateMapOf<Char, AttachedFile>()

    /** Counts the texts that took another's place, whose files didn't leave the message. */
    internal var turn by mutableIntStateOf(0)
        private set

    /** The file that the next backspace removes. */
    internal var marked by mutableStateOf<Char?>(null)

    /** Counts the times files were added. */
    internal var added by mutableIntStateOf(0)
        private set

    /** What its box has to say. */
    internal var notice by mutableStateOf<BoxNotice?>(null)

    /** Files whose failure was read and closed. */
    internal var hiddenFailures by mutableStateOf<Set<Char>>(emptySet())

    init {
        show(markdown)
    }

    fun file(character: Char): AttachedFile? = if (character in FILE_CHARACTERS) files[character] else null

    /** The files in the text, in its order. */
    val shownFiles: List<Pair<Char, AttachedFile>>
        get() = if (files.isEmpty()) emptyList() else this.field.text.mapNotNull { character -> file(character)?.let { character to it } }

    /** What was deleted last, while deleting goes on. */
    internal var removed: RemovedFiles? = null

    val markdown: String get() = markdownOf(this.field.text)

    /** As [markdown], for a part of the text. */
    fun markdownOf(text: CharSequence): String = written(text) { it.markdown }

    /** For the preview, where files on their way are only their names. */
    val previewed: String get() = written(this.field.text) { file -> file.link?.markdown ?: (linkText(file.label) + "…") }

    /** What copying [text] gives: without files that aren't on the server, which nobody else could open. */
    internal fun copied(text: CharSequence): String = written(text) { file -> file.link?.markdown.orEmpty() }

    private fun written(text: CharSequence, markdown: (AttachedFile) -> String): String {
        if (files.isEmpty() || text.none { it in FILE_CHARACTERS }) return text.toString()
        return buildString {
            for (character in text) {
                val file = file(character)
                if (file == null) append(character) else append(markdown(file))
            }
        }
    }

    /** Puts another message in place of this one. */
    fun show(markdown: String) {
        files.clear()
        marked = null
        notice = null
        hiddenFailures = emptySet()
        turn++
        field.setTextAndPlaceCursorAtEnd(withFiles(markdown))
    }

    /** [markdown] with the characters of its files in place of their links. */
    internal fun withFiles(markdown: String): String {
        val waiting = FileUploads.pendingIn(markdown).map { (range, id, name) -> range to uploads.find(id, name) }
        val links = findFileLinks(markdown, uploads.realmUrl).map { (range, link) -> range to linked(link) }
        if (waiting.isEmpty() && links.isEmpty()) return markdown
        val text = StringBuilder(markdown)
        // From the end, so that the places of the others stay.
        for ((range, file) in (waiting + links).sortedByDescending { it.first.first }) {
            val character = characterFor(file, markdown) ?: continue
            text.replace(range.first, range.last + 1, character.toString())
        }
        return text.toString()
    }

    private fun linked(link: FileLink): AttachedFile {
        val name = link.url.substringAfterLast('/')
        return AttachedFile(null, FileUploads.typeOf(name), name, UploadState.Done, link)
    }

    /** A character for [file] that isn't in the text or [other] yet. */
    private fun characterFor(file: AttachedFile, other: CharSequence = ""): Char? {
        val character = FILE_CHARACTERS.firstOrNull { it !in files && it !in field.text && it !in other } ?: return null
        files[character] = file
        return character
    }

    /** Uploads [sources] and adds them at the cursor, but for those with more than [limit] bytes. */
    suspend fun add(sources: List<FileSource>, limit: Long) {
        val turn = turn
        val added = uploads.add(sources, limit)
        if (turn != this.turn) return added.files.forEach(uploads::forget)
        notice = if (added.tooBig.isEmpty()) null else BoxNotice.TooBig(added.tooBig)
        if (added.files.isNotEmpty()) add(added.files)
    }

    internal fun retry(files: List<AttachedFile>, limit: Long) {
        hiddenFailures = emptySet()
        for (file in files) uploads.start(file, limit)
    }

    /** Notices about what was just pasted go once the text is changed again to [now]. */
    internal fun leaveNotice(now: String) {
        val notice = notice
        if (notice is BoxNotice.Problem || (notice is BoxNotice.LongPaste && notice.after != now)) this.notice = null
    }

    /** Says why it can't be sent yet, if files are missing. */
    internal fun explainFiles() {
        hiddenFailures = emptySet()
        if (shownFiles.any { it.second.isUnderWay }) notice = BoxNotice.Uploading
    }

    /** Adds [markdown] on its own lines, with the cursor after it. */
    fun insertBlock(markdown: String) = field.insertBlock(withFiles(markdown))

    /** As backspace on the keyboard, from the emoji panel. */
    fun backspace() {
        val at = field.selection
        val before = if (at.collapsed && at.min > 0) field.text[at.min - 1] else null
        if (before != null && file(before) != null && marked != before) marked = before else field.backspace()
    }

    internal fun isFirst(character: Char) = field.text.startsWith(character) && isAloneOnLine(field.text, 0)

    /** Starts a line above the file that comes first. */
    internal fun writeAbove() = field.edit {
        replace(0, 0, "\n")
        selection = TextRange.Zero
    }

    /** Adds [added] at the cursor, each on a line of its own, as in the web app (upload.ts). */
    private fun add(added: List<AttachedFile>) {
        val characters = added.mapNotNull { characterFor(it) }.joinToString("")
        field.write(field.writing.insertFiles(characters))
        this.added++
    }

    /** Takes the file out, with its line if that was all in it. */
    fun remove(character: Char) {
        val text = field.text.toString()
        val at = text.indexOf(character)
        if (at < 0) return
        val isLine = (at == 0 || text[at - 1] == '\n') && text.getOrNull(at + 1) == '\n'
        field.edit { replace(at, if (isLine) at + 2 else at + 1, "") }
    }

    /** Brings back what [removed] took, together with the words cut with it if nothing changed since. */
    fun restore(removed: RemovedFiles) {
        if (field.text.contentEquals(removed.after)) {
            field.write(removed.before)
            return
        }
        for ((character, _) in removed.files) {
            if (character !in files || character in field.text) continue
            val at = removed.before.text.indexOf(character).coerceIn(0, field.text.length)
            field.write(Writing(field.text.toString(), at).insertFiles(character.toString()))
        }
    }

    /** Whether everything in it is on the server, so that it can be sent. */
    val hasAllFiles: Boolean get() = shownFiles.all { it.second.link != null }
}

/** Removes the file before the cursor at the second backspace only, as pills in the search field. */
internal fun TextFieldBuffer.marksFile(text: MessageText): Boolean {
    if (changes.changeCount != 1 || changes.getRange(0).length > 0) return false
    val gone = changes.getOriginalRange(0)
    if (gone.length != 1 || originalSelection.min != originalSelection.max || originalSelection.min != gone.max) return false
    val character = originalText[gone.min]
    if (text.file(character) == null || text.marked == character) return false
    revertAllChanges()
    text.marked = character
    return true
}
