package dev.ondt.zulix.data

import android.content.Context
import android.content.ContextWrapper
import dev.ondt.zulix.core.FakeServer
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.clientFor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import dev.ondt.zulix.ui.feed.MessageMenu
import dev.ondt.zulix.ui.feed.ReactionRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionsTest {
    @get:Rule val folder = TemporaryFolder()

    private inner class World(private val test: TestScope, vararg accounts: Account) {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val servers = TwoAccounts.all.associateWith { FakeServer(dispatcher, test.testScheduler.timeSource, it.credentials) }
        val store = accountStore(*accounts)
        val isAppVisible = MutableStateFlow(true)
        val opened = ArrayList<SessionState.LoggedIn>()
        val events = ArrayList<String>()
        private val context: Context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = folder.root
            override fun getApplicationContext(): Context = this
        }
        private val menu = MessageMenu(context, test.backgroundScope)
        private val drafts = DraftStores(MemoryStore(StoredDrafts()), context, test.backgroundScope, isAppVisible, dispatcher)

        val files = object : LiveSessions.Files {
            override suspend fun deleteAllExcept(keep: List<Account>) = Unit
            override suspend fun open(account: Account, generation: Int, isVisible: Flow<Boolean>): SessionState.LoggedIn {
                events += "open ${account.apiKey}"
                val scope = CoroutineScope(SupervisorJob(test.backgroundScope.coroutineContext.job) + dispatcher)
                val api = ZulipApi(clientFor(dispatcher, servers.getValue(TwoAccounts.all.first { it.key == account.key })), account.credentials)
                val session = ZulipSession(api, scope, dispatcher, now = { test.testScheduler.currentTime })
                val store = drafts.open(account.key, api)
                scope.launch { store.keep(session) }
                return SessionState.LoggedIn(account, session, store, ReactionRow(menu, session, account.key, scope), scope, generation).also { opened += it }
            }

            override suspend fun close(login: SessionState.LoggedIn) {
                login.scope.coroutineContext.job.cancelAndJoin()
                login.drafts.close()
                events += "close ${login.account.apiKey}"
            }

            override suspend fun reset(account: Account) {
                events += "reset ${account.apiKey}"
            }

            override suspend fun delete(account: AccountKey, loggedOut: Boolean) {
                events += "delete ${account.realmUrl} ${account.userId} $loggedOut"
            }

            override suspend fun onScreen() = Unit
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
    }

    private fun world(vararg accounts: Account, test: suspend TestScope.(World) -> Unit) = runTest {
        val world = World(this, *accounts)
        runCurrent()
        test(world)
    }

    /** Long enough for whatever ends by itself, but not for leaving the app to count. */
    private fun TestScope.moment() = advanceTimeBy(3.seconds)

    @Test fun `only the account on screen is connected`() = world(acme, greenhouse, onCall) { world ->
        world.show(acme)
        moment()
        // Someone uses the other one, as a reply does.
        val used = backgroundScope.launch { world.sessions.use(greenhouse.key) { awaitCancellation() } }
        advanceTimeBy(60.seconds)
        assertEquals(1, world.connections(acme))
        assertEquals(emptyList<String>(), world.requests(greenhouse))
        assertEquals(emptyList<String>(), world.requests(onCall))
        used.cancel()
        moment()
        assertEquals("close greenhouse-key", world.events.last())
    }

    @Test fun `turning the phone or leaving for a moment doesn't connect again`() = world(acme) { world ->
        var screen = world.show(acme)
        moment()
        val asked = world.requests(acme).count { it == "GET events" }
        screen.cancel()
        advanceTimeBy(300.milliseconds)
        screen = world.show(acme)
        moment()
        world.isAppVisible.value = false
        screen.cancel()
        // The open account stays in use while the app is away.
        backgroundScope.launch { world.sessions.state(acme.key).collect {} }
        advanceTimeBy(19.seconds)
        // The app shows a moment before it says which account.
        world.isAppVisible.value = true
        advanceTimeBy(200.milliseconds)
        world.show(acme)
        advanceTimeBy(30.seconds)
        assertTrue(world.isConnected(acme))
        assertEquals(1, world.connections(acme))
        assertEquals(asked, world.requests(acme).count { it == "GET events" })
        assertEquals(listOf("open acme-key"), world.events)
    }

    @Test fun `leaving for longer ends the connection`() = world(acme) { world ->
        world.show(acme)
        moment()
        world.isAppVisible.value = false
        advanceTimeBy(19.seconds)
        assertTrue(world.isConnected(acme))
        advanceTimeBy(2.seconds)
        assertFalse(world.isConnected(acme))
    }

    @Test fun `opening another account ends the connection of the one before`() = world(acme, greenhouse) { world ->
        val screen = world.show(acme)
        moment()
        assertTrue(world.isConnected(acme))
        screen.cancel()
        world.show(greenhouse)
        moment()
        assertFalse(world.isConnected(acme))
        assertTrue(world.isConnected(greenhouse))
        assertEquals(listOf("open acme-key", "open greenhouse-key", "close acme-key"), world.events)
    }

    @Test fun `a message on its way still arrives after opening another account`() = world(acme, greenhouse) { world ->
        val screen = world.show(acme)
        moment()
        val server = world.servers.getValue(acme)
        val hold = CompletableDeferred<Unit>().also { server.holdSends = it }
        val session = world.opened.single().session
        session.send("Soup", Conversation.Topic(7, "lunch"))
        runCurrent()
        screen.cancel()
        val other = world.show(greenhouse)
        moment()
        assertEquals(listOf("open acme-key", "open greenhouse-key"), world.events)
        assertFalse(world.isConnected(acme))
        // Back meanwhile, it's the same session, as two would write to the same files.
        other.cancel()
        val again = world.show(acme)
        moment()
        assertSame(session, (world.sessions.state(acme.key).value as SessionState.LoggedIn).session)
        again.cancel()
        moment()
        hold.complete(Unit)
        moment()
        assertEquals("close acme-key", world.events.last())
        assertEquals(1, world.requests(acme).count { it == "POST messages" })
        assertEquals(0, world.requests(greenhouse).count { it == "POST messages" })
    }

    @Test fun `without a login there's no session, and no other account in its place`() = world(acme, onCall) { world ->
        world.show(acme)
        moment()
        assertNull(world.sessions.use(greenhouse.key) { it })
        world.store.end(onCall)
        assertNull(world.sessions.use(onCall.key) { it })
        assertEquals(listOf("open acme-key"), world.events.filter { it.startsWith("open") })
    }

    @Test fun `logging out of one ends its session, then deletes only what's its`() = world(acme, onCall, greenhouse) { world ->
        world.show(acme)
        world.show(greenhouse)
        moment()
        world.store.remove(acme.key)
        moment()
        assertEquals(listOf("close acme-key", "delete https://acme.example.com 5 true"), world.events.drop(2))
        assertTrue(world.isConnected(greenhouse))
    }

    @Test fun `a login that the server refuses ends, and what you wrote stays`() = world(acme, greenhouse) { world ->
        world.servers.getValue(acme).failures += "POST register" to
            FakeServer.HttpResponseSpec(401, """{"result":"error","msg":"Invalid API key","code":"INVALID_API_KEY"}""")
        world.show(acme)
        moment()
        assertTrue((world.sessions.state(acme.key).value as SessionState.LoggedOut).ended!!.hasEnded)
        assertEquals("delete https://acme.example.com 5 false", world.events.last())
        assertEquals(greenhouse, world.store.loggedIn(greenhouse.key))
    }

    @Test fun `starting over ends the session first`() = world(acme) { world ->
        world.show(acme)
        moment()
        world.sessions.reset(acme.key)
        moment()
        assertEquals(listOf("open acme-key", "close acme-key", "reset acme-key", "open acme-key"), world.events)
        assertNotSame(world.opened[0].session, world.opened[1].session)
        assertEquals(1, world.opened[1].generation)
    }
}
