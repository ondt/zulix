package dev.ondt.zulix.ui.home

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.LeftOut
import dev.ondt.zulix.core.recent.LeftOutConversation
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.Widening
import dev.ondt.zulix.core.recent.widest
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class RecentUiState(
    val realm: RealmState,
    /** What the filters, the text in the field and the sort leave, in order. */
    val rows: List<RecentConversation>,
    /** While there's text in the field: the conversations it finds that the filters leave out, newest first. */
    val leftOut: List<LeftOutConversation>,
    val filters: RecentFilters,
    val sort: RecentSort,
    /** How many conversations there are with nothing narrowed down ([widest]). */
    val total: Int,
    /** How many of the conversations the other filters show are unread. */
    val unread: Int,
    /** When the filters leave nothing: what would bring something back. */
    val outside: List<Widening>,
    /** Whether the saved history has any conversation at all, to tell "nothing yet" from "nothing matches". */
    val hasAny: Boolean,
    /** Whether the server has older messages, which none of this counts. */
    val hasOlder: Boolean,
)

/** The recent conversations view, as a tab or a screen of its own. */
@HiltViewModel
class RecentViewModel @Inject constructor(sessions: SessionManager, private val settings: RecentSettings, private val states: HomeStates) :
    ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session

    /** The text in "Find a conversation", which isn't kept, as in the web app. */
    val field = TextFieldState()

    /** Whether the sheet with the filters and the sorting is open. */
    var isViewOpen by mutableStateOf(false)

    private val query = snapshotFlow { field.text.toString() }

    /** Whether the field has the focus. */
    var isFieldFocused by mutableStateOf(false)

    /** From the tap into the field until it's left: the top bar and the list are then about finding by name. */
    val isFinding by derivedStateOf { isFieldFocused || field.text.isNotEmpty() }

    /** Asks the server for as long as it's collected, so only while direct messages are shown. */
    val presence: Flow<Presence?> = session.presence

    /**
     * Null until there's a state to show, saved or the server's. As it opens, the list is [HomeStates.recent], worked out
     * already (the home screen keeps it going), so the first frame has it; with text in the field it's
     * worked out from the same conversations.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<RecentUiState?> = query.flatMapLatest { query ->
        if (query.isEmpty()) {
            states.recent(login)
        } else {
            states.recentBase(login).filterNotNull().map { it.found(query) }.conflate().flowOn(Dispatchers.Default)
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), states.recent(login).value)

    /** All filters and the sort back to their defaults. */
    fun resetView() = settings.reset()

    fun setView(view: RecentView) = settings.change { it.copy(view = view) }
    fun setIncludeDms(on: Boolean) = settings.change { it.copy(includeDms = on) }
    fun setUnread(on: Boolean) = settings.change { it.copy(unread = on) }
    fun setParticipated(on: Boolean) = settings.change { it.copy(participated = on) }
    fun setFolder(folder: FolderFilter) = settings.change { it.copy(folder = folder.value) }
    fun setSortBy(by: RecentSortBy) = settings.change { it.copy(sort = it.sort.copy(by = by)) }
    fun setSortReversed(reversed: Boolean) = settings.change { it.copy(sort = it.sort.reversed(reversed)) }
    fun resetSort() = settings.change { it.copy(sort = RecentSort()) }

    /** Widens the filters by what [reason] leaves out. */
    fun include(reason: LeftOut) = when (reason) {
        LeftOut.NOT_IN_FOLDER -> setFolder(FolderFilter.Any)
        LeftOut.DIRECT -> setIncludeDms(true)
        LeftOut.MUTED -> setView(RecentView.ALL_TOPICS)
        LeftOut.NOT_FOLLOWED -> setView(RecentView.STANDARD)
        LeftOut.NOT_PARTICIPATED -> setParticipated(false)
        LeftOut.READ -> setUnread(false)
    }

    /** As the web app's count does: the whole conversation, read. */
    fun markRead(conversation: Conversation) = session.markConversationRead(conversation)

    private val _failures = Channel<Exception>(Channel.BUFFERED)

    /** What failed to reach the server, for a snackbar. */
    val failures = _failures.receiveAsFlow()

    /** After a refusal the icon goes back to what it was. */
    fun setVisibility(topic: Conversation.Topic, visibility: TopicVisibility) {
        viewModelScope.launch {
            try {
                session.setTopicVisibility(topic, visibility)
            } catch (e: IOException) {
                _failures.send(e)
            } catch (e: ZulipException) {
                _failures.send(e)
            }
        }
    }

    fun link(row: RecentConversation): String? {
        val topic = row.conversation as? Conversation.Topic ?: return null
        val name = session.state.value?.channels?.get(topic.channelId)?.name
        return topicLink(login.account.realmUrl, topic.channelId, name, topic.topic, row.lastId)
    }
}
