package dev.ondt.zulix.ui.scheduled

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.ShownLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import javax.inject.Inject

class ShownScheduled(val message: ScheduledMessage, val content: MessageContent)

sealed interface ScheduledEffect {
    /** It's in its conversation's message box, once that opens. */
    class Open(val conversation: Conversation) : ScheduledEffect
    class Deleted(val message: ScheduledMessage) : ScheduledEffect

    /** It's scheduled again, with this new [id]. */
    class Restored(val id: Int) : ScheduledEffect

    /** Its time has passed, so instead of being scheduled again it's a draft. */
    data object KeptAsDraft : ScheduledEffect

    /** With [isDraft], there's a draft of the message, whatever became of it at the server. */
    class Failed(val error: Throwable, val isDraft: Boolean) : ScheduledEffect
}

@HiltViewModel
class ScheduledViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    private val drafts = login.drafts
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    /** Written only by the flow under it. */
    private var parsed = emptyMap<String, MessageContent>()

    /** The next one first. Null for a moment. */
    val messages: StateFlow<List<ShownScheduled>?> = session.state.filterNotNull()
        .distinctUntilChangedBy { it.scheduledMessages }
        .map { state ->
            val messages = state.scheduledIn()
            parsed = messages.associate { it.html to (parsed[it.html] ?: parseMessageContent(it.html)) }
            messages.map { ShownScheduled(it, parsed.getValue(it.html)) }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _effects = Channel<ScheduledEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /** The messages that the server is asked to delete. */
    var busy by mutableStateOf(emptySet<Int>())
        private set

    /** As in the web app, it isn't scheduled any more while you change it (scheduled_messages_ui.ts edit_scheduled_message). */
    fun open(message: ScheduledMessage) = takeBack(message) { draftId ->
        drafts.openUnscheduled(draftId, message)
        ScheduledEffect.Open(message.conversation)
    }

    fun delete(message: ScheduledMessage) = takeBack(message) { draftId ->
        drafts.drop(draftId, message)
        ScheduledEffect.Deleted(message)
    }

    private fun takeBack(message: ScheduledMessage, onDone: (draftId: String) -> ScheduledEffect) {
        if (message.id in busy) return
        busy += message.id
        toTheEnd {
            val taken = drafts.takeBack(message) { session.api.deleteScheduledMessage(message.id) }
            busy -= message.id
            val error = taken.error
            when {
                error != null -> _effects.send(ScheduledEffect.Failed(error, isDraft = taken.draftId != null))
                taken.draftId != null -> _effects.send(onDone(taken.draftId))
            }
        }
    }

    /** Schedules [message] again, which was just deleted. If that doesn't work, it's a draft. */
    fun restore(message: ScheduledMessage) = toTheEnd {
        val draftId = drafts.keep(message)
        if (message.at <= Instant.now()) {
            _effects.send(ScheduledEffect.KeptAsDraft)
            return@toTheEnd
        }
        try {
            val selfUserId = checkNotNull(session.state.value).selfUserId
            val id = session.api.scheduleMessage(message.conversation, message.content, message.at, selfUserId)
            draftId?.let { drafts.drop(it, message) }
            _effects.send(ScheduledEffect.Restored(id))
        } catch (e: IOException) {
            _effects.send(ScheduledEffect.Failed(e, isDraft = true))
        } catch (e: ZulipException) {
            _effects.send(ScheduledEffect.Failed(e, isDraft = true))
        }
    }

    /** Goes on if the screen is left. */
    private fun toTheEnd(action: suspend () -> Unit) {
        viewModelScope.launch { withContext(NonCancellable) { action() } }
    }
}
