package dev.ondt.zulix.ui.home

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.LeftOut
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.hiddenByView
import dev.ondt.zulix.core.recent.leftOutRows
import dev.ondt.zulix.core.recent.recentConversations
import dev.ondt.zulix.core.recent.recentRows
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.hasMutedUnread
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.newconversation.LastUse
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.Recipients
import dev.ondt.zulix.ui.newconversation.byLastUse
import dev.ondt.zulix.ui.newconversation.lastUse
import dev.ondt.zulix.ui.newconversation.pickerChoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Every conversation of the saved history as Recent lists them, before the filters, the sort and the text in its field. */
data class RecentBase(
    val realm: RealmState,
    val conversations: List<RecentConversation>,
    val filters: RecentFilters,
    val sort: RecentSort,
    /** Whether the server has older messages than the saved history. */
    val hasOlder: Boolean,
    /** Whether nothing is saved yet: the first messages are on their way. */
    val isLoading: Boolean,
)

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
 * the screen's transition fades it in. Going back asks for them first ([freshen]), so a back
 * gesture reveals them current. The pickers' choices only change with people and channels, and
 * are worked out at once. Their order in New conversation follows Recent.
 */
@Singleton
class HomeStates @Inject constructor(private val inboxSettings: InboxSettings, private val recentSettings: RecentSettings) {
    private val lists = ConcurrentHashMap<SessionState.LoggedIn, Lists>()

    private fun lists(login: SessionState.LoggedIn): Lists = lists.computeIfAbsent(login, ::Lists).also {
        // They end with the login. A screen on its way out can still ask for them after that.
        login.scope.coroutineContext.job.invokeOnCompletion { lists -= login }
    }

    private inner class Lists(login: SessionState.LoggedIn) {
        val session = login.session
        private val scope = login.scope
        val home = MutableStateFlow<HomeUiState?>(null)
        val recentBase = MutableStateFlow<RecentBase?>(null)
        val recent = MutableStateFlow<RecentUiState?>(null)

        /** Bumped by [freshen]: whatever changed is worked out at once, as if a screen showed it. */
        val urgent = MutableStateFlow(0)

        /** How many of the lists have changes that aren't worked out yet. */
        val behind = MutableStateFlow(0)

        /** How many [keepWarm] calls run. */
        val warm = MutableStateFlow(0)

        /** Whether some screen shows the home lists or Recent. */
        val seen: StateFlow<Boolean> = combine(home.subscriptionCount, recentBase.subscriptionCount, recent.subscriptionCount) { a, b, c ->
            a + b + c > 0
        }.stateIn(scope, SharingStarted.Eagerly, false)

        val picker: StateFlow<PickerChoices?> = session.state.filterNotNull()
            .distinctUntilChanged { old, new ->
                old.users === new.users && old.channels === new.channels && old.mutedUserIds == new.mutedUserIds
            }
            .map { it.pickerChoices() }
            .conflate()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

        private val lastUse = MutableStateFlow<LastUse?>(null)

        val recipients: StateFlow<Recipients?> = combine(picker.filterNotNull(), lastUse.filterNotNull(), PickerChoices::byLastUse)
            .conflate()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

        init {
            val homeInputs = combine(session.state.filterNotNull(), session.store.newest, inboxSettings.view(login.account), ::HomeInputs)
            val recentInputs = combine(
                session.state.filterNotNull(),
                session.store.newest,
                session.store.senders,
                session.store.from,
                recentSettings.filters(login.account),
                ::RecentInputs,
            )
            scope.launch {
                combine(warm, seen) { warm, seen -> warm > 0 || seen }.distinctUntilChanged().collectLatest { active ->
                    if (!active) return@collectLatest
                    coroutineScope {
                        launch(Dispatchers.Default) { homeInputs.publishPaced { home.value = it.build() } }
                        launch(Dispatchers.Default) {
                            recentInputs.publishPaced {
                                val base = it.build()
                                recentBase.value = base
                                recent.value = base.found("")
                                if (it.newest != null) lastUse.value = it.realm.lastUse(it.newest, it.senders)
                            }
                        }
                    }
                }
            }
        }

        /**
         * Publishes what [publish] works out from the newest of these inputs, skipping any that came
         * in the meantime. While [seen], each at once; otherwise at most once every [UNSEEN_PACE],
         * and at once when [seen] turns true or [freshen] asks.
         */
        private suspend fun <I : Any> Flow<I>.publishPaced(publish: (I) -> Unit) = coroutineScope {
            val inputs = conflate().produceIn(this)
            var built: TimeMark? = null
            var builtAsked = urgent.value
            var isBehind = false
            fun setBehind(now: Boolean) {
                if (now != isBehind) behind.update { if (now) it + 1 else it - 1 }
                isBehind = now
            }
            try {
                var next: I? = null
                while (true) {
                    var input = next ?: inputs.receiveCatching().getOrNull() ?: break
                    setBehind(true)
                    val wait = built?.let { UNSEEN_PACE - it.elapsedNow() }
                    if (wait != null && wait.isPositive()) {
                        withTimeoutOrNull(wait) { combine(seen, urgent) { shown, asked -> shown || asked != builtAsked }.first { it } }
                    }
                    inputs.tryReceive().getOrNull()?.let { input = it }
                    built = TimeSource.Monotonic.markNow()
                    builtAsked = urgent.value
                    publish(input)
                    next = inputs.tryReceive().getOrNull()
                    if (next == null) setBehind(false)
                }
            } finally {
                setBehind(false)
            }
        }
    }

    /** Null until there's a state to show, saved or the server's. */
    fun home(login: SessionState.LoggedIn): StateFlow<HomeUiState?> = lists(login).home

    /** Recent's conversations, its saved filters and its sort. Null until there's a state to show, saved or the server's. */
    fun recentBase(login: SessionState.LoggedIn): StateFlow<RecentBase?> = lists(login).recentBase

    /** Recent as it opens, with nothing in its field. Null until there's a state to show, saved or the server's. */
    fun recent(login: SessionState.LoggedIn): StateFlow<RecentUiState?> = lists(login).recent

    /** Everyone and every channel to pick from. Null until there's a state to show, saved or the server's. */
    fun picker(login: SessionState.LoggedIn): StateFlow<PickerChoices?> = lists(login).picker

    /** The same as New conversation lists them, the last used first. Null until it's known what was used. */
    fun recipients(login: SessionState.LoggedIn): StateFlow<Recipients?> = lists(login).recipients

    /**
     * Works out at once whatever changed since the home lists and Recent were last worked out, and
     * returns once they're current: going back reveals the screen below, which may show them.
     */
    suspend fun freshen(login: SessionState.LoggedIn) {
        val lists = lists(login)
        lists.urgent.update { it + 1 }
        lists.behind.first { it == 0 }
    }

    /** Keeps all of them worked out as they change, until cancelled. */
    suspend fun keepWarm(login: SessionState.LoggedIn) {
        val lists = lists(login)
        lists.warm.update { it + 1 }
        try {
            lists.recipients.collect {}
        } finally {
            lists.warm.update { it - 1 }
        }
    }

    private class HomeInputs(val realm: RealmState, val saved: Map<Conversation, Message>?, val view: InboxView) {
        fun build(): HomeUiState {
            val inbox = realm.inbox(view)
            val standard = if (view == InboxView()) inbox else realm.inbox()
            val everything = view.copy(mentions = false, followed = false)
            return HomeUiState(
                realm = realm,
                inbox = inbox,
                inboxView = view,
                inboxTotal = when (everything) {
                    view -> inbox.unread
                    InboxView() -> standard.unread
                    else -> realm.inbox(everything).unread
                },
                inboxHidesMuted = !view.showsMuted && realm.hasMutedUnread,
                inboxUnread = standard.unread,
                directUnread = standard.direct.sumOf { it.unread },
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
            RecentFilters(
                saved.showsMuted,
                saved.includeDms,
                saved.followed,
                saved.unread,
                saved.participated,
                FolderFilter.of(saved.folder, realm.folders),
            ),
            saved.sort,
            hasOlder = from != null && from > 0,
            isLoading = from == null,
        )
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun homeStates(): HomeStates
    }

    companion object {
        /** How often the lists are worked out at most while no screen shows them. */
        private val UNSEEN_PACE = 2.seconds

        fun get(context: Context): HomeStates =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).homeStates()
    }
}

/** What Recent shows with [query] in its field. With the unread filter, those in [staying] stay once they're read. */
fun RecentBase.found(query: String, staying: Set<Conversation> = emptySet()) = RecentUiState(
    base = this,
    query = query,
    rows = realm.recentRows(conversations, filters, query, sort, staying),
    leftOut = if (query.isEmpty()) {
        emptyList()
    } else {
        realm.leftOutRows(conversations, filters, query).filterNot { it.reason == LeftOut.READ && it.row.conversation in staying }
    },
    hiddenByView = realm.hiddenByView(conversations, filters),
)
