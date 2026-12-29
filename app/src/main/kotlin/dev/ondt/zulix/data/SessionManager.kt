package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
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
import dev.ondt.zulix.push.ShareTargets
import dev.ondt.zulix.ui.feed.LeftUnread
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.feed.ReactionRow
import dev.ondt.zulix.ui.feed.SentNotes
import dev.ondt.zulix.ui.theme.ThemeChoices
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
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
        val leftUnread = LeftUnread()

        /** What screens belong to: another login, or one that starts over, gets new ones. */
        val key get() = account.credentials to generation

        /** The same as [key], for the state Android keeps of the screens. It doesn't tell the login. */
        val screensKey = AccountKey("${account.realmUrl} ${account.apiKey} $generation", account.userId).id
    }
}

/** The open account, and the sessions of all those in use, see [LiveSessions]. */
@Singleton
class SessionManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountStore,
    private val httpClient: HttpClient,
    private val pushRegistrar: Lazy<PushRegistrar>,
    private val draftStores: DraftStores,
    private val recentSearches: RecentSearches,
    private val stripCopies: StripCopies,
    private val accountChoices: AccountChoices,
    private val emojiPreloader: EmojiPreloader,
    private val emojiPicks: EmojiPickStore,
    private val markReads: MarkReadStore,
    private val messageMenu: MessageMenu,
    private val themes: ThemeChoices,
    private val databases: MessageDatabases,
    private val savedAccounts: SavedAccounts,
    private val userInput: UserInput,
    private val connectivity: AndroidConnectivity,
    private val channelLooks: ChannelLooks,
    private val peopleNames: PeopleNames,
    private val notifications: MessageNotifications,
    private val shareTargets: ShareTargets,
    private val okHttpClient: OkHttpClient,
    private val debugLogs: DebugLogs,
    private val connectionLog: ConnectionLog,
    private val startLog: StartLog,
    private val simulation: NetworkSimulation,
    private val debugOptions: DebugOptions,
    private val audio: Lazy<AudioPlayback>,
    @AppScope private val appScope: CoroutineScope,
) {
    val sessions = LiveSessions(accounts, appScope, Files(), isVisible()) { account, refusal ->
        accounts.onRefused(account, refusal, httpClient)
    }

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)

    /** The open account. */
    val state: StateFlow<SessionState> = _state

    init {
        appScope.launch {
            sessions.open.collect { state ->
                when (state) {
                    // What's on screen stays until there's something to replace it.
                    SessionState.Loading -> Unit

                    // While another account is logged in, it opens in a moment.
                    is SessionState.LoggedOut -> if (state.ended != null || accounts.open() == null) show(state)

                    is SessionState.LoggedIn -> show(state)
                }
            }
        }
        appScope.launch {
            accounts.all.map { all -> all.any { !it.hasEnded } }.distinctUntilChanged().collect { isAnyLoggedIn ->
                if (isAnyLoggedIn) return@collect
                debugLogs.clear()
            }
        }
    }

    private suspend fun show(state: SessionState) {
        if (state is SessionState.LoggedOut) {
            StartTimes.current.value = null // it would count the time you take to log in
            debugOptions.endSimulation() // or logging in again could fail, with no way to the debug page
        }
        val before = (_state.value as? SessionState.LoggedIn)?.account?.key
        _state.value = state
        // The controls of what plays are in that account's messages.
        if (before != null && before != (state as? SessionState.LoggedIn)?.account?.key) {
            appScope.launch(Dispatchers.Main) { audio.get().stop() }
        }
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
            if (loggedOut) {
                draftStores.delete(account)
                FileDownloads.deleteShared(context, onlyOld = false)
                accountChoices.delete(account)
            }
        }

        override suspend fun open(account: Account, generation: Int, isVisible: Flow<Boolean>): SessionState.LoggedIn {
            CrashRecorder.keepOut(accounts.all())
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
                scope.launch(Dispatchers.IO) { notifications.onTopicMoved(account, move, session.state.value) }
            },
            onSent = drafts::onSent,
            savedParts = savedAccounts.open(account),
            onConnection = {
                connectionLog.add(it)
                StartTimes.on(it)
            },
            // Changes with every installation, also of another build of the same version.
            build = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString(),
        )
        val reactions = ReactionRow(messageMenu, session, account.key)
        coroutineScope {
            launch { markReads.restore(session, account) }
            // Under the splash screen, so that the first frame shows it. A phone that takes
            // longer goes on without, and shows it once it's read.
            launch { withTimeoutOrNull(SAVED_PATIENCE) { session.openSaved() } }
        }
        drafts.resumeEdits(session)
        val login = SessionState.LoggedIn(account, session, drafts, reactions, scope, generation)
        scope.launch { drafts.keep(session) }
        scope.launch { markReads.keep(session, account) }
        scope.launch { emojiPicks.keep(session, account) }
        scope.launch { reactions.follow() }
        scope.launch {
            session.state.mapNotNull { it?.realmName }.distinctUntilChanged().collect {
                accounts.setRealmName(account, it)
            }
        }
        scope.launch {
            // The server takes only the current address. What was saved can still have an earlier one, so only a change counts.
            var before: String? = null
            session.state.mapNotNull { state -> state?.users?.get(account.userId)?.deliveryEmail }.distinctUntilChanged().collect { now ->
                if (before == account.email && now.isNotEmpty()) accounts.setEmail(account, now)
                before = now
            }
        }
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
        val account = login.account
        launch { emojiPreloader.run(session, account.realmUrl, isVisible, login.reactions.now) }
        launch { themes.keep(session) }
        launch { channelLooks.keep(account.key, session) }
        launch { peopleNames.keep(account.key, session) { notifications.renameShortcuts(account.key) } }
        launch(Dispatchers.IO) { notifications.refreshShortcuts(session, account, isVisible) }
        launch(Dispatchers.IO) { notifications.followPeople(session, account, isVisible) }
        launch { shareTargets.keep(session, account, isVisible) }
        launch {
            // The server's first answer has them, so nothing of this holds up the start.
            val known = session.state
                .mapNotNull { state -> state?.devices?.let { it to state.accountRules.hasPushes } }
                .distinctUntilChanged()
            combine(isVisible, known) { isVisible, known -> known.takeIf { isVisible } }.filterNotNull()
                .collectLatest { (devices, hasPushes) -> pushRegistrar.get().check(account.key, devices, hasPushes) }
        }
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

    private fun isVisible(): Flow<Boolean> = AppLifecycle.state
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged()

    /** Says that a screen shows the open account, whichever it is, until cancelled. */
    suspend fun showOpen() = accounts.open.map { it?.key }.distinctUntilChanged().collectLatest { if (it != null) sessions.show(it) }

    /** Opens the account, and returns once [state] is it. False if it isn't logged in: then what's open stays. */
    suspend fun open(key: AccountKey): Boolean = sessions.open(key) && sessions.awaitOpen(key, state)

    suspend fun logIn(account: Account) {
        accounts.add(account)
        pushRegistrar.get().requestRegistration(account.key)
    }

    /** Has the server send a link to the new address, which is yours once you open it. That can be long after this, and on another device. */
    suspend fun changeEmail(login: SessionState.LoggedIn, email: String) {
        // First, as the server can have it even if its answer gets lost.
        accounts.addRequestedEmail(login.account, email)
        login.session.api.changeEmail(email)
    }

    /**
     * Has the server make a new API key. This phone stays logged in with it, but its screens start over, as after a login. The
     * other phones and tools are logged out.
     */
    suspend fun renewApiKey(login: SessionState.LoggedIn) {
        val account = login.account
        // The screen that asks for it ends with the old key.
        appScope.async {
            accounts.renewApiKey(account) { login.session.api.regenerateApiKey() }
            pushRegistrar.get().requestRegistration(account.key)
        }.await()
    }

    /**
     * Deletes the saved messages and the account's saved state, and loads both again as after a
     * login, with the same login and its push registration. Drafts and settings stay, as do changes
     * the server hasn't heard of yet. A message on its way stays as a draft, see [DraftStore].
     */
    suspend fun resetSavedData(login: SessionState.LoggedIn) = withContext(NonCancellable) {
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
     * Logs out of the account, here even if the server can't be reached, or forgets it if the login is over already. Which one is
     * open can change while you confirm it. [onLoggedOut] runs once it's done here, before the server is told.
     */
    suspend fun logOut(key: AccountKey, onLoggedOut: () -> Unit) {
        debugOptions.endSimulation() // so that the server hears of it
        withContext(NonCancellable) {
            sessions.logOut(key, onLoggedOut) { account ->
                recentSearches.clear(account)
                stripCopies.forget(key)
                withTimeoutOrNull(10.seconds) { pushRegistrar.get().unregister(account) }
            }
        }
    }

    private companion object {
        const val TAG = "SessionManager"

        /** How long reading what the last run saved may hold up the first screen. */
        val SAVED_PATIENCE = 3.seconds
    }
}
