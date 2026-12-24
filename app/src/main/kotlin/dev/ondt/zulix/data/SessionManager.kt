package dev.ondt.zulix.data

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.Lazy
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.MessageDb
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
import dev.ondt.zulix.ui.feed.ReactionRow
import dev.ondt.zulix.ui.feed.SentNotes
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

sealed interface SessionState {
    data object Loading : SessionState

    /** [ended] is the open account, if the server ended its login. */
    data class LoggedOut(val ended: Account? = null) : SessionState

    /** [generation] goes up when the same login starts over, see [SessionManager.resetSavedData]. */
    class LoggedIn(
        val account: Account,
        val session: ZulipSession,
        val drafts: DraftStore,
        val reactions: ReactionRow,
        /** Ends with the login, or when nothing uses it any more. */
        val scope: CoroutineScope,
        val generation: Int = 0,
    ) : SessionState {
        val sentNotes = SentNotes()

        /** What screens belong to: another login, or one that starts over, gets new ones. */
        val key get() = account.credentials to generation
    }
}

/** The open account, and the sessions of all those in use, see [LiveSessions]. */
@Singleton
class SessionManager @Inject constructor(
    private val accounts: AccountStore,
    private val httpClient: HttpClient,
    private val pushRegistrar: Lazy<PushRegistrar>,
    private val draftStores: DraftStores,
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
    private val sessions = LiveSessions(accounts, appScope, Files(), isVisible())

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)

    /** The open account. */
    val state: StateFlow<SessionState> = _state

    init {
        appScope.launch {
            accounts.open.map { it?.key }.distinctUntilChanged().collectLatest { key ->
                if (key == null) return@collectLatest show(SessionState.LoggedOut())
                sessions.state(key).collect { state ->
                    when (state) {
                        // What's on screen stays until there's something to replace it.
                        SessionState.Loading -> Unit

                        // Without an account, another one opens in a moment.
                        is SessionState.LoggedOut -> if (state.ended != null) show(state)

                        is SessionState.LoggedIn -> show(state)
                    }
                }
            }
        }
        appScope.launch {
            accounts.all.map { all -> all.any { !it.hasEnded } }.distinctUntilChanged().collect { isAnyLoggedIn ->
                if (isAnyLoggedIn) return@collect
                notifications.forgetAccount()
                debugLogs.clear()
            }
        }
    }

    private suspend fun show(state: SessionState) {
        if (state is SessionState.LoggedOut) {
            StartTimes.current.value = null // it would count the time you take to log in
            debugOptions.endSimulation() // or logging in again could fail, with no way to the debug page
        }
        _state.value = state
    }

    private inner class Files : LiveSessions.Files {
        override suspend fun deleteAllExcept(keep: List<Account>) = withContext(Dispatchers.IO) {
            databases.deleteAllExcept(keep)
            savedAccounts.deleteAllExcept(keep)
        }

        override suspend fun reset(account: Account) = withContext(Dispatchers.IO) {
            databases.delete(account.key)
            savedAccounts.deleteState(account)
        }

        override suspend fun delete(account: AccountKey, loggedOut: Boolean) {
            withContext(Dispatchers.IO) {
                databases.delete(account)
                savedAccounts.delete(account)
            }
            if (loggedOut) draftStores.delete(account)
        }

        override suspend fun open(account: Account, generation: Int, isVisible: Flow<Boolean>): SessionState.LoggedIn {
            CrashRecorder.secrets = accounts.all().flatMap { listOfNotNull(it.apiKey, it.email, it.push?.key) }.filter { it.isNotEmpty() }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val messageDb = databases.open(account)
            scope.coroutineContext.job.invokeOnCompletion { messageDb.close() }
            try {
                return open(account, generation, isVisible, scope, messageDb)
            } catch (e: Exception) {
                withContext(NonCancellable) { scope.coroutineContext.job.cancelAndJoin() }
                throw e
            }
        }

        /** A write under way finishes first. */
        override suspend fun close(login: SessionState.LoggedIn) {
            login.scope.coroutineContext.job.cancelAndJoin()
            login.drafts.close()
        }

        override suspend fun onScreen() = dropIdleConnections()
    }

    private suspend fun open(
        account: Account,
        generation: Int,
        isVisible: Flow<Boolean>,
        scope: CoroutineScope,
        messageDb: MessageDb,
    ): SessionState.LoggedIn {
        val api = ZulipApi(httpClient, account.credentials)
        val drafts = draftStores.open(account.key, api)
        lateinit var session: ZulipSession
        session = ZulipSession(
            api,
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
                scope.launch(Dispatchers.IO) { notifications.onTopicMoved(move, session.state.value) }
            },
            onSent = drafts::onSent,
            savedParts = savedAccounts.open(account),
            onConnection = {
                connectionLog.add(it)
                StartTimes.on(it)
            },
        )
        val reactions = ReactionRow(messageMenu, session, account.key, appScope)
        coroutineScope {
            launch { markReads.restore(session, account) }
            // Under the splash screen, so that the first frame shows it. A phone that takes
            // longer goes on without, and shows it once it's read.
            launch { withTimeoutOrNull(SAVED_PATIENCE) { session.openSaved() } }
        }
        val login = SessionState.LoggedIn(account, session, drafts, reactions, scope, generation)
        scope.launch { drafts.keep(session) }
        scope.launch { markReads.keep(session, account) }
        scope.launch { emojiPicks.keep(session, account) }
        scope.launch { reactions.follow() }
        scope.launch { session.reportPresence(isVisible, userInput.happened) }
        scope.launch {
            // Another account can be in use too, but what follows is there once.
            accounts.open.map { it?.key == account.key }.distinctUntilChanged().collectLatest { isOpen ->
                if (isOpen) coroutineScope { whileOpen(login, isVisible) }
            }
        }
        scope.launch {
            // The server is there again, so nothing waits out its pause first.
            simulation.modes.drop(1).collect { if (!it.isCutOff) session.reconnectNow() }
        }
        scope.launch {
            // From here on, Android may end the app at any time.
            isVisible.drop(1).collect { isVisible -> if (!isVisible) session.saveState() }
        }
        scope.launch {
            // Back on screen while still connected, as leaving the app doesn't end that at once: a connection
            // that's down is tried again at once, rather than after its wait.
            isVisible.drop(1).collect { isVisible ->
                if (isVisible) {
                    dropIdleConnections()
                    session.reconnectNow()
                }
            }
        }
        return login
    }

    private fun CoroutineScope.whileOpen(login: SessionState.LoggedIn, isVisible: Flow<Boolean>) {
        val session = login.session
        notifications.owner = ShortcutOwner(login.account)
        launch { emojiPreloader.run(session, login.account.realmUrl, isVisible, login.reactions.now) }
        launch { channelLooks.keep(session) }
        launch { peopleNames.keep(session, onChange = notifications::renameShortcuts) }
        launch(Dispatchers.IO) { notifications.refreshShortcuts(session, login.account) }
        launch {
            debugLogs.whileOn {
                launch {
                    isVisible.dropWhile { !it }.collect {
                        connectionLog.addVisible(it)
                        if (it) debugOptions.onStartSeen() else StartTimes.left()
                    }
                }
                launch { connectivity.kind.collect(connectionLog::add) }
                launch { simulation.modes.dropWhile { it == Simulation.NORMAL }.collect(connectionLog::add) }
            }
        }
        launch { startLog.keep() }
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

    private fun isVisible(): Flow<Boolean> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged()

    /** See [LiveSessions.use]. */
    suspend fun <T> use(account: AccountKey, block: suspend (SessionState.LoggedIn) -> T): T? = sessions.use(account, block)

    /** Says that a screen shows the open account, whichever it is, until cancelled. */
    suspend fun showOpen() = accounts.open.map { it?.key }.distinctUntilChanged().collectLatest { if (it != null) sessions.show(it) }

    suspend fun logIn(account: Account) {
        accounts.add(account)
        pushRegistrar.get().requestRegistration(account.key)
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
        sessions.reset(login.account.key)
        // Nothing waits for these. Without an answer, the server drops them after a while.
        appScope.launch { withTimeoutOrNull(10.seconds) { login.session.deleteQueues(queueIds) } }
    }

    /**
     * Marks messages of [account] read that you saw outside the app. Returns once the server has it;
     * if it can't be told now, the next start tells it.
     */
    suspend fun markReadOutside(account: AccountKey, messageIds: Collection<Long>) {
        sessions.use(account) { it.session.markReadOutside(messageIds) }
    }

    /** Logs out here even if the server can't be reached. */
    suspend fun logOut() {
        val account = accounts.open() ?: return
        debugOptions.endSimulation() // so that the server hears of it
        withContext(NonCancellable) {
            withTimeoutOrNull(10.seconds) { pushRegistrar.get().unregister(account) }
            // While the login still works. Otherwise the server drops them after a day.
            withTimeoutOrNull(5.seconds) { sessions.use(account.key) { it.session.closeQueues() } }
            recentSearches.clear(account)
            accounts.remove(account.key)
        }
    }

    private companion object {
        const val TAG = "SessionManager"

        /** How long reading what the last run saved may hold up the first screen. */
        val SAVED_PATIENCE = 3.seconds
    }
}
