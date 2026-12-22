package dev.ondt.zulix.data

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Unsent text, and messages to quote in it, kept while the app runs. */
@Singleton
class DraftStore @Inject constructor() {
    private val drafts = ConcurrentHashMap<Conversation, String>()

    operator fun get(conversation: Conversation): String = drafts[conversation].orEmpty()

    operator fun set(conversation: Conversation, text: String) {
        if (text.isBlank()) drafts.remove(conversation) else drafts[conversation] = text
    }

    private val quotes = ConcurrentHashMap<Conversation, Message>()

    /** Quotes [message] in its conversation's compose box, the next time that opens. */
    fun quoteLater(message: Message) {
        quotes[message.conversation] = message
    }

    /** The message to quote in [conversation], once. */
    fun takeQuote(conversation: Conversation): Message? = quotes.remove(conversation)

    fun clear() {
        drafts.clear()
        quotes.clear()
    }
}
