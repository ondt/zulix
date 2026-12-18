package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.PresenceStatus.ACTIVE
import dev.ondt.zulix.core.session.PresenceStatus.DEACTIVATED
import dev.ondt.zulix.core.session.PresenceStatus.IDLE
import dev.ondt.zulix.core.session.PresenceStatus.OFFLINE
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class PresenceTest {
    private companion object { const val START = 1_700_000_000L }

    private class Fixture(val server: FakeServer, val session: ZulipSession, val scope: TestScope) {
        var shown: Presence? = null
        private var looking: Job? = null

        fun look() { looking = scope.backgroundScope.launch { session.presence.collect { shown = it } }; scope.runCurrent() }
        fun lookAway() { looking?.cancel(); scope.runCurrent() }
        fun wait(time: Duration) { scope.advanceTimeBy(time); scope.runCurrent() }
        fun status(userId: Int): PresenceStatus? = shown?.of(session.state.value!!.users.getValue(userId))
        val asked get() = server.requests.count { "presence" in it.first }
    }

    private val users = """"realm_users":[{"user_id":5,"full_name":"Me","email":"me@x"},{"user_id":8,"full_name":"Aaron","email":"a@x"},
        {"user_id":9,"full_name":"Bot","email":"bot@x","is_bot":true}],"realm_non_active_users":[{"user_id":10,"full_name":"Left","email":"left@x"}]"""

    private fun seen(email: String, status: String, secondsAgo: Int, at: Long = START) =
        """"$email":{"aggregated":{"client":"website","status":"$status","timestamp":${at - secondsAgo}},
           "website":{"client":"website","status":"$status","timestamp":${at - secondsAgo},"pushable":false}}"""

    private fun test(more: String = "", body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher)
        server.moreState = ",$users$more"
        server.serverSeconds = { START + currentTime / 1000 }
        val session = ZulipSession(server.api, backgroundScope, dispatcher, now = { currentTime })
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session, this).body()
    }

    @Test fun followsTheWebAppsRules() = test {
        server.presences = listOf(seen("a@x", "active", 199), seen("bot@x", "active", 0), seen("left@x", "active", 0)).joinToString()
        look()
        assertEquals(ACTIVE, status(8))
        assertEquals(ACTIVE, status(5)) // you, whatever the server says
        assertEquals(OFFLINE, status(9))
        assertEquals(DEACTIVATED, status(10))
    }

    @Test fun idleAndOfflineGoByTheServersThreshold() = test(""","server_presence_offline_threshold_seconds":140""") {
        server.presences = seen("a@x", "idle", 130)
        look()
        assertEquals(IDLE, status(8))
        wait(20.seconds)
        assertEquals(OFFLINE, status(8))
    }

    /** The answer calls someone idle after 70 seconds. For the web app they're active for 200. */
    @Test fun someoneWhoJustWentIdleStillCountsAsActive() = test {
        server.presences = seen("a@x", "active", 10)
        look()
        server.presences = seen("a@x", "idle", 0, at = START + 60)
        wait(61.seconds)
        assertEquals(ACTIVE, status(8))
        server.presences = seen("a@x", "idle", 0, at = START + 180)
        wait(130.seconds)
        assertEquals(IDLE, status(8))
    }

    @Test fun hidingYourPresenceShowsYouAsOffline() = test(""","user_settings":{"presence_enabled":false}""") {
        look()
        assertEquals(OFFLINE, status(5))
        server.push("""{"type":"user_settings","op":"update","property":"presence_enabled","value":true}""")
        scope.runCurrent()
        assertEquals(ACTIVE, status(5))
    }

    @Test fun asksNothingWhereTheOrganizationTurnedPresenceOff() = test(""","realm_presence_disabled":true""") {
        look(); wait(10.minutes)
        assertNull(shown)
        assertEquals(0, asked)
    }

    @Test fun asksOnlyWhileSomeoneLooksAndNotTooOften() = test {
        wait(10.minutes)
        assertEquals(0, asked)
        look()
        assertEquals(1, asked)
        wait(59.seconds)
        assertEquals(1, asked)
        wait(2.seconds)
        assertEquals(2, asked)
        repeat(5) { lookAway(); look() } // switching tabs back and forth
        assertEquals(2, asked)
        lookAway(); wait(10.minutes)
        assertEquals(2, asked)
        look()
        assertEquals(3, asked)
    }

    @Test fun waitsForTheConnectionAndShowsNothingStale() = test {
        server.presences = seen("a@x", "active", 0)
        look()
        assertEquals(ACTIVE, status(8))
        repeat(200) { server.failures += "GET events" to FakeServer.HttpResponseSpec(502, "down") }
        server.newMessage(10)
        scope.runCurrent()
        assertEquals(ConnectionStatus.RECONNECTING, session.status.value)
        wait(10.minutes)
        assertEquals(1, asked)
        assertNull(shown) // rather than calling everyone offline
    }

    /** The server holds back push notifications from people it believes are online. */
    @Test fun neverTellsTheServerYouAreOnline() = test {
        server.history += server.topicMessage(10)
        look()
        session.send("hi", Conversation.Topic(7, "lunch"))
        session.markRead(listOf(10))
        session.toggleReaction(10, Emoji.popular.first())
        wait(30.minutes)
        assertTrue(asked > 20)
        assertEquals(setOf("GET realm/presence"), server.requests.map { it.first }.filter { "presence" in it }.toSet())
        // Nor by the other ways in: a status, or any field about presence.
        assertTrue(server.requests.none { (path, fields) -> "status" in path || fields.keys.any { "presence" in it || it == "status" } })
    }
}
