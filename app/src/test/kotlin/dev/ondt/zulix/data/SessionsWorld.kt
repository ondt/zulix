package dev.ondt.zulix.data

import android.content.Context
import android.content.ContextWrapper
import dev.ondt.zulix.core.FakeServer
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.clientFor
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.feed.ReactionRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** The sessions of [accounts], each with a server of its own to talk to. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionsWorld internal constructor(
    private val test: TestScope,
    folder: File,
    private val saved: MemoryStore<StoredState>,
    private val savedDrafts: MemoryStore<StoredDrafts> = MemoryStore(StoredDrafts()),
    oldMenu: MessageMenu? = null,
) {
    constructor(test: TestScope, folder: File, vararg accounts: Account) : this(test, folder, savedState(*accounts))

    val dispatcher = StandardTestDispatcher(test.testScheduler)
    val servers = TwoAccounts.all.associateWith { FakeServer(dispatcher, test.testScheduler.timeSource, it.credentials) }
    val store = AccountStore(saved)

    /** Takes this long to open, as on a slow phone. */
    var slow: Account? = null

    /** Closing a session waits for this, as for a write under way. */
    var closing: CompletableDeferred<Unit>? = null
    val isAppVisible = MutableStateFlow(true)
    val opened = ArrayList<SessionState.LoggedIn>()
    val events = ArrayList<String>()
    private val context: Context = object : ContextWrapper(null) {
        override fun getFilesDir(): File = folder
        override fun getApplicationContext(): Context = this
    }
    private val menu = oldMenu ?: MessageMenu(ChoiceStores(context, test.backgroundScope))
    val drafts = DraftStores(savedDrafts, context, test.backgroundScope, isAppVisible, dispatcher)

    val files = object : LiveSessions.Files {
        override suspend fun deleteAllExcept(keep: List<Account>) = Unit
        override suspend fun open(account: Account, generation: Int, isVisible: Flow<Boolean>): SessionState.LoggedIn {
            if (account.key == slow?.key) delay(SLOW)
            events += "open ${account.apiKey}"
            val scope = CoroutineScope(SupervisorJob(test.backgroundScope.coroutineContext.job) + dispatcher)
            val api = ZulipApi(clientFor(dispatcher, servers.getValue(TwoAccounts.all.first { it.key == account.key })), account.credentials)
            val session = ZulipSession(api, scope, dispatcher, now = { test.testScheduler.currentTime })
            val store = drafts.open(account.key, api)
            store.resumeEdits(session)
            scope.launch { store.keep(session) }
            return SessionState.LoggedIn(account, session, store, ReactionRow(menu, session, account.key), scope, generation).also { opened += it }
        }

        override suspend fun close(login: SessionState.LoggedIn) {
            login.scope.coroutineContext.job.cancelAndJoin()
            closing?.await()
            login.drafts.close()
            events += "close ${login.account.apiKey}"
        }

        override suspend fun reset(account: Account) {
            events += "reset ${account.apiKey}"
        }

        override suspend fun delete(account: AccountKey, loggedOut: Boolean) {
            events += "delete ${account.realmUrl} ${account.userId} $loggedOut"
            if (loggedOut) drafts.delete(account)
        }

        override suspend fun onScreen() = Unit
    }

    /** What starts after the app ended at once, right after [change] was saved: with the same files, and nothing done about the change yet. */
    suspend fun restartedAfter(folder: File, change: suspend (AccountStore) -> Unit): SessionsWorld {
        val copy = MemoryStore(saved.data.value)
        change(AccountStore(copy))
        return SessionsWorld(test, folder, copy, MemoryStore(savedDrafts.data.value), menu)
    }

    val sessions = LiveSessions(store, test.backgroundScope, files, isAppVisible)

    fun show(account: Account): Job = test.backgroundScope.launch {
        launch { sessions.state(account.key).collect {} }
        sessions.show(account.key)
    }

    fun connections(account: Account) = servers.getValue(account).requests.count { it.first == "POST register" }
    fun requests(account: Account) = servers.getValue(account).requests.map { it.first }

    /** Whether the server has someone waiting for news. */
    fun isConnected(account: Account) = servers.getValue(account).listening > 0

    companion object {
        val SLOW = 3.seconds
    }
}
