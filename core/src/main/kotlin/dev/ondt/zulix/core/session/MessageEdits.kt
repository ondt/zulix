package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiAttachment
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.LocalRendering
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.MessageFlag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration
import java.time.Duration as JavaDuration

/** An edit of a message of yours, from opening it until it's saved or cancelled. */
data class MessageEdit(
    /** Another one each time a message is edited, and never used twice. */
    val id: Long,
    /** As it was when you started, but for the conversation, which follows the message. */
    val message: Message,
    /** Counts how often you chose to edit it, which also happens while it's still open. */
    val turn: Int = 1,
    /** The Markdown the edit is made from, or null until the server has sent it. */
    val source: String? = null,
    /** When [source] came. */
    val openedAt: Instant = Instant.MAX,
    val isSaving: Boolean = false,
    /** The server has it, and it's only here until the message shows it. */
    val isSaved: Boolean = false,
    /** Someone deleted the message meanwhile. The typed text is still there to copy. */
    val isDeleted: Boolean = false,
    /** Why the last try to load the source or to save failed. */
    val error: Throwable? = null,
    /** How the message will look once it's saved, while [isSaving], or null inside where only the server can tell. */
    val rendering: Lazy<LocalRendering?> = lazyOf(null),
) {
    /** Whether its text can be changed now. */
    val isWritable: Boolean get() = source != null && !isSaving

    /**
     * How long you can still save, given the organization's [limit] (null for none), or null for
     * as long as you like. As in the web app, it's at least 10 seconds from the start, which the
     * server allows for.
     */
    fun timeLeft(limit: Duration?, now: Instant): Duration? {
        if (limit == null || source == null) return null
        fun until(start: Instant, length: Duration) = length - JavaDuration.between(start, now).toKotlinDuration()
        return maxOf(until(message.sentAt, limit), until(openedAt, MIN_TIME)).coerceAtLeast(Duration.ZERO)
    }

    /** The [current] message as it will be once this is saved. It stays as it is where only the server can tell. */
    fun shownIn(current: Message): Message {
        // Once the message has changed, that's what the server made of it.
        val rendering = rendering.takeIf { isSaving && current.html == message.html }?.value ?: return current
        return current.copy(
            html = rendering.html,
            content = rendering.content,
            flags = current.flags - MessageFlag.MENTIONS + rendering.flags,
            isMeMessage = rendering.isMeMessage,
            // As the server's event will count it, so that the content fades in now and not once more then.
            timesEdited = current.timesEdited + 1,
        )
    }

    private companion object {
        val MIN_TIME = 10.seconds
    }
}

/**
 * The messages you're editing. They live as long as the session, so leaving the conversation loses
 * nothing and a save goes on, and the next one can [resume] them. What you typed isn't here: the screens keep it by [MessageEdit.id].
 */
class MessageEdits internal constructor(
    private val api: ZulipApi,
    private val scope: CoroutineScope,
    private val status: StateFlow<ConnectionStatus>,
    private val now: () -> Long,
    private val render: (markdown: String) -> Lazy<LocalRendering?>,
) {
    private val _all = MutableStateFlow<List<MessageEdit>>(emptyList())

    /** The one you chose last is at the end. */
    val all: StateFlow<List<MessageEdit>> = _all.asStateFlow()

    private val _detached = MutableStateFlow<List<ApiAttachment>>(emptyList())

    /** Files that edits took out of the last message they were in, until you decide whether to delete them. */
    val detached: StateFlow<List<ApiAttachment>> = _detached.asStateFlow()

    /** Starts editing [message], or goes back to the edit of it that's open. */
    fun start(message: Message) {
        val new = MessageEdit(ids.incrementAndGet(), message)
        val edits = _all.updateAndGet { edits ->
            val open = edits.find { it.message.id == message.id && !it.isSaved }
            if (open != null) edits - open + open.copy(turn = open.turn + 1) else edits + new
        }
        if (edits.any { it.id == new.id }) load(new.id)
    }

    /** Goes on with [edits] of an earlier session with the same account. Before anything else is edited. */
    fun resume(edits: List<MessageEdit>) {
        _all.value = edits
    }

    /** Asks for the source again after that failed. */
    fun retry(id: Long) = load(id)

    fun cancel(id: Long) {
        loads.remove(id)?.cancel()
        _all.update { edits -> edits.filterNot { it.id == id } }
    }

    /** Saves [text], unless it's what the message has already. Watch [all] for how it goes. */
    fun save(id: Long, text: String) {
        val edit = find(id) ?: return
        val source = edit.source ?: return
        if (edit.isSaving) return
        if (isSame(text, source)) return cancel(id)
        change(id) { it.copy(isSaving = true, error = null, rendering = render(text)) }
        scope.launch {
            var isUpdateComing = true
            try {
                val files = api.editMessage(edit.message.id, text, source)
                _detached.update { it + files }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isThereAlready(e, edit.message.id, text)) {
                    shown.update { it - id }
                    change(id) { it.copy(isSaving = false, error = e) }
                    return@launch
                }
                isUpdateComing = false
            }
            // The message says SAVING until its new content comes, which usually is before this answer.
            change(id) { it.copy(isSaved = true) }
            if (isUpdateComing) withTimeoutOrNull(EVENT_WAIT) { shown.first { id in it } }
            cancel(id)
            shown.update { it - id }
        }
    }

    /**
     * Whether [error] comes from saving again after a try whose answer got lost: the message has
     * changed since the edit was opened, but to just this text.
     */
    private suspend fun isThereAlready(error: Exception, messageId: Long, text: String): Boolean =
        (error as? ZulipException)?.code == ZulipException.EXPECTATION_MISMATCH &&
            try {
                isSame(api.messageSource(messageId), text)
            } catch (_: IOException) {
                false
            } catch (_: ZulipException) {
                false
            }

    /** Deletes the [detached] files. Those the server didn't delete are still there afterwards. */
    suspend fun deleteDetached() {
        var error: Exception? = null
        for (file in _detached.value) {
            try {
                api.deleteAttachment(file.id)
                _detached.update { it - file }
            } catch (e: IOException) {
                error = e
            } catch (e: ZulipException) {
                error = e
            }
        }
        error?.let { throw it }
    }

    /** Leaves the [detached] files on the server. */
    fun keepDetached() {
        _detached.value = emptyList()
    }

    /** Edits being saved whose message already has the new content. */
    private val shown = MutableStateFlow<Set<Long>>(emptySet())

    /** Follows moved, deleted and changed messages. Call it once the message has changed. */
    internal fun onEvent(event: Event) {
        if (_all.value.isEmpty()) return
        when (event) {
            is Event.UpdateMessage -> {
                event.movedTo()?.let { to ->
                    _all.update { edits ->
                        edits.map { if (it.message.id in event.messageIds) it.copy(message = it.message.copy(conversation = to)) else it }
                    }
                }
                if (event.renderedContent != null && !event.renderingOnly) {
                    val saving = _all.value.filter { it.message.id == event.messageId && it.isSaving }
                    shown.update { ids -> ids + saving.map { it.id } }
                }
            }

            is Event.DeleteMessages -> _all.update { edits ->
                edits.map { if (it.message.id in event.messageIds || it.message.id == event.messageId) it.copy(isDeleted = true) else it }
            }

            else -> Unit
        }
    }

    /** The latest request for the source of each edit. */
    private val loads = ConcurrentHashMap<Long, Job>()

    private fun load(id: Long) {
        val edit = find(id) ?: return
        val job = scope.launch {
            try {
                val source = status.untilAnswered({ e -> change(id) { it.copy(error = e) } }) {
                    change(id) { it.copy(error = null) }
                    api.messageSource(edit.message.id)
                }
                change(id) { it.copy(source = source, openedAt = Instant.ofEpochMilli(now())) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                change(id) { it.copy(error = e) }
            }
        }
        loads.put(id, job)?.cancel()
    }

    private fun find(id: Long) = _all.value.find { it.id == id }

    private fun change(id: Long, change: (MessageEdit) -> MessageEdit) = _all.update { edits ->
        edits.map { if (it.id == id) change(it) else it }
    }

    companion object {
        private val ids = AtomicLong()

        /** The session's own copy of the change usually takes a moment. If its queue is gone, it never comes. */
        private val EVENT_WAIT = 10.seconds

        /** The server drops the white space at the end. */
        fun isSame(text: CharSequence, source: String): Boolean = text.trimEnd().contentEquals(source.trimEnd())
    }
}
