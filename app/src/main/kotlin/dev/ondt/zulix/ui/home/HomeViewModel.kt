package dev.ondt.zulix.ui.home

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.SessionManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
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
class HomeViewModel @Inject constructor(
    sessions: SessionManager,
    homeTabs: HomeTabs,
    private val inboxSettings: InboxSettings,
    channelTouches: ChannelTouchSettings,
    states: HomeStates,
    drafts: DraftStore,
) : ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session

    val layout: StateFlow<HomeLayout<HomeView>?> = homeTabs.chosen

    init {
        // The feeds you have as tabs load in the background, so that they open at once.
        viewModelScope.launch {
            homeTabs.chosen.filterNotNull().map { it.tabs.mapNotNull(HomeView::narrow) }.distinctUntilChanged()
                .collect(session::ensureReady)
        }
        // The lists of the tabs and the screens opened from them, worked out ahead while Zulix is in front.
        viewModelScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { states.keepWarm(login) }
        }
    }

    /** How many drafts there are. */
    val draftCount: StateFlow<Int> = drafts.drafts.map { it.listed.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), drafts.drafts.value.listed.size)
    val status: StateFlow<ConnectionStatus> = session.status
    val connectionError: StateFlow<Throwable?> = session.connectionError

    /** Asks the server for as long as it's collected, so only do that while the dots can be seen. */
    val presence: Flow<Presence?> = session.presence

    /** Null until there's a state to show, saved or the server's. Shared with every screen showing these lists, see [HomeStates]. */
    val uiState: StateFlow<HomeUiState?> = states.home(login)

    /** What touching a channel does. Null for a moment at startup, as is [folded]. */
    val touches: StateFlow<ChannelTouches?> = channelTouches.touches

    /** What's folded in the Inbox while touching a channel does that, see [InboxSettings.folded]. */
    val folded: StateFlow<Set<String>?> = inboxSettings.folded(login.account, viewModelScope)

    fun toggleFolded(item: String) = inboxSettings.toggleFolded(login.account, item)

    /** Shows as soon as it's saved, a moment later. */
    fun setInboxFilter(filter: InboxFilter) = inboxSettings.setFilter(login.account, filter)
}
