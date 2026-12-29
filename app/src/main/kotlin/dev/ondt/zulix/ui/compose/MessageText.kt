package dev.ondt.zulix.ui.compose

import android.graphics.Paint
import android.os.SystemClock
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
import dev.ondt.zulix.core.compose.findEmojiNames
import dev.ondt.zulix.core.compose.findFileLinks
import dev.ondt.zulix.core.compose.insertFiles
import dev.ondt.zulix.core.compose.insertLines
import dev.ondt.zulix.core.compose.isAloneOnLine
import dev.ondt.zulix.core.compose.isCodeAt
import dev.ondt.zulix.core.compose.linkText
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.data.UploadProblem
import dev.ondt.zulix.data.UploadState
import dev.ondt.zulix.ui.components.ENTER_PAUSE

/** The characters that stand for files. The font file_space.ttf has them all, with nothing to see. */
internal val FILE_CHARACTERS = '\uE100'..'\uE1FF'

/** The same for emoji, but one that's there several times has the same character each time. */
internal val EMOJI_CHARACTERS = '\uE200'..'\uE2FF'

/** An emoji that is one character of the text, and what the message has in its place. */
internal class PlacedEmoji(val emoji: Emoji, val written: String)

/** Files that left the text in one go: the text [before] that and [after] it, and where the cursor was. */
class RemovedFiles(val files: Map<Char, AttachedFile>, val before: Writing, val after: String)

/**
 * A message being written. In [field], each of its files is one character, so that it's typed around, deleted, cut and
 * undone like any other, and everything else that works with the text can leave it alone. So is each emoji written as
 * `:name:`. [markdown] is the message with the files' links and those names in their place: what's sent, kept as a draft,
 * copied and counted. Everything that needs that takes it from here.
 */
@Stable
class MessageText(
    val uploads: FileUploads,
    markdown: String = "",
    /** What [knowEmoji] gets later, as far as it's known by now, so that no name shows in the first frame. */
    private val firstEmojiNames: () -> Map<String, Emoji> = { emptyMap() },
) {
    val field = TextFieldState()

    /** By their character. Those that aren't in the text now are here too, as undoing brings them back. */
    private val files = mutableStateMapOf<Char, AttachedFile>()

    private val emoji = mutableStateMapOf<Char, PlacedEmoji>()

    private var knownEmoji: Map<String, Emoji>? = null

    /** Those the server knows by their names. */
    private val emojiNames get() = knownEmoji ?: firstEmojiNames()

    /** Counts the texts that took another's place, whose files didn't leave the message. */
    internal var turn by mutableIntStateOf(0)
        private set

    /** The selected file, which the next backspace removes. A tap selects it, and so does deleting up to it. */
    internal var marked by mutableStateOf<Char?>(null)

    /** Counts the times files were added. */
    internal var added by mutableIntStateOf(0)
        private set

    /** Counts the times [insertBlock] put something at the end. */
    internal var blocks by mutableIntStateOf(0)
        private set

    /** You typed in it or moved the cursor, since it came with the text it had, such as a draft's. */
    internal var isTouched by mutableStateOf(false)

    internal val closedColons = ClosedColons()

    /** The text and cursor right after an emoji brought a space. One typed next is that same space. */
    internal var spaceAfterEmoji: Pair<String, Int>? = null

    /** What its box has to say. */
    internal var notice by mutableStateOf<BoxNotice?>(null)

    /** Those mentioned here, and channels linked, that not everyone concerned can see. */
    internal var warnings by mutableStateOf<List<ReaderWarning>>(emptyList())

    /** Asks about notifying many people, before it does what was pressed. */
    internal var question by mutableStateOf<EveryoneQuestion?>(null)

    /** The link to a call being made for it. */
    internal var call by mutableStateOf<CallLink?>(null)

    /** The keys of notices that were read and closed. */
    internal var closed by mutableStateOf<Set<Any>>(emptySet())

    /** Files whose failure was read and closed. */
    internal var hiddenFailures by mutableStateOf<Set<Char>>(emptySet())

    init {
        show(markdown)
    }

    fun file(character: Char): AttachedFile? = if (character in FILE_CHARACTERS) files[character] else null

    internal fun emoji(character: Char): PlacedEmoji? = if (character in EMOJI_CHARACTERS) emoji[character] else null

    /** The emoji in the text that are drawn over it, in its order. */
    internal val shownEmoji: List<PlacedEmoji>
        get() = if (emoji.isEmpty()) emptyList() else this.field.text.mapNotNull { emoji(it) }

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
        if (text.none { it in FILE_CHARACTERS || it in EMOJI_CHARACTERS }) return text.toString()
        return buildString {
            for (character in text) {
                val file = file(character)
                val emoji = emoji(character)
                when {
                    file != null -> append(markdown(file))

                    emoji != null -> {
                        // The server would take its first colon for the end of a name before it, as in 10:30:tada:.
                        if (emoji.written.startsWith(':') && OPEN_NAME.containsMatchIn(this)) append(' ')
                        append(emoji.written)
                    }

                    else -> append(character)
                }
            }
        }
    }

    /** [text] with its emoji as they're written, but its files still as characters. */
    internal fun withEmojiWritten(text: CharSequence): String =
        text.toString().let { all -> all.map { emoji(it)?.written ?: it.toString() }.joinToString("") }

    /** Puts another message in place of this one. */
    fun show(markdown: String) {
        files.clear()
        marked = null
        isTouched = false
        closedColons.clear()
        notice = null
        warnings = emptyList()
        question = null
        dropCall()
        // Who the guests are stays known.
        closed = closed.filterTo(HashSet()) { it is GuestsSeen }
        hiddenFailures = emptySet()
        turn++
        field.setTextAndPlaceCursorAtEnd(withFiles(markdown))
    }

    /** Shows the emoji among [names] that are in the text by their names already. What's written stays the same. */
    internal fun knowEmoji(names: Map<String, Emoji>) {
        if (names === knownEmoji) return
        knownEmoji = names
        val found = placeable(field.text.toString())
        if (found.isEmpty()) return
        field.edit { for ((range, character) in found.asReversed()) replace(range.first, range.last + 1, character.toString()) }
    }

    /** The names of emoji in [text], and the characters to put in their place. */
    private fun placeable(text: String): List<Pair<IntRange, Char>> {
        val found = findEmojiNames(text)
        if (found.isEmpty()) return emptyList()
        val names = emojiNames
        return found.mapNotNull { (range, name) -> names[name]?.let { characterFor(it, ":$name:", text) }?.let { range to it } }
    }

    private fun withEmoji(text: String): String {
        val result = StringBuilder(text)
        for ((range, character) in placeable(text).asReversed()) {
            result.replace(range.first, range.last + 1, character.toString())
        }
        return result.toString()
    }

    /** The character of [new] written as [written]. Of those that were never needed again, the first makes room. */
    private fun characterFor(new: Emoji, written: String, other: CharSequence = ""): Char? {
        emoji.entries.find { it.value.written == written && it.value.emoji == new }?.let { return it.key }
        val character = EMOJI_CHARACTERS.firstOrNull { it !in emoji }
            ?: EMOJI_CHARACTERS.firstOrNull { it !in field.text && it !in other } ?: return null
        emoji[character] = PlacedEmoji(new, written)
        return character
    }

    /** What stands for [new] in the text at [position]: its own characters, or one that it's drawn over. */
    private fun textOf(new: Emoji, position: Int): String {
        val written = new.written
        val isDrawn = written == new.text && EmojiPaint.hasGlyph(written)
        if (isDrawn || isCodeAt(field.text.toString(), position)) return written
        return characterFor(new, written)?.toString() ?: written
    }

    /** [markdown] with the characters of its files and emoji in place of how they're written. */
    internal fun withFiles(markdown: String): String {
        val waiting = FileUploads.pendingIn(markdown).map { (range, id, name) -> range to uploads.find(id, name) }
        val links = findFileLinks(markdown, uploads.realmUrl).map { (range, link) -> range to linked(link) }
        if (waiting.isEmpty() && links.isEmpty()) return withEmoji(markdown)
        val text = StringBuilder(markdown)
        // From the end, so that the places of the others stay.
        for ((range, file) in (waiting + links).sortedByDescending { it.first.first }) {
            val character = characterFor(file, markdown) ?: continue
            text.replace(range.first, range.last + 1, character.toString())
        }
        return withEmoji(text.toString())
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

    /** Uploads [sources], which can have up to [limit] bytes each, and adds them at the cursor. */
    fun add(sources: List<FileSource>, limit: Long) {
        notice = null
        val characters = uploads.add(sources, limit).mapNotNull { file ->
            characterFor(file).also { if (it == null) uploads.forget(file) }
        }
        if (characters.isEmpty()) return
        // Each on a line of its own, as in the web app (upload.ts).
        field.write(field.writing.insertFiles(characters.joinToString("")))
        added++
    }

    /** Files in the text that turned out to be too big. */
    internal val tooBig: List<Pair<Char, AttachedFile>> get() = shownFiles.filter { it.second.isTooBig }

    /** Takes out the files that are too big, and says so. */
    internal fun dropTooBig() {
        val files = tooBig
        if (files.isEmpty()) return
        for ((character, _) in files) remove(character)
        val earlier = (notice as? BoxNotice.TooBig)?.files.orEmpty()
        notice = BoxNotice.TooBig(earlier + files.map { (_, file) -> file.label to file.tooBig?.size })
        for ((_, file) in files) uploads.forget(file)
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

    /** Puts [markdown] in place of what's selected. */
    internal fun paste(markdown: String) = field.write(field.writing.replaceSelected(withFiles(markdown)))

    /** Puts [markdown] in place of what's selected, on lines of its own, and goes on below them. */
    internal fun insertLines(markdown: String) = field.write(field.writing.insertLines(markdown))

    /** Does without the link to a call, or closes what was said about it. */
    internal fun dropCall() {
        call?.cancel()
        call = null
    }

    /** Adds [markdown] at the end on its own lines, with the cursor after it. */
    fun insertBlock(markdown: String) {
        field.insertBlock(withFiles(markdown))
        blocks++
    }

    private var pickedAt = 0L

    /** Puts [emoji] in place of what's from [start] to [end]: what's selected, unless that's given. As [putEmoji] otherwise. */
    internal fun insertEmoji(emoji: Emoji, addsSpace: Boolean, start: Int = field.selection.min, end: Int = field.selection.max) {
        val text = textOf(emoji, start)
        field.edit { putEmoji(this@MessageText, text, start, end, addsSpace) }
        pickedNow()
    }

    /** What to put in place of the `:name:` that ends at [end] of [text], and where it starts, if that's an emoji. */
    internal fun emojiNamedBefore(text: String, end: Int): Pair<Int, String>? {
        val (range, name) = findEmojiNames(text.substring(0, end)).lastOrNull()?.takeIf { it.first.last == end - 1 } ?: return null
        return emojiNames[name]?.let { range.first to textOf(it, range.first) }
    }

    /** Something was picked, maybe with Enter. */
    internal fun pickedNow() {
        pickedAt = SystemClock.uptimeMillis()
    }

    /** An Enter in the moment after something was picked with it was for that too: a second one, or it's still held. */
    internal fun isEnterForPick(pressedAt: Long = SystemClock.uptimeMillis()) = pressedAt < pickedAt + ENTER_PAUSE

    /** As backspace on the keyboard. Returns whether there's more to delete. */
    fun backspace(): Boolean {
        val at = field.selection
        val before = if (at.collapsed && at.min > 0) field.text[at.min - 1] else null
        val selected = marked?.let(field.text::indexOf) ?: -1
        when {
            selected >= 0 -> field.edit {
                replace(selected, selected + 1, "")
                selection = TextRange(selected)
            }

            before != null && file(before) != null -> {
                marked = before
                return true
            }

            else -> field.backspace()
        }
        marked = null
        return field.selection.min > 0
    }

    /** Selects the file with the cursor right behind it, as keyboards send no backspace from the start of the text. */
    internal fun select(character: Char) {
        val at = field.text.indexOf(character)
        if (at < 0) return
        marked = character
        field.edit { selection = TextRange(at + 1) }
    }

    /** After a change that no key made. A file stays selected only with the cursor beside it, where selecting it left it. */
    internal fun dropStaleMark() {
        val at = marked?.let(field.text::indexOf) ?: return
        val cursor = field.selection
        if (at < 0 || !cursor.collapsed || cursor.min !in at..at + 1) marked = null
    }

    internal fun isFirst(character: Char) = field.text.startsWith(character) && isAloneOnLine(field.text, 0)

    /** Starts a line above the file that comes first. */
    internal fun writeAbove() {
        marked = null
        field.edit {
            replace(0, 0, "\n")
            selection = TextRange.Zero
        }
    }

    /**
     * The text of [clip] with characters for its files here. One that waits for a file only gets it if no other text has
     * it now.
     */
    internal fun textOf(clip: FileUploads.Clip): String = withEmoji(filesOf(clip))

    private fun filesOf(clip: FileUploads.Clip): String = buildString {
        for (character in clip.text) {
            val file = clip.files[character]
            val link = file?.link
            when {
                file == null -> append(character)

                link != null -> characterFor(linked(link), this)?.let(::append)

                !uploads.isFree(file) || clip.files.any { (other, same) -> other in this && same === file } -> Unit

                // The one it had here, which undoing knows it by.
                files[character] === file && character !in field.text -> append(character)

                else -> characterFor(file, this)?.let(::append)
            }
        }
    }

    /** Takes the file out, with its line if that was all in it. */
    fun remove(character: Char) {
        val text = field.text.toString()
        val at = text.indexOf(character)
        if (at < 0) return
        if (marked == character) marked = null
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

/** What stands right behind a word: punctuation, quotes, and the marks that end bold or struck text, which a space before them breaks. */
private const val CLOSING = ".,;:!?…)]}\"'”’»*~"

/**
 * Puts [emoji] in place of what's from [start] to [end] of [message] with the cursor behind it. If it [addsSpace], that's behind
 * the space after it, which may be there already. The end of a line needs none, nor does what closes a sentence.
 */
internal fun TextFieldBuffer.putEmoji(message: MessageText, emoji: String, start: Int, end: Int, addsSpace: Boolean) {
    val next = if (end < length) charAt(end) else null
    val hasSpace = next?.isWhitespace() == true
    val getsSpace = addsSpace && !hasSpace && (next == null || next !in CLOSING)
    replace(start, end, if (getsSpace) "$emoji " else emoji)
    val isBehindSpace = getsSpace || (addsSpace && hasSpace && next != '\n')
    val cursor = start + emoji.length + if (isBehindSpace) 1 else 0
    selection = TextRange(cursor)
    message.spaceAfterEmoji = if (isBehindSpace) asCharSequence().toString() to cursor else null
}

/** The start of what the server would read as an emoji's name. */
private val OPEN_NAME = Regex(""":[\p{L}\p{N}_+-]+$""")

/** To ask whether the phone's fonts have an emoji. */
internal val EmojiPaint = Paint()

internal val AttachedFile.isTooBig get() = tooBig != null
private val AttachedFile.tooBig get() = (state as? UploadState.Failed)?.problem as? UploadProblem.TooBig

/**
 * Leaves out the new line of an Enter that [takesEnter] says is for a suggestion, with what the keyboard corrected in the
 * word before it.
 */
internal fun TextFieldBuffer.leavesEnter(takesEnter: () -> Boolean): Boolean {
    if (changes.changeCount != 1 || !originalSelection.collapsed) return false
    val was = changes.getOriginalRange(0)
    val now = changes.getRange(0).let { asCharSequence().substring(it.min, it.max) }
    if (!now.endsWith('\n') || '\n' in now.dropLast(1) || was.max != originalSelection.min) return false
    // More than Enter was pasted.
    if (was.collapsed && now.length > 1) return false
    if (!takesEnter()) return false
    revertAllChanges()
    return true
}

/** Leaves out the new line of an Enter that was for something picked. */
internal fun TextFieldBuffer.dropsEnter(text: MessageText): Boolean {
    if (changes.changeCount != 1 || changes.getOriginalRange(0).length > 0 || !text.isEnterForPick()) return false
    val new = changes.getRange(0)
    if (asCharSequence().substring(new.min, new.max) != "\n") return false
    revertAllChanges()
    return true
}

/**
 * Deleting up to a file, backwards or forwards, selects it, and only the next time removes it, as with the pills of
 * [dev.ondt.zulix.ui.components.PillSelection]. Deleting whole words stops at a file. Something selected goes at once with its files.
 */
internal fun TextFieldBuffer.selectsFile(text: MessageText): Boolean {
    if (!originalSelection.collapsed || changes.changeCount != 1 || !changes.getRange(0).collapsed) return false
    val gone = changes.getOriginalRange(0)
    val cursor = originalSelection.min
    val isBackwards = gone.max == cursor
    if (gone.collapsed || (!isBackwards && gone.min != cursor)) return false
    val selected = text.marked?.let(originalText::indexOf) ?: -1
    if (selected >= 0) {
        text.marked = null
        revertAllChanges()
        replace(selected, selected + 1, "")
        selection = TextRange(selected)
        return true
    }
    val places = gone.min until gone.max
    val isFile = { at: Int -> text.file(originalText[at]) != null }
    val at = (if (isBackwards) places.lastOrNull(isFile) else places.firstOrNull(isFile)) ?: return false
    val character = originalText[at]
    revertAllChanges()
    if (isBackwards && at + 1 < cursor) {
        replace(at + 1, cursor, "")
        selection = TextRange(at + 1)
    } else if (!isBackwards && at > cursor) {
        replace(cursor, at, "")
        selection = TextRange(cursor)
    } else {
        text.marked = character
    }
    return true
}
