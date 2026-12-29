package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import dev.ondt.zulix.core.compose.ADDRESS
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.compose.isAtLinkAddress
import dev.ondt.zulix.core.compose.newLineInList
import java.text.BreakIterator

val TextFieldState.writing: Writing get() = Writing(text.toString(), selection.min, selection.max)

/** Changes the text to [new], touching only what's different, and selects what it says. */
fun TextFieldState.write(new: Writing) = edit { write(new) }

private fun TextFieldBuffer.write(new: Writing) {
    val old = asCharSequence().toString()
    val start = old.commonPrefixWith(new.text).length
    val end = old.substring(start).commonSuffixWith(new.text.substring(start)).length
    if (old != new.text) replace(start, old.length - end, new.text.substring(start, new.text.length - end))
    selection = TextRange(new.start, new.end)
}

/** Adds [text] where the cursor is, with a space on either side of it where there's none (compose_ui.ts insert_syntax_and_focus). */
fun TextFieldState.insertWord(text: String) = edit {
    val before = if (selection.min > 0 && !asCharSequence()[selection.min - 1].isWhitespace()) " " else ""
    val after = if (selection.max < length && asCharSequence()[selection.max].isWhitespace()) "" else " "
    val start = selection.min
    replace(start, selection.max, before + text + after)
    // Past the space after it.
    selection = TextRange((start + before.length + text.length + 1).coerceAtMost(length))
}

/** Adds a block of text on its own lines, with the cursor after it. */
fun TextFieldState.insertBlock(block: String) = edit {
    val before = if (length > 0 && asCharSequence().last() != '\n') "\n" else ""
    append(before + block)
    selection = TextRange(length)
}

/** Puts [time] in place of what was typed for it in [query], or without one where the cursor is. */
fun TextFieldState.insertTime(time: String, query: Query?) {
    if (query == null) return insertWord(time)
    edit {
        // One that was there already may have its end after the cursor.
        val end = if (query.end < length && charAt(query.end) == '>') query.end + 1 else query.end
        replace(query.start, end, "$time ")
        selection = TextRange(query.start + time.length + 1)
    }
}

/** Removes what's selected, or what's before the cursor: one character, which for some emoji is several code points. */
fun TextFieldState.backspace() = edit {
    val until = selection.max
    val text = asCharSequence()
    val from = when {
        !selection.collapsed -> selection.min
        until == 0 -> return@edit
        else -> text.characterBefore(until)
    }
    replace(from, until, "")
    selection = TextRange(from)
}

/** Where the character that ends at [end] starts. An emoji can have several code points. */
private fun CharSequence.characterBefore(end: Int): Int {
    // Enough for any, as the whole text would take long each time.
    val from = (end - LONGEST_CHARACTER).coerceAtLeast(0)
    return from + BreakIterator.getCharacterInstance().run {
        setText(substring(from, end))
        preceding(end - from)
    }
}

private const val LONGEST_CHARACTER = 64

/** Puts what [suggestion] has in place of [query]. */
fun TextFieldState.complete(query: Query, suggestion: Suggestion) = edit {
    val text = asCharSequence()
    val closing = suggestion.closing.replace(FENCE_MARK, text.substring(0, query.start).trimEnd().takeLast(FENCE_LENGTH))
    val written = suggestion.insertion
    replace(query.start, query.end, written + closing)
    // On to the code of a block that's there already.
    val isInBlock = suggestion is Suggestion.Language && closing.isEmpty()
    val end = (query.start + written.length).let { if (isInBlock && it < length && charAt(it) == '\n') it + 1 else it }
    val placeholder = suggestion.placeholder
    selection =
        if (placeholder.isEmpty()) {
            TextRange(end)
        } else {
            (query.start + written.lastIndexOf(placeholder)).let {
                TextRange(it, it + placeholder.length)
            }
        }
}

/** From the end of a code block's first line to the code, which starts on a line of its own. */
internal fun TextFieldState.goToCode() = edit {
    val at = selection.max
    val isLineFree = at < length && charAt(at) == '\n' && (at + 1 == length || charAt(at + 1) == '\n')
    if (!isLineFree) replace(at, at, "\n")
    selection = TextRange(at + 1)
}

private const val FENCE_LENGTH = 3

private val WHOLE_CHANNEL = Regex("""#\*\*[^*>\n]+\*\*$""")

/**
 * What Enter does in a list, > right after a link to a channel, which then goes on with a topic, an address
 * pasted over selected words, which makes them a link, the colon that ends an emoji's name, and backspace after one of
 * [message]'s files. Enter that [takesEnter] wants for a suggestion writes nothing. It looks at the text rather than at keys, as the phone's own keyboard has none.
 */
class WritingHelp(
    private val message: MessageText,
    /** The text is about to change, to a blank one or not. */
    private val onWritten: (isBlank: Boolean) -> Unit = {},
    private val addsSpaceAfterEmoji: () -> Boolean = { true },
    private val takesEnter: () -> Boolean = { false },
) : InputTransformation {
    /** Text about to be pasted, and what to write for it: this way undoing takes it back in one step. */
    internal var pasting: Pair<String, String>? = null

    override fun TextFieldBuffer.transformInput() {
        val space = message.spaceAfterEmoji
        help()
        if (changes.changeCount > 0 || selection != originalSelection) {
            message.isTouched = true
            // Only for what's typed right after it.
            if (message.spaceAfterEmoji === space) message.spaceAfterEmoji = null
        }
        // Moving the cursor comes here too.
        if (hasChanged()) onWritten(asCharSequence().isBlank())
    }

    /** Not for a word that the keyboard writes again as it was. Looks only at what was replaced, as going over a long text takes a while. */
    private fun TextFieldBuffer.hasChanged() = (0 until changes.changeCount).any { change ->
        val old = changes.getOriginalRange(change)
        val new = changes.getRange(change)
        old.length != new.length || (0 until new.length).any { charAt(new.min + it) != originalText[old.min + it] }
    }

    private fun TextFieldBuffer.help() {
        if (selectsFile(message) || dropsEnter(message) || (pasting == null && leavesEnter(takesEnter))) return
        message.marked = null
        pasting?.let { (pasted, written) ->
            pasting = null
            if (changes.changeCount == 1) {
                val range = changes.getRange(0)
                if (asCharSequence().substring(range.min, range.max) == pasted) {
                    replace(range.min, range.max, written)
                    selection = TextRange(range.min + written.length)
                    return
                }
            }
        }
        if (changes.changeCount != 1 || !selection.collapsed) return
        val range = changes.getRange(0)
        val was = originalText.substring(changes.getOriginalRange(0).min, changes.getOriginalRange(0).max)
        val now = asCharSequence().substring(range.min, range.max)
        val isOverSelection =
            !originalSelection.collapsed && changes.getOriginalRange(0) == originalSelection.let { TextRange(it.min, it.max) }
        if (isOverSelection && ADDRESS.matches(now.trim()) && isLinkable(was) && !isAtLinkAddress(originalText, range.min)) {
            val link = "[$was](${now.trim()})"
            replace(range.min, range.max, link)
            selection = TextRange(range.min + link.length)
            return
        }
        // Keyboards may write the last word again with it.
        if (now.length != was.length + 1 || !now.startsWith(was) || selection.max != range.max) return
        val typedAt = range.max - 1
        val before = asCharSequence().toString().removeRange(typedAt, typedAt + 1)
        when (now.last()) {
            '\n' -> Writing(before, typedAt).newLineInList()?.let { write(it) }

            ':' -> message.emojiNamedBefore(asCharSequence().toString(), range.max)?.let { (start, emoji) ->
                putEmoji(message, emoji, start, range.max, addsSpaceAfterEmoji())
            }

            ' ' -> if (message.spaceAfterEmoji == before to typedAt) {
                message.spaceAfterEmoji = null
                revertAllChanges()
            }

            '>' -> if (WHOLE_CHANNEL.containsMatchIn(before.substring(0, typedAt))) {
                write(Writing(before.substring(0, typedAt - 2) + ">" + before.substring(typedAt), typedAt - 1))
            }
        }
    }
}

/** Whether [text] can be a link's description (compose_paste.ts can_paste_url_over_range). */
private fun isLinkable(text: String) =
    text.isNotBlank() && text.none { it == '\n' || it == '[' || it == ']' || it in FILE_CHARACTERS } && !ADDRESS.matches(text.trim())

/** Mentions and links as they're written. */
internal val NAMED = Regex("""@_?\*\*[^*\n]+\*\*|@_?\*[^*\n]+\*|#\*\*[^*\n]+\*\*|\[[^\[\]\n]*]\([^()\s]+\)""")
