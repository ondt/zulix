package dev.ondt.zulix.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val realm: RealmState,
    val inbox: InboxList,
    /** What [inbox] lists. */
    val inboxFilter: InboxFilter,
    /** The Inbox tab's badge: unread in the standard view whatever the filter, as the web app's left sidebar counts. */
    val inboxUnread: Int,
    val channels: List<ChannelGroup>,
    val direct: List<ConversationRow>,
    val mentions: Int,
)

@HiltViewModel
class HomeViewModel @Inject constructor(sessions: SessionManager, homeTabs: HomeTabs, private val inboxSettings: InboxSettings) :
    ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session

    val layout: StateFlow<HomeLayout<HomeView>?> = homeTabs.chosen

    init {
        // The feeds you have as tabs load in the background, so that they open at once.
        viewModelScope.launch {
            homeTabs.chosen.filterNotNull().map { it.tabs.mapNotNull(HomeView::narrow) }.distinctUntilChanged()
                .collect(session::ensureReady)
        }
    }
    val status: StateFlow<ConnectionStatus> = session.status
    val connectionError: StateFlow<Throwable?> = session.connectionError

    /** Asks the server for as long as it's collected, so only do that while the dots can be seen. */
    val presence: Flow<Presence?> = session.presence

    /** Null until the first connection. */
    val uiState: StateFlow<HomeUiState?> =
        combine(session.state.filterNotNull(), session.store.newest, inboxSettings.filter(login.account)) { realm, saved, filter ->
            val newest = saved.orEmpty()
            val inbox = realm.inbox(filter)
            HomeUiState(
                realm = realm,
                inbox = inbox,
                inboxFilter = filter,
                inboxUnread = if (filter == InboxFilter.DEFAULT) inbox.unread else realm.inbox().unread,
                channels = realm.channelGroups(),
                direct = realm.directConversations(newest),
                mentions = realm.unreads.mentions.size,
            )
        }
            .conflate() // during a burst of events, only the last result matters
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Shows as soon as it's saved, a moment later. */
    fun setInboxFilter(filter: InboxFilter) = inboxSettings.setFilter(login.account, filter)
}
