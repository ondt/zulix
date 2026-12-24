package dev.ondt.zulix.data

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.Lazy
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.debug.ConnectionLog
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.data.debug.StartLog
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.push.ChannelLooks
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.PeopleNames
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.feed.MessageMenu
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

sealed interface SessionState {
    data object Loading : SessionState
    data class LoggedOut(val wasRevoked: Boolean = false) : SessionState

    /** [generation] goes up when the same login starts over, see [SessionManager.resetSavedData]. */
    data class LoggedIn(val account: Account, val session: ZulipSession, val generation: Int = 0) : SessionState {
        /** What screens belong to: another login, or one that starts over, gets new ones. */
        val key get() = account.credentials to generation
    }
}

/** Owns the one live [ZulipSession], and keeps it connected while the app is on screen. */
@Singleton
class SessionManager @Inject constructor(
    private val accounts: AccountStore,
    private val httpClient: HttpClient,
    private val pushRegistrar: Lazy<PushRegistrar>,
    private val drafts: DraftStore,
    private val recentSearches: RecentSearches,
    private val emojiPreloader: EmojiPreloader,
    private val emojiPicks: EmojiPickStore,
    private val markReads: MarkReadStore,
    private val messageMenu: MessageMenu,
    private val databases: MessageDatabases,
    private val savedAccounts: SavedAccounts,
    private val userInput: UserInput,
    private val connectivity: AndroidConnectivity,
    private val channelLooks: ChannelLooks,
    private val peopleNames: PeopleNames,
    private val notifications: MessageNotifications,
    private val okHttpClient: OkHttpClient,
    private val debugLogs: DebugLogs,
    private val connectionLog: ConnectionLog,
    private val startLog: StartLog,
    private val simulation: NetworkSimulation,
    private val debugOptions: DebugOptions,
    @AppScope private val appScope: CoroutineScope,
) {
    private var wasRevoked = false

    @Volatile private var latestLogin: SessionState.LoggedIn? = null

    /** Counts the times the saved data was reset, each of which ends the session and starts another. */
    private val generation = MutableStateFlow(0)

    /** A reset asked for, for the next session to do before it opens anything. */
    private val reset = AtomicReference<Account?>(null)

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state

    init {
        appScope.launch {
            // Push details change often. Only a different login needs a new session.
            val logins = accounts.account.distinctUntilChangedBy { it?.credentials }
            combine(logins, generation, ::Pair).collectLatest { (account, generation) ->
                // Logged out, removed or replaced: that account's messages and state go.
                withContext(Dispatchers.IO) {
                    databases.deleteAllExcept(account)
                    savedAccounts.deleteAllExcept(account)
                }
                // The session before has closed everything by now.
                val reset = reset.getAndSet(null)?.takeIf { it.credentials == account?.credentials }
                if (reset != null) {
                    withContext(Dispatchers.IO) {
                        databases.delete(reset)
                        savedAccounts.deleteState(reset)
                    }
                }
                if (account == null) {
                    notifications.forgetAccount()
                    debugLogs.clear()
                    StartTimes.current.value = null // it would count the time you take to log in
                    debugOptions.endSimulation() // or logging in again could fail, with no way to the debug page
                    _state.value = SessionState.LoggedOut(wasRevoked)
                    return@collectLatest
                }
                notifications.owner = ShortcutOwner(account)
                CrashRecorder.secrets = listOfNotNull(account.apiKey, account.email, account.push?.key)
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val messageDb = databases.open(account)
                val session = ZulipSession(
                    ZulipApi(httpClient, account.credentials),
                    scope,
                    onUnparseableEvent = { Log.w(TAG, "Couldn't read a '${it.type}' event", it.error) },
                    messageDb = messageDb,
                    storeDispatcher = Dispatchers.IO,
                    onHistoryError = { Log.w(TAG, "The saved history failed", it) },
                    connectivity = connectivity,
                    debugLog = {
                        Log.d(TAG, it)
                        CrashRecorder.log.add(it)
                    },
                    onTopicMoved = { move ->
                        drafts.onTopicMoved(move)
                        scope.launch(Dispatchers.IO) { notifications.onTopicMoved(move, latestLogin?.session?.state?.value) }
                    },
                    onSent = drafts::onSent,
                    savedParts = savedAccounts.open(account),
                    onConnection = {
                        connectionLog.add(it)
                        StartTimes.on(it)
                    },
                )
                coroutineScope {
                    launch { drafts.load(account, session.api) }
                    launch { markReads.restore(session, account) }
                    // Under the splash screen, so that the first frame shows it. A phone that takes
                    // longer goes on without, and shows it once it's read.
                    launch { withTimeoutOrNull(SAVED_PATIENCE) { session.openSaved() } }
                }
                _state.value = SessionState.LoggedIn(account, session, generation).also { latestLogin = it }
                scope.launch { drafts.keep(session) }
                scope.launch { markReads.keep(session, account) }
                scope.launch { emojiPreloader.run(session, account.realmUrl, isVisible(), messageMenu.quickReactions) }
                scope.launch { emojiPicks.keep(session, account) }
                scope.launch { messageMenu.follow(session, account) }
                scope.launch { channelLooks.keep(session) }
                scope.launch { peopleNames.keep(session, onChange = notifications::renameShortcuts) }
                scope.launch(Dispatchers.IO) { notifications.refreshShortcuts(session, account) }
                scope.launch { session.reportPresence(isVisible(), userInput.happened) }
                scope.launch {
                    debugLogs.whileOn {
                        launch {
                            isVisible().dropWhile { !it }.collect {
                                connectionLog.addVisible(it)
                                if (it) debugOptions.onStartSeen() else StartTimes.left()
                            }
                        }
                        launch { connectivity.kind.collect(connectionLog::add) }
                        launch { simulation.modes.dropWhile { it == Simulation.NORMAL }.collect(connectionLog::add) }
                    }
                }
                scope.launch { startLog.keep() }
                scope.launch {
                    // The server is there again, so nothing waits out its pause first.
                    simulation.modes.drop(1).collect { if (!it.isCutOff) session.reconnectNow() }
                }
                scope.launch {
                    // From here on, Android may end the app at any time.
                    isVisible().drop(1).collect { isVisible -> if (!isVisible) session.saveState() }
                }
                scope.launch {
                    // Back on screen while still connected, within LINGER: a connection that's
                    // down is tried again at once, rather than after its wait.
                    isVisible().drop(1).collect { isVisible ->
                        if (isVisible) {
                            dropIdleConnections()
                            session.reconnectNow()
                        }
                    }
                }
                try {
                    isOnScreen().collectLatest { isOnScreen ->
                        if (isOnScreen) {
                            dropIdleConnections()
                            run(account, session)
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        scope.coroutineContext[Job]?.cancelAndJoin() // a write under way finishes first
                        drafts.close()
                        withContext(Dispatchers.IO) { messageDb.close() }
                    }
                }
            }
        }
    }

    private suspend fun run(account: Account, session: ZulipSession) {
        try {
            session.run()
        } catch (e: ZulipException) { // only thrown when the login no longer works
            Log.w(TAG, "Logged out by the server: ${e.message}")
            wasRevoked = true
            accounts.account().let { if (it?.credentials == account.credentials) accounts.setAccount(null) }
        }
    }

    /**
     * Closes the connections kept open for later requests. While the app was away, the server
     * closes them after a minute (nginx's keepalive_timeout is 65 s), and a carrier's NAT
     * may forget them, but the phone may not have heard: Android blocks the network for apps
     * in the background, and OkHttp's five minutes of keep-alive don't count time asleep.
     * A request sent on one of them then fails, or waits for its timeout. A new connection
     * costs a handshake. Connections in use stay.
     */
    private suspend fun dropIdleConnections() = withContext(Dispatchers.IO) {
        val pool = okHttpClient.connectionPool
        val idle = pool.idleConnectionCount()
        pool.evictAll()
        if (idle > 0) Log.d(TAG, "Back on screen: closed $idle idle connections, ${pool.connectionCount()} in use stay")
    }

    /** True while the app is visible, without [isOnScreen]'s linger. */
    private fun isVisible(): Flow<Boolean> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged()

    /** True while visible, and for a little after, so switching apps briefly doesn't reconnect. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun isOnScreen(): Flow<Boolean> = isVisible()
        .transformLatest { isVisible ->
            if (!isVisible) delay(LINGER)
            emit(isVisible)
        }
        .distinctUntilChanged()

    /**
     * The login a screen belongs to. A logout can land between showing a screen
     * and creating its view model, so this still answers for a moment after one.
     */
    fun requireLogin(): SessionState.LoggedIn = checkNotNull(latestLogin) { "Not logged in" }

    suspend fun logIn(account: Account) {
        wasRevoked = false
        accounts.setAccount(account)
        pushRegistrar.get().requestRegistration()
    }

    /**
     * Deletes the saved messages and the account's saved state, and loads both again as after a
     * login, with the same login and its push registration. Drafts and settings stay, as do changes
     * the server hasn't heard of yet. A message on its way stays as a draft, see [DraftStore].
     */
    suspend fun resetSavedData() = withContext(NonCancellable) {
        val login = _state.value as? SessionState.LoggedIn ?: return@withContext
        val queueIds = try {
            login.session.retire()
        } catch (e: Exception) {
            // Damaged messages are a reason to reset, so they can't stop it.
            Log.w(TAG, "The saved messages can't be read", e)
            emptyList()
        }
        reset.set(login.account)
        generation.update { it + 1 }
        // Nothing waits for these. Without an answer, the server drops them after a while.
        appScope.launch { withTimeoutOrNull(10.seconds) { login.session.deleteQueues(queueIds) } }
    }

    /**
     * Marks messages of [account] read that you saw outside the app. Returns once the server has it;
     * if it can't be told now, the next start tells it.
     */
    suspend fun markReadOutside(account: Account, messageIds: Collection<Long>) {
        val login = state.first { it !is SessionState.Loading } as? SessionState.LoggedIn ?: return
        if (login.account.credentials == account.credentials) login.session.markReadOutside(messageIds)
    }

    /** Logs out here even if the server can't be reached. */
    suspend fun logOut() {
        val account = accounts.account() ?: return
        wasRevoked = false
        debugOptions.endSimulation() // so that the server hears of it
        withContext(NonCancellable) {
            withTimeoutOrNull(10.seconds) { pushRegistrar.get().unregister(account) }
            // While the login still works. Otherwise the server drops them after a day.
            latestLogin?.takeIf { it.account.credentials == account.credentials }?.let { login ->
                withTimeoutOrNull(5.seconds) { login.session.closeQueues() }
            }
            drafts.clear()
            recentSearches.clear(account)
            accounts.setAccount(null)
        }
    }

    private companion object {
        const val TAG = "SessionManager"
        val LINGER = 20.seconds

        /** How long reading what the last run saved may hold up the first screen. */
        val SAVED_PATIENCE = 3.seconds
    }
}
