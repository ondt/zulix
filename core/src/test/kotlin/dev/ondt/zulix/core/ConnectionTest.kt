package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ConnectionStatus.LIVE
import dev.ondt.zulix.core.session.ConnectionStatus.RECONNECTING
import dev.ondt.zulix.core.session.ConnectionStatus.WAITING_FOR_NETWORK
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Staying connected, and what the app says while it isn't: the bar shows only after a few seconds of trouble. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionTest {
    private val lunch = Conversation.Topic(7, "lunch")

    private class Fixture(val scope: TestScope) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher)
        val online = MutableStateFlow(true)
        val session = ZulipSession(
            server.api,
            scope.backgroundScope,
            dispatcher,
            connectivity = object : Connectivity {
                override val isUnmetered = flowOf(true)
                override val isOnline = online
            },
        )

        /** Every status the session went through. */
        val seen = mutableListOf<ConnectionStatus>()
        private var running: CoroutineScope? = null

        init {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { session.status.collect(seen::add) }
        }

        val status get() = session.status.value

        /** As when the app comes on screen. */
        fun start() {
            val running = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))
            this.running = running
            running.launch { session.run() }
            scope.runCurrent()
        }

        /** As when the app has been away for longer than it lingers. */
        fun stop() {
            running?.cancel()
            scope.runCurrent()
        }

        fun advance(time: Duration) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        fun eventRequests() = server.requests.count { it.first == "GET events" }

        /** Answers the open request, so that the next one is what [FakeServer] makes fail. */
        fun answerTheLongPoll(id: Long) {
            server.newMessage(id)
            scope.runCurrent()
        }
    }

    private fun test(body: suspend Fixture.() -> Unit) = runTest {
        Fixture(this).apply {
            start()
            assertEquals(LIVE, status)
            seen.clear()
            body()
        }
    }

    @Test fun twoDroppedRequestsAfterComingBackShowNothing() = test {
        stop()
        // Like connections the server closed while the app was away, and the network not usable yet.
        repeat(2) { server.drops += "GET events" }
        val before = eventRequests()
        start()
        assertEquals(2, eventRequests() - before) // the second at once
        advance(250.milliseconds)
        assertEquals(4, eventRequests() - before) // and the long poll
        assertEquals(LIVE, status)
        assertFalse(RECONNECTING in seen)
        assertNull(session.connectionError.value)
    }

    @Test fun troubleShowsOnlyAfterTheGrace() = test {
        server.unreachable = true
        val before = eventRequests()
        answerTheLongPoll(10)
        advance(2900.milliseconds)
        assertEquals(LIVE, status)
        assertEquals(emptyList<ConnectionStatus>(), seen)
        // Tries at once, again at once, after 250 ms and after 1 s more, then waits 2 s.
        assertEquals(4, eventRequests() - before)
        advance(200.milliseconds)
        assertEquals(LIVE, status) // the try at 3.25 s may yet work
        advance(200.milliseconds)
        assertEquals(RECONNECTING, status)
        assertNotNull(session.connectionError.value)
        server.unreachable = false
        advance(4.seconds) // the try at 7.25 s
        assertEquals(LIVE, status)
        assertNull(session.connectionError.value)
        assertEquals(listOf(RECONNECTING, LIVE), seen)
        answerTheLongPoll(11)
        assertEquals(11L, session.store.newest.value?.get(lunch)?.id)
    }

    @Test fun backsOffOnceTheQuickTriesFail() = test {
        server.unreachable = true
        answerTheLongPoll(10)
        val start = eventRequests()
        advance(60.seconds)
        // After the two at 0 s: at 0.25, 1.25, 3.25, 7.25, 15.25 and 31.25 s, then 61.25 s.
        assertEquals(6, eventRequests() - start)
        assertEquals(listOf(RECONNECTING), seen)
    }

    @Test fun reconnectingIsNotCarriedOverARestart() = test {
        server.unreachable = true
        answerTheLongPoll(10)
        advance(10.seconds)
        assertEquals(RECONNECTING, status)
        stop()
        assertEquals(LIVE, status)
        seen.clear()
        start()
        advance(2.seconds)
        assertEquals(LIVE, status)
        server.unreachable = false
        advance(2.seconds)
        assertEquals(emptyList<ConnectionStatus>(), seen)
    }

    @Test fun aRestartThatKeepsFailingShowsAfterTheGrace() = test {
        stop()
        server.unreachable = true
        start()
        advance(2.seconds)
        assertEquals(LIVE, status)
        advance(2.seconds)
        assertEquals(RECONNECTING, status)
    }

    @Test fun waitsForANetworkAndReconnectsAsSoonAsThereIsOne() = test {
        online.value = false
        server.unreachable = true
        answerTheLongPoll(10)
        advance(10.seconds)
        assertEquals(WAITING_FOR_NETWORK, status)
        val tries = eventRequests()
        // The next try would be at 15.25 s.
        server.unreachable = false
        online.value = true
        scope.runCurrent()
        assertEquals(tries + 2, eventRequests()) // and the long poll
        assertEquals(LIVE, status)
        assertEquals(listOf(WAITING_FOR_NETWORK, LIVE), seen)
    }

    @Test fun losingTheNetworkMidTroubleSaysSo() = test {
        server.unreachable = true
        answerTheLongPoll(10)
        advance(5.seconds)
        assertEquals(RECONNECTING, status)
        online.value = false
        scope.runCurrent()
        assertEquals(WAITING_FOR_NETWORK, status)
        online.value = true
        scope.runCurrent()
        assertEquals(WAITING_FOR_NETWORK, status) // the try it starts may work
        advance(1.seconds)
        assertEquals(RECONNECTING, status) // the network is back, the server still isn't
    }

    @Test fun comingBackTriesAtOnceAndForgetsTheTrouble() = test {
        server.unreachable = true
        answerTheLongPoll(10)
        advance(20.seconds)
        assertEquals(RECONNECTING, status)
        // Waiting until 31.25 s. Back on screen, still unreachable: nothing shows for a while.
        val tries = eventRequests()
        session.reconnectNow()
        scope.runCurrent()
        assertEquals(tries + 2, eventRequests()) // at once, and once more at once
        assertEquals(LIVE, status)
        advance(2.seconds)
        assertEquals(LIVE, status)
        server.unreachable = false
        advance(1.seconds)
        assertEquals(LIVE, status)
        assertEquals(listOf(RECONNECTING, LIVE), seen)
    }

    @Test fun aTryUnderWayAtTheGraceGetsAMoment() = test {
        server.unreachable = true
        answerTheLongPoll(10)
        advance(1.seconds) // three failures, the fourth try at 1.25 s
        // The fourth try hangs until 3.5 s, then works.
        server.unreachable = false
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        server.onEvents = { hold.await() }
        advance(400.milliseconds)
        scope.backgroundScope.launch {
            kotlinx.coroutines.delay(2100.milliseconds)
            hold.complete(Unit)
        }
        advance(2.seconds)
        assertEquals(LIVE, status)
        advance(200.milliseconds)
        assertEquals(LIVE, status)
        assertEquals(emptyList<ConnectionStatus>(), seen)
    }
}
