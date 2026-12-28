package dev.ondt.zulix.ui.home

import androidx.compose.foundation.text.input.clearText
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
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.store.OlderLoad
import dev.ondt.zulix.data.ShownLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
import java.time.Instant
import javax.inject.Inject

data class RecentUiState(
    private val base: RecentBase,
    /** What's typed in the field. */
    val query: String,
    /** What the filters, the typed text and the sort leave, in order. */
    val rows: List<RecentConversation>,
    /** While something is typed: the conversations it finds that aren't in [rows], newest first. */
    val leftOut: List<LeftOutConversation>,
    /** What the list is set not to show, if there is any of it. */
    val hiddenByView: Set<LeftOut>,
) {
    val realm get() = base.realm
    val filters get() = base.filters
    val sort get() = base.sort

    /** Whether the saved history has any conversation at all, to tell "nothing yet" from "nothing matches". */
    val hasAny get() = base.conversations.isNotEmpty()

    /** Whether the server has older messages, which none of this counts. */
    val hasOlder get() = base.hasOlder

    /** Whether nothing is saved yet, so that it isn't known whether there is any conversation. */
    val isLoading get() = base.isLoading

    fun found(query: String, staying: Set<Conversation>) = base.found(query, staying)
}

/** The recent conversations view, as a tab or a screen of its own. */
@HiltViewModel
class RecentViewModel @Inject constructor(shown: ShownLogin, private val settings: RecentSettings, private val states: HomeStates) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session

    val filter = ListFilter()

    /** Whether the sheet with what the list shows and its sorting is open. */
    var isViewOpen by mutableStateOf(false)

    /** Asks the server for as long as it's collected, so only while direct messages are shown. */
    val presence: StateFlow<Presence?> = session.presence

    /** Goes up whenever the list is opened anew. */
    private val visit = MutableStateFlow(0)

    private val staying = StayingRows<Conversation>()

    /**
     * Null until there's a state to show, saved or the server's. As it opens, the list is [HomeStates.recent], worked out
     * already (the home screen keeps it going), so the first frame has it; with text in the field it's
     * worked out from the same conversations.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<RecentUiState?> = combine(snapshotFlow { filter.text }, visit, ::Pair).flatMapLatest { (query, visit) ->
        states.recent(login).filterNotNull().map { it.narrowed(query, visit) }.conflate().flowOn(Dispatchers.Default)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), states.recent(login).value)

    private fun RecentUiState.narrowed(query: String, visit: Int): RecentUiState {
        staying.begin(Triple(filters, query, visit))
        val shown = if (query.isEmpty() && staying.rows.isEmpty()) this else found(query, staying.rows)
        if (filters.unread) staying.add(shown.rows.map { it.conversation })
        return shown
    }

    /** The list was left for another tab, rather than for something opened from it. */
    fun onLeft() = visit.update { it + 1 }

    fun resetFilters() {
        filter.field.clearText()
        settings.resetFilters(login.account)
    }

    fun resetView() = settings.resetView(login.account)

    fun setShowsMuted(on: Boolean) = settings.change(login.account) { it.copy(showsMuted = on) }
    fun setIncludeDms(on: Boolean) = settings.change(login.account) { it.copy(includeDms = on) }
    fun setSortBy(by: RecentSortBy) = settings.change(login.account) { it.copy(sort = it.sort.copy(by = by)) }
    fun setSortReversed(reversed: Boolean) = settings.change(login.account) { it.copy(sort = it.sort.reversed(reversed)) }

    fun setUnread(on: Boolean) = settings.change(login.account) { it.copy(unread = on) }
    fun setFollowed(on: Boolean) = settings.change(login.account) { it.copy(followed = on) }
    fun setParticipated(on: Boolean) = settings.change(login.account) { it.copy(participated = on) }
    fun setFolder(folder: FolderFilter) = settings.change(login.account) { it.copy(folder = folder.value) }

    /** Of the messages that the list is made from. */
    val since: StateFlow<Instant?> = session.store.since
    val olderLoad: StateFlow<OlderLoad> = session.store.olderLoad

    /** Not before what's new is there. */
    val canLoadOlder: StateFlow<Boolean> = session.store.caughtUpFlow

    fun loadOlder() = session.loadOlderHistory()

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
