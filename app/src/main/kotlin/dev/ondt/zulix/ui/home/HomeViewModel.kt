package dev.ondt.zulix.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.core.session.UnreadPart
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.Question
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

data class HomeUiState(
    val realm: RealmState,
    val inbox: InboxList,
    /** What [inbox] lists. */
    val inboxView: InboxView,
    /** How much is unread in [inbox] without its filters. */
    val inboxTotal: Int,
    /** Whether something unread is muted, and so not shown. */
    val inboxHidesMuted: Boolean,
    /** The Inbox tab's badge: unread in the standard view whatever [inboxView] is, as the web app's left sidebar counts. */
    val inboxUnread: Int,
    /** The Direct messages tab's badge, whatever the Inbox shows too. */
    val directUnread: Int,
    val channels: List<ChannelGroup>,
    val direct: List<ConversationRow>,
    val mentions: Int,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    shown: ShownLogin,
    homeTabs: HomeTabs,
    private val inboxSettings: InboxSettings,
    private val failures: UnseenFailures,
    channelTap: ChannelTapSettings,
    private val openingSettings: OpeningSettings,
    private val states: HomeStates,
    channels: LastChannels,
    private val welcomeBack: WelcomeBack,
) : ViewModel() {
    private val login = shown.get()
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
        viewModelScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    welcomeBack.watch(login)
                    awaitCancellation()
                } finally {
                    welcomeBack.use(login.account.key)
                }
            }
        }
    }

    /** What Zulix opens with. Null for a moment at startup. */
    val opening: StateFlow<Opening?> = openingSettings.choice

    /** The tab that shows, or the one before More. */
    fun onTab(tab: LastTab) = openingSettings.onTab(login.account.key, tab)

    /** How many drafts there are. */
    val draftCount: StateFlow<Int> = login.drafts.drafts.map { it.listed.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), login.drafts.drafts.value.listed.size)
    val status: StateFlow<ConnectionStatus> = session.status

    /** What the session is busy with, for the loading screen. */
    val running: StateFlow<List<Task>> = session.running

    /** When the step that a [running] task is at began. */
    fun since(task: Task) = session.since(task)

    /** Whether the server has answered anything yet, for the loading screen. */
    val hasAnswered: StateFlow<Boolean> = session.hasAnswered

    /** Why connecting failed, for the loading screen. */
    val loadingError: StateFlow<LoadingError?> = session.loadingErrors()
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            session.connectionError.value?.let { LoadingError.of(it, session.online.value, session.retryAt) },
        )

    /** Whether nothing was saved and the server hasn't answered yet. With a state, [uiState] may still take a moment. */
    val hasNothingToShow: Boolean get() = session.state.value == null

    /**
     * Whether the loading screen has its button to Settings: once connecting failed, or loading has taken
     * [SETTINGS_AFTER]. It stays from then on. Counted here, so that turning the phone or coming back from Settings
     * doesn't start it over.
     */
    val offersSettings: StateFlow<Boolean> = flow {
        withTimeoutOrNull(SETTINGS_AFTER) { session.connectionError.first { it != null } }
        emit(true)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Asks the server for as long as it's collected, so only do that while the dots can be seen. */
    val presence: StateFlow<Presence?> = session.presence

    /** Null until there's a state to show, saved or the server's. Shared with every screen showing these lists, see [HomeStates]. */
    val uiState: StateFlow<HomeUiState?> = states.home(login)

    /** Until the lists of all tabs are there and current. */
    suspend fun awaitLists() {
        uiState.first { it != null }
        states.recent(login).first { it?.isLoading == false }
        states.freshen(login)
    }

    /** What touching a channel does. Null for a moment at startup, as is [folded]. */
    val tap: StateFlow<ChannelAction?> = channelTap.tap

    /** What's folded in the Inbox, see [InboxSettings.folded]. */
    val folded: StateFlow<Set<String>?> = inboxSettings.folded(login.account, viewModelScope)

    fun setFolded(items: Set<String>, isFolded: Boolean) = inboxSettings.setFolded(login.account, items, isFolded)

    /** Shows as soon as it's saved, a moment later. */
    fun changeInboxView(change: (InboxView) -> InboxView) = inboxSettings.changeView(login.account, change)

    /** Whether the Inbox groups channels by folder, which the account keeps. */
    fun setInboxFolders(isOn: Boolean) = request(R.string.unseen_folders) { session.change(AccountSettings.INBOX_FOLDERS, isOn) }

    /** Whether the Inbox's View sheet is open. */
    var isInboxViewOpen by mutableStateOf(false)

    val inboxFilter = ListFilter()

    fun resetInboxFilters() {
        inboxFilter.field.clearText()
        changeInboxView { it.copy(mentions = false, followed = false) }
    }

    /** What the Inbox shows with the text in its field, or null without any. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val foundInbox: StateFlow<FoundInbox?> = snapshotFlow { inboxFilter.text }.flatMapLatest { query ->
        if (query.isEmpty()) {
            flowOf(null)
        } else {
            uiState.filterNotNull().map { it.realm.foundInbox(it.inboxView, query) }.conflate().flowOn(Dispatchers.Default)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The channels last opened, see [LastChannels]. */
    val lastChannels: StateFlow<List<Int>> = channels.of(login.account.key).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** What was asked for in the menu of a held tab and waits for a yes. */
    var asked by mutableStateOf<Question?>(null)

    /** Marks the messages of a whole feed read. */
    fun markAllRead(narrow: Narrow) = request(R.string.unseen_read) { session.markAllRead(narrow) }

    fun unstarAll() = request(R.string.unseen_unstar_all) { session.unstarAll() }

    fun deleteAllDrafts() = with(login.drafts) { forget(delete(drafts.value.listed.mapTo(HashSet()) { it.id })) }

    private fun request(@StringRes failure: Int, request: suspend () -> Unit) =
        failures.request(viewModelScope, session, failure).also { it.start(request) }.close()

    /** Whether the Inbox offers to mark everything as read. */
    val isWelcomedBack: StateFlow<Boolean> = welcomeBack.isOffered(login.account.key)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun endWelcome() = welcomeBack.end(login.account.key)

    fun markEverythingRead(part: UnreadPart = UnreadPart.ALL) {
        // It offers to mark everything, which a part of it leaves to do.
        if (part == UnreadPart.ALL) endWelcome()
        viewModelScope.launch {
            try {
                session.markEverythingRead(part)
            } catch (_: IOException) {
                // Only if nothing is known to be unread, so nothing looks different either.
            } catch (_: ZulipException) {
            }
        }
    }

    private companion object {
        val SETTINGS_AFTER = 5.seconds
    }
}
