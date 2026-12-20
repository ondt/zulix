package dev.ondt.zulix.ui.home

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.recentConversations
import dev.ondt.zulix.core.recent.recentRows
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.pickerChoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Every conversation of the saved history as Recent lists them, before the filter field and the sort. */
data class RecentBase(val realm: RealmState, val conversations: List<RecentConversation>, val filters: RecentFilters)

/**
 * The home screen's lists, worked out once for the login, off the main thread, for every screen
 * that shows them: the home screen's tabs, and the same lists opened from More as screens of
 * their own. A screen opening shows the last of them from its first frame, rather than nothing
 * (or "Connecting") until it has worked them out for itself, and the list then follows along.
 *
 * They are worked out while Zulix is in front ([keepWarm]) or a screen shows them, so that a tab
 * or screen opened for the first time has its list. While a screen shows the home lists or
 * Recent, every change is worked out at once. While none does, as with
 * a conversation open, changes are worked out at most every [UNSEEN_PACE], from the newest state
 * by then: with thousands of conversations, each time costs a lot, and a busy organization sends
 * events every second. A screen that starts showing them gets the last ones on its first frame,
 * at most that old, and anything newer is worked out at once, in the few milliseconds before
 * the screen's transition fades it in. The recipient picker's choices only change with people
 * and channels, and are worked out at once.
 */
@Singleton
class HomeStates @Inject constructor(
    private val inboxSettings: InboxSettings,
    private val recentSettings: RecentSettings,
    @param:AppScope private val scope: CoroutineScope,
) {
    private var lists: Lists? = null

    @Synchronized
    private fun lists(login: SessionState.LoggedIn): Lists =
        lists?.takeIf { it.session === login.session } ?: Lists(login).also { lists = it }

    private inner class Lists(login: SessionState.LoggedIn) {
        val session = login.session
        val home = MutableStateFlow<HomeUiState?>(null)
        val recentBase = MutableStateFlow<RecentBase?>(null)
        val recent = MutableStateFlow<RecentUiState?>(null)

        /** How many [keepWarm] calls run. */
        val warm = MutableStateFlow(0)

        /** Whether some screen shows the home lists or Recent. */
        val seen: StateFlow<Boolean> = combine(home.subscriptionCount, recentBase.subscriptionCount, recent.subscriptionCount) { a, b, c ->
            a + b + c > 0
        }.stateIn(scope, SharingStarted.Eagerly, false)

        val picker: StateFlow<PickerChoices?> = session.state.filterNotNull()
            .distinctUntilChanged { old, new -> old.users === new.users && old.channels === new.channels }
            .map { it.pickerChoices() }
            .conflate()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

        init {
            val homeInputs = combine(session.state.filterNotNull(), session.store.newest, inboxSettings.filter(login.account), ::HomeInputs)
            val recentInputs = combine(
                session.state.filterNotNull(),
                session.store.newest,
                session.store.senders,
                session.store.from,
                recentSettings.filters.filterNotNull(),
                ::RecentInputs,
            )
            scope.launch {
                combine(warm, seen) { warm, seen -> warm > 0 || seen }.distinctUntilChanged().collectLatest { active ->
                    if (!active) return@collectLatest
                    coroutineScope {
                        launch {
                            homeInputs.paced(seen, UNSEEN_PACE) { it.build() }.flowOn(Dispatchers.Default).collect { home.value = it }
                        }
                        launch {
                            recentInputs.paced(seen, UNSEEN_PACE) { it.build().let { base -> base to base.rows("", RecentSort()) } }
                                .flowOn(Dispatchers.Default)
                                .collect { (base, rows) ->
                                    recentBase.value = base
                                    recent.value = rows
                                }
                        }
                    }
                }
            }
        }
    }

    /** Null until the first connection. */
    fun home(login: SessionState.LoggedIn): StateFlow<HomeUiState?> = lists(login).home

    /** Recent's conversations and its saved filters. Null until the first connection. */
    fun recentBase(login: SessionState.LoggedIn): StateFlow<RecentBase?> = lists(login).recentBase

    /** Recent as it opens: the filter field empty and newest first. Null until the first connection. */
    fun recent(login: SessionState.LoggedIn): StateFlow<RecentUiState?> = lists(login).recent

    /** Everyone and every channel New conversation lists, in its order. Null until the first connection. */
    fun picker(login: SessionState.LoggedIn): StateFlow<PickerChoices?> = lists(login).picker

    /** Keeps all of them worked out as they change, until cancelled. */
    suspend fun keepWarm(login: SessionState.LoggedIn) {
        val lists = lists(login)
        lists.warm.update { it + 1 }
        try {
            lists.picker.collect {}
        } finally {
            lists.warm.update { it - 1 }
        }
    }

    private class HomeInputs(val realm: RealmState, val saved: Map<Conversation, Message>?, val filter: InboxFilter) {
        fun build(): HomeUiState {
            val inbox = realm.inbox(filter)
            return HomeUiState(
                realm = realm,
                inbox = inbox,
                inboxFilter = filter,
                inboxUnread = if (filter == InboxFilter.DEFAULT) inbox.unread else realm.inbox().unread,
                channels = realm.channelGroups(),
                direct = realm.directConversations(saved.orEmpty()),
                mentions = realm.unreads.mentions.size,
            )
        }
    }

    private class RecentInputs(
        val realm: RealmState,
        val newest: Map<Conversation, Message>?,
        val senders: Map<Conversation, List<Int>>,
        val from: Long?,
        val saved: SavedRecentFilters,
    ) {
        fun build() = RecentBase(
            realm,
            realm.recentConversations(newest.orEmpty().values, senders, from ?: 0),
            RecentFilters(saved.view, saved.includeDms, saved.unread, saved.participated, FolderFilter.of(saved.folder, realm.folders)),
        )
    }

    private companion object {
        /** How often the lists are worked out at most while no screen shows them. */
        val UNSEEN_PACE = 2.seconds
    }
}

/**
 * Builds from the newest of these inputs, skipping any that came in the meantime. While [seen],
 * each is built at once; otherwise at most once every [pace], and at once when [seen] turns true.
 */
private fun <I : Any, T> Flow<I>.paced(seen: StateFlow<Boolean>, pace: Duration, build: (I) -> T): Flow<T> = channelFlow {
    val inputs = this@paced.conflate().produceIn(this)
    var built: TimeMark? = null
    while (true) {
        var input = inputs.receiveCatching().getOrNull() ?: break
        val wait = built?.let { pace - it.elapsedNow() }
        if (wait != null && wait.isPositive() && !seen.value) withTimeoutOrNull(wait) { seen.first { it } }
        inputs.tryReceive().getOrNull()?.let { input = it }
        built = TimeSource.Monotonic.markNow()
        send(build(input))
    }
}

/** The rows for the filter field's [query] and [sort]. */
fun RecentBase.rows(query: String, sort: RecentSort) =
    RecentUiState(realm, realm.recentRows(conversations, filters, query, sort), filters, conversations.isNotEmpty())
