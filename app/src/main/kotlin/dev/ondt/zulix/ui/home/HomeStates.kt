package dev.ondt.zulix.ui.home

import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.recentConversations
import dev.ondt.zulix.core.recent.recentRows
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.pickerChoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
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
import javax.inject.Singleton

/** Every conversation of the saved history as Recent lists them, before the filter field and the sort. */
data class RecentBase(val realm: RealmState, val conversations: List<RecentConversation>, val filters: RecentFilters)

/**
 * The home screen's lists, worked out once for the login, off the main thread, for every screen
 * that shows them: the home screen's tabs, and the same lists opened from More as screens of
 * their own. A screen opening shows the last of them from its first frame, rather than nothing
 * (or "Connecting") until it has worked them out for itself, and the list then follows along.
 *
 * Each is worked out while some screen shows it and for 5 seconds after, and all of them, the
 * recipient picker's choices too, while Zulix is in front ([keepWarm]), so that a tab or screen
 * opened for the first time has its list. Their last value stays for the next screen.
 */
@Singleton
class HomeStates @Inject constructor(
    private val inboxSettings: InboxSettings,
    private val recentSettings: RecentSettings,
    @param:AppScope private val scope: CoroutineScope,
) {
    private var home: PerSession<HomeUiState?>? = null
    private var recentBase: PerSession<RecentBase?>? = null
    private var recent: PerSession<RecentUiState?>? = null
    private var picker: PerSession<PickerChoices?>? = null

    private class PerSession<T>(val session: ZulipSession, val state: StateFlow<T>)

    /** Null until the first connection. */
    @Synchronized
    fun home(login: SessionState.LoggedIn): StateFlow<HomeUiState?> = home?.takeIf { it.session === login.session }?.state
        ?: run {
            val session = login.session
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
                .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
                .also { home = PerSession(session, it) }
        }

    /** Recent's conversations and its saved filters. Null until the first connection. */
    @Synchronized
    fun recentBase(login: SessionState.LoggedIn): StateFlow<RecentBase?> = recentBase?.takeIf { it.session === login.session }?.state
        ?: run {
            val session = login.session
            combine(
                session.state.filterNotNull(),
                session.store.newest,
                session.store.senders,
                session.store.from,
                recentSettings.filters.filterNotNull(),
            ) { realm, newest, senders, from, saved ->
                RecentBase(
                    realm,
                    realm.recentConversations(newest.orEmpty().values, senders, from ?: 0),
                    RecentFilters(
                        saved.view,
                        saved.includeDms,
                        saved.unread,
                        saved.participated,
                        FolderFilter.of(saved.folder, realm.folders),
                    ),
                )
            }
                .conflate()
                .flowOn(Dispatchers.Default)
                .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
                .also { recentBase = PerSession(session, it) }
        }

    /** Recent as it opens: the filter field empty and newest first. Null until the first connection. */
    @Synchronized
    fun recent(login: SessionState.LoggedIn): StateFlow<RecentUiState?> = recent?.takeIf { it.session === login.session }?.state
        ?: recentBase(login).filterNotNull()
            .map { it.rows("", RecentSort()) }
            .conflate()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
            .also { recent = PerSession(login.session, it) }

    /** Everyone and every channel New conversation lists, in its order. Null until the first connection. */
    @Synchronized
    fun picker(login: SessionState.LoggedIn): StateFlow<PickerChoices?> = picker?.takeIf { it.session === login.session }?.state
        ?: login.session.state.filterNotNull()
            .distinctUntilChanged { old, new -> old.users === new.users && old.channels === new.channels }
            .map { it.pickerChoices() }
            .conflate()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
            .also { picker = PerSession(login.session, it) }

    /** Works all of them out as they change, until cancelled. */
    suspend fun keepWarm(login: SessionState.LoggedIn) {
        coroutineScope {
            listOf<Flow<Any?>>(home(login), recent(login), picker(login)).forEach { launch { it.collect {} } }
        }
    }
}

/** The rows for the filter field's [query] and [sort]. */
fun RecentBase.rows(query: String, sort: RecentSort) =
    RecentUiState(realm, realm.recentRows(conversations, filters, query, sort), filters, conversations.isNotEmpty())
