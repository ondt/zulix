package dev.ondt.zulix.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class RecentUiState(
    val realm: RealmState,
    /** What the filters, the filter field and the sort leave, in order. */
    val rows: List<RecentConversation>,
    val filters: RecentFilters,
    /** Whether the saved history has any conversation at all, to tell "nothing yet" from "nothing matches". */
    val hasAny: Boolean,
)

/** The recent conversations view, as a tab or a screen of its own. */
@HiltViewModel
class RecentViewModel @Inject constructor(sessions: SessionManager, private val settings: RecentSettings, private val states: HomeStates) :
    ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session

    private val _query = MutableStateFlow("")

    /** The filter field's text, which isn't kept, as in the web app. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val _areFiltersOpen = MutableStateFlow(false)

    /** Whether the rows with the filters show. Closed at every start of the app. */
    val areFiltersOpen: StateFlow<Boolean> = _areFiltersOpen.asStateFlow()

    private val _sort = MutableStateFlow(RecentSort())

    /** Newest first until you choose otherwise; not kept, as in the web app. */
    val sort: StateFlow<RecentSort> = _sort.asStateFlow()

    /** Asks the server for as long as it's collected, so only while direct messages are shown. */
    val presence: Flow<Presence?> = session.presence

    /**
     * Null until there's a state to show, saved or the server's. As it opens, the list is [HomeStates.recent], worked out
     * already (the home screen keeps it going), so the first frame has it; the filter field and the
     * sort work theirs out from the same conversations.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<RecentUiState?> = combine(_query, _sort, ::Pair).flatMapLatest { (query, sort) ->
        if (query.isEmpty() && sort == RecentSort()) {
            states.recent(login)
        } else {
            states.recentBase(login).filterNotNull().map { it.rows(query, sort) }.conflate().flowOn(Dispatchers.Default)
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), states.recent(login).value)

    fun setQuery(query: String) {
        _query.value = query
    }

    /** Closing them keeps the filters but clears the text: nobody would see why it hides rows. */
    fun toggleFilters() {
        if (_areFiltersOpen.value) _query.value = ""
        _areFiltersOpen.update { !it }
    }

    /** Back to the defaults, with no text. */
    fun resetFilters() {
        _query.value = ""
        settings.reset()
    }

    fun chooseSort(column: RecentSortBy) = _sort.update { it.choose(column) }

    fun setView(view: RecentView) = settings.change { it.copy(view = view) }
    fun setIncludeDms(on: Boolean) = settings.change { it.copy(includeDms = on) }
    fun setUnread(on: Boolean) = settings.change { it.copy(unread = on) }
    fun setParticipated(on: Boolean) = settings.change { it.copy(participated = on) }
    fun setFolder(folder: FolderFilter) = settings.change { it.copy(folder = folder.value) }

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
