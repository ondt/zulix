package dev.ondt.zulix.data

import android.util.Log
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The sessions of the accounts in use. An account has one while something needs it, whether that's a
 * screen, a bubble or a reply from a notification, never two: they'd write to the same files.
 * Messages and files on their way need it too, so they still arrive after you open another account.
 *
 * Only an account that's on screen is connected, which means that the server tells it what's new.
 */
class LiveSessions(
    private val accounts: AccountStore,
    private val scope: CoroutineScope,
    private val files: Files,
    /** Whether the app is on screen, whichever account it shows. */
    private val isAppVisible: Flow<Boolean>,
    /** The server refused the login: ends it, or changes it to one that works. Throws if that can't be told now. */
    private val onRefused: suspend (Account, ZulipException) -> Unit = { account, refusal -> accounts.end(account, Ending.of(refusal)) },
) {
    /** What an account has on the phone. */
    interface Files {
        /** Deletes what isn't of [keep], left from when the app was stopped. Before anything opens. */
        suspend fun deleteAllExcept(keep: List<Account>)

        /** Starts a session from what's saved of [account]. [isVisible] says whether it's on screen. */
        suspend fun open(account: Account, generation: Int, isVisible: Flow<Boolean>): SessionState.LoggedIn

        /** Ends the session, and returns once nothing writes any more. */
        suspend fun close(login: SessionState.LoggedIn)

        /** Before [open], when the account is to start over with what the server has. */
        suspend fun reset(account: Account)

        /** After [close], when the login is over. If you [loggedOut] yourself, nothing of the account may stay. */
        suspend fun delete(account: AccountKey, loggedOut: Boolean)

        /** Before connecting again. */
        suspend fun onScreen()
    }

    private val tidied = scope.launch {
        val keep = accounts.all().filterNot { it.hasEnded }
        try {
            files.deleteAllExcept(keep)
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't delete what earlier accounts left", e) // the next start tries again
        }
        for (key in accounts.leaving()) deleteFiles(key, loggedOut = true)
    }

    private val slots = ConcurrentHashMap<AccountKey, Slot>()

    private fun slot(key: AccountKey) = slots.computeIfAbsent(key, ::Slot)

    @OptIn(ExperimentalCoroutinesApi::class)
    private inner class Slot(private val key: AccountKey) {
        /** Has it while there's a session, or its files are being deleted. */
        val turn = Mutex()

        /** Counts the times the account started over. */
        val generation = MutableStateFlow(0)
        val isReset = AtomicBoolean()

        /** How many screens show it. */
        val shown = MutableStateFlow(0)

        val isVisible = combine(isAppVisible, shown) { app, shown -> app && shown > 0 }.distinctUntilChanged()

        /** Whether to be connected. For a little after leaving the app too, so that switching apps briefly doesn't connect again. */
        private val isOnScreen = combine(isVisible, isAppVisible, ::Pair).distinctUntilChanged()
            .transformLatest { (isVisible, isAppVisible) ->
                // The app shows a moment before it says which account.
                if (!isVisible) delay(if (isAppVisible) MOMENT else LINGER)
                emit(isVisible)
            }
            .distinctUntilChanged()

        val state: StateFlow<SessionState> = combine(
            // What's known of pushes changes often. Only a different login needs a new session.
            accounts.all.map { all -> all.find { it.key == key } }.distinctUntilChangedBy { it?.credentials to it?.hasEnded },
            generation,
            ::Pair,
        ).transformLatest { (account, generation) ->
            tidied.join()
            turn.withLock {
                if (account == null || account.hasEnded) {
                    emit(SessionState.LoggedOut(account))
                    return@withLock
                }
                if (isReset.getAndSet(false)) files.reset(account)
                val login = files.open(account, generation, isVisible)
                try {
                    login.scope.launch { stayWhileBusy(login) }
                    login.scope.launch { connect(login) }
                    emit(login)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { files.close(login) }
                }
            }
        }.stateIn(scope, SharingStarted.WhileSubscribed(MOMENT.inWholeMilliseconds, replayExpirationMillis = 0), SessionState.Loading)

        private suspend fun stayWhileBusy(login: SessionState.LoggedIn) = combine(
            login.session.outgoing,
            login.drafts.uploads.underWay,
            login.session.edits.all,
            login.session.isTellingTyping,
        ) { messages, files, edits, isTellingTyping ->
            isTellingTyping || files > 0 || messages.any { it.sentId == null && it.error == null } ||
                edits.any { it.isSaving && !it.isSaved }
        }.distinctUntilChanged().collectLatest { isBusy -> if (isBusy) state.collect {} }

        private suspend fun connect(login: SessionState.LoggedIn) = isOnScreen.collectLatest { isOnScreen ->
            if (!isOnScreen) return@collectLatest
            files.onScreen()
            var pause = MOMENT
            while (true) {
                try {
                    login.session.run()
                } catch (e: ZulipException) { // only thrown when the login no longer works
                    if (isSettled(login.account, e)) return@collectLatest
                }
                delay(pause)
                pause = (pause * 2).coerceAtMost(LONGEST_PAUSE)
            }
        }

        /** False if the server couldn't be asked what became of the login. */
        private suspend fun isSettled(account: Account, refusal: ZulipException) = try {
            onRefused(account, refusal)
            true
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't ask about a refused login: ${e::class.simpleName}")
            false
        } catch (e: ZulipException) {
            Log.w(TAG, "Couldn't ask about a refused login: ${e.httpStatus}")
            false
        }
    }

    init {
        scope.launch {
            var before = emptyMap<AccountKey, Boolean>()
            accounts.all.collect { all ->
                val now = all.associate { it.key to it.hasEnded }
                for ((key, hadEnded) in before) if (now[key] != false && now[key] != hadEnded) delete(key)
                before = now
            }
        }
    }

    init {
        scope.launch {
            var before: AccountKey? = null
            accounts.open.map { it?.key }.distinctUntilChanged().collect { key ->
                before?.let { keepNews(it) }
                before = key
            }
        }
    }

    /** What's unread as another account opens is news from then on. The session goes only once the other one has its own. */
    private suspend fun keepNews(key: AccountKey) {
        val login = now(key) as? SessionState.LoggedIn ?: return
        val unreads = login.session.state.value?.unreads ?: return
        val direct = unreads.byConversation.filterKeys { it is Conversation.Direct }.values.flatten()
        val unread = (unreads.mentions + direct).sortedDescending().take(MOST_NEWS)
        val newest = login.session.store.newest.value?.values?.maxOfOrNull { it.id } ?: 0
        // Pushes can be ahead of a session that wasn't connected.
        accounts.updateNews(login.account) { pushed -> pushed.filterTo(HashSet()) { it > newest } + unread }
    }

    private suspend fun delete(key: AccountKey) = slot(key).turn.withLock {
        // You may have logged in again meanwhile.
        val account = accounts.all().find { it.key == key }
        if (account != null && !account.hasEnded) return@withLock
        deleteFiles(key, loggedOut = account == null)
    }

    private suspend fun deleteFiles(key: AccountKey, loggedOut: Boolean) {
        try {
            files.delete(key, loggedOut)
            if (loggedOut) accounts.hasLeft(key)
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't delete everything of an account", e) // the next start tries again, if you logged out
        }
    }

    /** The account stays in use while this is collected. [SessionState.LoggedOut] if there's no login for it, never another account. */
    fun state(key: AccountKey): Flow<SessionState> = slot(key).state.map { it.unlessClosing() }.distinctUntilChanged()

    /** The latest [state], without waiting for one. */
    fun now(key: AccountKey): SessionState = slot(key).state.value.unlessClosing()

    /** A session that's just closing is followed by a new one. Screens made with it would stay as they are, and lose what you send. */
    private fun SessionState.unlessClosing() = if (this is SessionState.LoggedIn && !scope.isActive) SessionState.Loading else this

    /**
     * Of the open account, whichever it is, which stays in use while this is collected. So does the one before it until the new
     * one has a session: it's on screen until then, and what you write there must not be lost.
     */
    val open: Flow<SessionState> = channelFlow {
        var onScreen: Job? = null
        accounts.open.map { it?.key }.distinctUntilChanged().collectLatest { key ->
            val staying = this@channelFlow.launch { if (key != null) state(key).collect {} }
            try {
                (if (key == null) flowOf(SessionState.LoggedOut()) else state(key)).collect { state ->
                    send(state)
                    if (state == SessionState.Loading || onScreen === staying) return@collect
                    onScreen?.cancel()
                    onScreen = staying
                }
                awaitCancellation()
            } finally {
                if (onScreen !== staying) staying.cancel()
            }
        }
    }

    /** Has the account be the open one. False if it isn't logged in: then what's open stays. */
    suspend fun open(key: AccountKey): Boolean {
        if (accounts.loggedIn(key) == null) return false
        accounts.open(key)
        return true
    }

    /**
     * Logs out of this account, whichever is open. That's done at once, which [onLoggedOut] hears, and [tellServer] runs
     * after it, with the login that the server still takes.
     */
    suspend fun logOut(key: AccountKey, onLoggedOut: () -> Unit = {}, tellServer: suspend (Account) -> Unit) {
        val account = accounts.all().find { it.key == key } ?: return
        val queues = withTimeoutOrNull(5.seconds) { use(key) { it.session to it.session.closeQueues() } }
        accounts.remove(key)
        onLoggedOut()
        tellServer(account)
        // Otherwise the server drops them after a day.
        queues?.let { (session, ids) -> withTimeoutOrNull(5.seconds) { session.deleteQueues(ids) } }
    }

    /** Waits until [shown], the state on screen, is that of the account. False if it's logged out or another one is opened meanwhile. */
    suspend fun awaitOpen(key: AccountKey, shown: Flow<SessionState>): Boolean =
        combine(shown, accounts.all, accounts.open) { state, all, open ->
            when {
                open?.key != key || all.none { it.key == key && !it.hasEnded } -> false
                (state as? SessionState.LoggedIn)?.account?.key == key -> true
                else -> null
            }
        }.filterNotNull().first()

    /** Runs [block] with the session of the account, which starts just for this if need be. Null without a login. */
    suspend fun <T> use(key: AccountKey, block: suspend (SessionState.LoggedIn) -> T): T? = coroutineScope {
        val state = state(key)
        val staying = launch { state.collect {} }
        try {
            (state.first { it != SessionState.Loading } as? SessionState.LoggedIn)?.let { block(it) }
        } finally {
            staying.cancel()
        }
    }

    /**
     * Marks messages of the account read that you saw outside the app. Returns once the server has it;
     * if it can't be told now, the next start of the session tells it.
     */
    suspend fun markReadOutside(account: AccountKey, messageIds: Collection<Long>) {
        use(account) { it.session.markReadOutside(messageIds) }
    }

    /** Says that a screen shows the account, until cancelled. */
    suspend fun show(key: AccountKey): Nothing {
        val shown = slot(key).shown
        shown.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            // Turning the phone takes the screen away for a moment. Android's own word that the app is gone waits this long too.
            scope.launch {
                delay(700.milliseconds)
                shown.update { it - 1 }
            }
        }
    }

    /** Has the account start over with what the server has. */
    fun reset(key: AccountKey) {
        val slot = slot(key)
        slot.isReset.set(true)
        slot.generation.update { it + 1 }
    }

    private companion object {
        val MOMENT = 1.seconds
        const val TAG = "LiveSessions"
        val LINGER = 20.seconds

        /** Between two tries to find out about a refused login. */
        val LONGEST_PAUSE = 60.seconds

        /** They only tell whether there's anything. */
        const val MOST_NEWS = 500
    }
}
