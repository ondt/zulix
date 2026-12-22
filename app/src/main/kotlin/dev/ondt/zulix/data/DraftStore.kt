package dev.ondt.zulix.data

import androidx.compose.foundation.text.input.TextFieldState
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.MessageEdits
import dev.ondt.zulix.ui.compose.QuotedMessage
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** A message to quote, or to forward, and its Markdown if that's here already. */
class PendingQuote(val message: QuotedMessage, val isForward: Boolean = false, val source: String? = null)

/** Unsent text, messages to quote in it, and the text of unsaved edits, kept while the app runs. */
@Singleton
class DraftStore @Inject constructor() {
    private val drafts = ConcurrentHashMap<Conversation, String>()

    operator fun get(conversation: Conversation): String = drafts[conversation].orEmpty()

    operator fun set(conversation: Conversation, text: String) {
        if (text.isBlank()) drafts.remove(conversation) else drafts[conversation] = text
    }

    private val quotes = ConcurrentHashMap<Conversation, PendingQuote>()

    /** Adds [quote] to the text in [conversation]'s compose box, the next time that opens. */
    fun quoteLater(conversation: Conversation, quote: PendingQuote) {
        quotes[conversation] = quote
    }

    /** The message to quote in [conversation], once. */
    fun takeQuote(conversation: Conversation): PendingQuote? = quotes.remove(conversation)

    private val edits = ConcurrentHashMap<Long, TextFieldState>()

    /** What you typed in [edit], which starts as the message's Markdown. Every screen with the edit shares it. */
    fun editText(edit: MessageEdit): TextFieldState {
        val source = edit.source ?: return TextFieldState()
        return edits.getOrPut(edit.id) { TextFieldState(source) }
    }

    /** Whether giving up [edit] loses nothing. */
    fun isUnchanged(edit: MessageEdit): Boolean {
        val source = edit.source ?: return true
        return edits[edit.id]?.let { MessageEdits.isSame(it.text, source) } ?: true
    }

    /** Forgets the text of all edits but [open], which are over. */
    fun keepEdits(open: List<MessageEdit>) {
        edits.keys.retainAll(open.mapTo(HashSet()) { it.id })
    }

    /** The message you just chose to edit, whose text gets the keyboard once it shows. */
    @Volatile private var focusOnEditOf: Long? = null

    fun focusOnEdit(message: Message) {
        focusOnEditOf = message.id
    }

    /** Whether to open the keyboard for [edit], once. */
    fun takeEditFocus(edit: MessageEdit): Boolean = (focusOnEditOf == edit.message.id).also { if (it) focusOnEditOf = null }

    fun clear() {
        drafts.clear()
        quotes.clear()
        edits.clear()
        focusOnEditOf = null
    }
}
