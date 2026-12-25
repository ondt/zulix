package dev.ondt.zulix.data

import dev.ondt.zulix.core.FakeServer
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun world(vararg accounts: Account, test: suspend TestScope.(SessionsWorld) -> Unit) = runTest {
        val world = SessionsWorld(this, folder.root, *accounts)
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
        assertSame(session, (world.sessions.now(acme.key) as SessionState.LoggedIn).session)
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
        assertTrue((world.sessions.now(acme.key) as SessionState.LoggedOut).ended!!.hasEnded)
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

    @Test fun `a tap on something of another account opens that one`() = world(acme, greenhouse, onCall) { world ->
        val states = ArrayList<SessionState>()
        backgroundScope.launch { world.sessions.open.collect { states += it } }
        moment()
        for (account in listOf(onCall, greenhouse, acme)) {
            assertTrue(world.sessions.open(account.key))
            moment()
            assertEquals(account.key, (states.last() as SessionState.LoggedIn).account.key)
            assertEquals(account.key, world.store.open()?.key)
        }
    }

    @Test fun `a tap on something of an account that's logged out leaves the open one`() = world(acme, greenhouse) { world ->
        assertFalse(world.sessions.open(onCall.key))
        world.store.end(greenhouse)
        assertFalse(world.sessions.open(greenhouse.key))
        assertEquals(acme.key, world.store.open()?.key)
    }

    @Test fun `a tap waits for its account while another one's ended login is on screen`() = world(acme, greenhouse) { world ->
        val shown = MutableStateFlow<SessionState>(SessionState.Loading)
        backgroundScope.launch { world.sessions.open.collect { if (it != SessionState.Loading) shown.value = it } }
        world.store.end(acme)
        moment()
        assertEquals(acme.key, (shown.value as SessionState.LoggedOut).ended?.key)
        world.slow = greenhouse
        assertTrue(world.sessions.open(greenhouse.key))
        val isOpen = async { world.sessions.awaitOpen(greenhouse.key, shown) }
        advanceTimeBy(SessionsWorld.SLOW - 100.milliseconds)
        assertFalse(isOpen.isCompleted)
        advanceTimeBy(200.milliseconds)
        assertTrue(isOpen.await())
        assertEquals(greenhouse.key, (shown.value as SessionState.LoggedIn).account.key)
    }

    @Test fun `a tap doesn't wait for an account that's logged out meanwhile`() = world(acme, greenhouse) { world ->
        val shown = MutableStateFlow<SessionState>(SessionState.Loading)
        backgroundScope.launch { world.sessions.open.collect { if (it != SessionState.Loading) shown.value = it } }
        moment()
        world.slow = greenhouse
        assertTrue(world.sessions.open(greenhouse.key))
        val isOpen = async { world.sessions.awaitOpen(greenhouse.key, shown) }
        runCurrent()
        world.store.remove(greenhouse.key)
        moment()
        assertFalse(isOpen.await())
        assertEquals(acme.key, (shown.value as SessionState.LoggedIn).account.key)
    }

    @Test fun `opening an account again while its session closes gives it a new one`() = world(acme, greenhouse) { world ->
        val shown = ArrayList<SessionState.LoggedIn>()
        backgroundScope.launch { world.sessions.open.collect { if (it is SessionState.LoggedIn) shown += it } }
        moment()
        world.sessions.open(greenhouse.key)
        val closing = CompletableDeferred<Unit>().also { world.closing = it }
        moment()
        assertFalse(shown.first().scope.isActive)
        world.sessions.open(acme.key)
        moment()
        assertEquals(listOf(acme.key, greenhouse.key), shown.map { it.account.key })
        closing.complete(Unit)
        moment()
        assertEquals(listOf(acme.key, greenhouse.key, acme.key), shown.map { it.account.key })
        assertTrue(shown.last().scope.isActive)
    }

    @Test fun `logging out on a screen that another account is about to replace leaves the other one`() = world(acme, greenhouse) { world ->
        val shown = ArrayList<SessionState>()
        backgroundScope.launch { world.sessions.open.collect { if (it != SessionState.Loading) shown += it } }
        moment()
        world.slow = greenhouse
        world.sessions.open(greenhouse.key)
        advanceTimeBy(1.seconds)
        val told = ArrayList<AccountKey>()
        world.sessions.logOut((shown.last() as SessionState.LoggedIn).account.key) { told += it.key }
        advanceTimeBy(10.seconds)
        assertEquals(listOf(acme.key), told)
        assertEquals(listOf(greenhouse), world.store.all().map { it.copy(openedAt = greenhouse.openedAt) })
        assertEquals(listOf("delete ${acme.realmUrl} ${acme.userId} true"), world.events.filter { it.startsWith("delete") })
        assertEquals(greenhouse.key, (shown.last() as SessionState.LoggedIn).account.key)
    }

    @Test fun `what's unread as another account opens is news, and what was read isn't`() = world(acme, greenhouse) { world ->
        val server = world.servers.getValue(acme)
        server.unread = """{"pms":[{"other_user_id":8,"unread_message_ids":[11,12]}],
            "streams":[{"stream_id":7,"topic":"lunch","unread_message_ids":[13,14]}],"huddles":[],"mentions":[14]}"""
        backgroundScope.launch { world.sessions.open.collect {} }
        val screen = world.show(acme)
        moment()
        server.newMessage(20)
        moment()
        // Read in the app since its push, still unread, and one that only its push told of.
        for (id in listOf(10L, 11L, 30L)) world.store.addNews(acme, id)
        val asked = world.requests(acme).size
        screen.cancel()
        world.sessions.open(greenhouse.key)
        moment()
        assertEquals(setOf(11L, 12L, 14L, 30L), world.store.all().first { it.key == acme.key }.news)
        assertEquals(emptySet<Long>(), world.store.all().first { it.key == greenhouse.key }.news)
        assertEquals(asked, world.requests(acme).size)
    }

    @Test fun `logging out doesn't wait for the server`() = world(acme, greenhouse) { world ->
        backgroundScope.launch { world.sessions.open.collect {} }
        world.show(acme)
        moment()
        var isDone = false
        backgroundScope.launch { world.sessions.logOut(acme.key, onLoggedOut = { isDone = true }) { awaitCancellation() } }
        advanceTimeBy(100.milliseconds)
        assertTrue(isDone)
        assertEquals(listOf(greenhouse.key), world.store.all().map { it.key })
    }
}
