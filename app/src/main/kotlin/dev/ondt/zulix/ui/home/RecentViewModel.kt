package dev.ondt.zulix.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.recentConversations
import dev.ondt.zulix.core.recent.recentRows
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
class RecentViewModel @Inject constructor(sessions: SessionManager, private val settings: RecentSettings) : ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session

    private val _query = MutableStateFlow("")

    /** The filter field's text, which isn't kept, as in the web app. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val _sort = MutableStateFlow(RecentSort())

    /** Newest first until you choose otherwise; not kept, as in the web app. */
    val sort: StateFlow<RecentSort> = _sort.asStateFlow()

    /** Asks the server for as long as it's collected, so only while direct messages are shown. */
    val presence: Flow<Presence?> = session.presence

    private val all = combine(session.state.filterNotNull(), session.store.newest, session.store.senders, session.store.from) {
            realm,
            newest,
            senders,
            from,
        ->
        realm to realm.recentConversations(newest.orEmpty().values, senders, from ?: 0)
    }

    private val choices = combine(settings.filters.filterNotNull(), _query, _sort, ::Triple)

    /** Null until the first connection. */
    val state: StateFlow<RecentUiState?> = combine(all, choices) { (realm, conversations), (saved, query, sort) ->
        val filters = RecentFilters(
            saved.view,
            saved.includeDms,
            saved.unread,
            saved.participated,
            FolderFilter.of(saved.folder, realm.folders),
        )
        RecentUiState(realm, realm.recentRows(conversations, filters, query, sort), filters, conversations.isNotEmpty())
    }
        .conflate()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setQuery(query: String) {
        _query.value = query
    }

    fun chooseSort(column: RecentSortBy) = _sort.update { it.choose(column) }

    fun setView(view: RecentView) = settings.change { it.copy(view = view) }
    fun setIncludeDms(on: Boolean) = settings.change { it.copy(includeDms = on) }
    fun setUnread(on: Boolean) = settings.change { it.copy(unread = on) }
    fun setParticipated(on: Boolean) = settings.change { it.copy(participated = on) }
    fun setFolder(folder: FolderFilter) = settings.change { it.copy(folder = folder.value) }

    /** As the web app's count does: the whole conversation, read. */
    fun markRead(conversation: Conversation) = session.markConversationRead(conversation)

    /** A refusal shows by the icon going back to what it was. */
    fun setVisibility(topic: Conversation.Topic, visibility: TopicVisibility) {
        viewModelScope.launch { runCatching { session.setTopicVisibility(topic, visibility) } }
    }

    fun link(row: RecentConversation): String? {
        val topic = row.conversation as? Conversation.Topic ?: return null
        val name = session.state.value?.channels?.get(topic.channelId)?.name
        return topicLink(login.account.realmUrl, topic.channelId, name, topic.topic, row.lastId)
    }
}
