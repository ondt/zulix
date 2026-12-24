package dev.ondt.zulix.ui.widget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.ondt.zulix.ui.content.LocalMessageChanges

/** What you've typed into a poll or to-do list and haven't sent. */
@Stable
class WidgetDraft {
    /** Whether you're editing the question or title, or null until you start. */
    var isEditing by mutableStateOf<Boolean?>(null)
        private set

    /** The question or title as you're editing it. */
    var heading by mutableStateOf(TextFieldValue())

    /** The new option or task. */
    var entry by mutableStateOf(TextFieldValue())

    /** The new task's description. */
    var description by mutableStateOf(TextFieldValue())

    fun edit(text: String) {
        heading = atEnd(text)
        isEditing = true
    }

    /** After you cancelled or sent the question or title. */
    fun stopEditing() {
        heading = TextFieldValue()
        isEditing = false
    }

    /** [text] couldn't be sent, so it's back in its field, unless you're editing again. */
    fun giveBackHeading(text: String) {
        if (isEditing != true && heading.text.isEmpty()) edit(text)
    }

    /** After you sent the new option or task. */
    fun clearEntry() {
        entry = TextFieldValue()
        description = TextFieldValue()
    }

    /** A new option or task couldn't be sent, so it's back in its field, unless you've typed another. */
    fun giveBackEntry(text: String, description: String = "") {
        if (entry.text.isNotEmpty() || this.description.text.isNotEmpty()) return
        entry = atEnd(text)
        this.description = atEnd(description)
    }

    /** Null if there's nothing to save. */
    internal fun save(): List<String>? = listOf(if (isEditing == true) EDITING else "", heading.text, entry.text, description.text)
        .takeIf { texts -> texts.any { it.isNotEmpty() } }

    internal fun restore(saved: List<String>) {
        if (saved[0] == EDITING) isEditing = true
        heading = atEnd(saved[1])
        entry = atEnd(saved[2])
        description = atEnd(saved[3])
    }

    internal companion object {
        val Saver = Saver<WidgetDraft, List<String>>({ it.save() }, { WidgetDraft().apply { restore(it) } })

        private const val EDITING = "editing"

        private fun atEnd(text: String) = TextFieldValue(text, TextRange(text.length))
    }
}

/** Of the message being drawn. In a feed it's kept with the feed. */
@Composable
internal fun rememberWidgetDraft(): WidgetDraft =
    LocalMessageChanges.current?.widget ?: rememberSaveable(saver = WidgetDraft.Saver) { WidgetDraft() }

/**
 * Focuses the question's or title's field once it shows after you started editing it. Only then: a
 * field that comes back, after a scroll or as the screen turns, doesn't bring up the keyboard.
 */
@Stable
internal class EditFocus {
    val requester = FocusRequester()
    var isWanted by mutableStateOf(false)
        private set

    fun request() {
        isWanted = true
    }

    fun take() {
        isWanted = false
        requester.requestFocus()
    }
}

@Composable
internal fun rememberEditFocus(): EditFocus {
    val focus = remember { EditFocus() }
    if (focus.isWanted) LaunchedEffect(Unit) { focus.take() }
    return focus
}
