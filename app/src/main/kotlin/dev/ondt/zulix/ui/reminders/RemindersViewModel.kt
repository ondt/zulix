package dev.ondt.zulix.ui.reminders

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.note
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

sealed interface ReminderEffect {
    class Open(val conversation: Conversation, val messageId: Long) : ReminderEffect

    /** With [canUndo], its time is still to come. */
    class Deleted(val reminder: Reminder, val canUndo: Boolean) : ReminderEffect

    /** Its time passed before it could be set again. */
    data object TooLate : ReminderEffect

    /** The message was deleted, or you may not read it any more. */
    data object MessageGone : ReminderEffect
    class Failed(val error: Throwable) : ReminderEffect
}

@HiltViewModel
class RemindersViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    /** The next one first. Null for a moment. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val reminders: StateFlow<List<ShownReminder>?> = session.state.filterNotNull().map { it.reminders }.distinctUntilChanged()
        .flatMapLatest { reminders ->
            val sorted = reminders.values.sortedBy { it.at }
            places(sorted.mapTo(HashSet()) { it.messageId }).map { places ->
                val users = session.state.value?.users.orEmpty()
                sorted.map { it.shown(login.account, users, places[it.messageId]) }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The conversations of the messages with these IDs, of those that are saved, and again when some are moved. */
    private fun places(messageIds: Set<Long>) = flow {
        suspend fun read() = emit(messageIds.mapNotNull { id -> savedPlace(id)?.let { id to it } }.toMap())
        session.store.changes.onSubscription { read() }.collect { change ->
            if (messageIds.any { it in change.updated || it in change.inserted }) read()
        }
    }.distinctUntilChanged()

    private suspend fun savedPlace(messageId: Long): Conversation? = try {
        session.store.message(messageId)?.conversation
    } catch (_: IOException) {
        null // the saved messages can't be read
    }

    private val _effects = Channel<ReminderEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /** The reminders the server is asked about: to delete them, or for where their message is. */
    var busy by mutableStateOf(emptySet<Int>())
        private set

    /**
     * Opens the message of [shown]. If it isn't saved, the server says where it is by now, or that it's gone. Without an
     * answer it opens where it was when the reminder was set.
     */
    fun open(shown: ShownReminder) {
        val reminder = shown.reminder
        val id = reminder.messageId
        if (reminder.id in busy) return
        busy += reminder.id
        viewModelScope.launch {
            _effects.send(
                try {
                    val place = savedPlace(id) ?: askForPlace(id) ?: shown.conversation
                    if (place == null) ReminderEffect.MessageGone else ReminderEffect.Open(place, id)
                } catch (e: ZulipException) {
                    // A login that ended shows by itself, and too many requests say nothing about the message.
                    if (e.httpStatus in GoneStatus) ReminderEffect.MessageGone else ReminderEffect.Failed(e)
                },
            )
            busy -= reminder.id
        }
    }

    private suspend fun askForPlace(messageId: Long): Conversation? {
        if (status.value != ConnectionStatus.LIVE) return null
        return try {
            withTimeoutOrNull(5.seconds) { session.api.message(messageId).toMessage(login.account.userId).conversation }
        } catch (_: IOException) {
            null
        }
    }

    fun delete(reminder: Reminder) {
        if (reminder.id in busy) return
        busy += reminder.id
        toTheEnd {
            session.api.deleteReminder(reminder.id)
            ReminderEffect.Deleted(reminder, canUndo = reminder.at > Instant.now())
        }.invokeOnCompletion { busy -= reminder.id }
    }

    /** Sets [reminder] again, which was just deleted. */
    fun restore(reminder: Reminder) {
        toTheEnd {
            if (reminder.at <= Instant.now()) return@toTheEnd ReminderEffect.TooLate
            session.api.createReminder(reminder.messageId, reminder.at, reminder.note)
            null
        }
    }

    /** Goes on if the screen is left. */
    private fun toTheEnd(action: suspend () -> ReminderEffect?) = viewModelScope.launch {
        withContext(NonCancellable) {
            val effect = try {
                action()
            } catch (e: IOException) {
                ReminderEffect.Failed(e)
            } catch (e: ZulipException) {
                ReminderEffect.Failed(e)
            }
            effect?.let { _effects.send(it) }
        }
    }
}

/** How the server refuses a message that doesn't exist or that you may not read. */
private val GoneStatus = setOf(400, 403, 404)
