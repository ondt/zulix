package dev.ondt.zulip.data

import dev.ondt.zulip.core.model.Conversation
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Unsent text, kept while the app runs. */
@Singleton
class DraftStore @Inject constructor() {
    private val drafts = ConcurrentHashMap<Conversation, String>()

    operator fun get(conversation: Conversation): String = drafts[conversation].orEmpty()

    operator fun set(conversation: Conversation, text: String) {
        if (text.isBlank()) drafts.remove(conversation) else drafts[conversation] = text
    }

    fun clear() = drafts.clear()
}
