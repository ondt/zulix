package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.HistoryLimits
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.MessageDb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** What the session says it's busy with while the first screen waits. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupTasksTest {
    private val small = HistoryLimits(firstBatch = 10, batch = 20, minimum = 50, maximum = 100, refresh = 4, catchUp = 10)

    private inner class Fixture(val scope: TestScope) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher).apply { for (id in 1L..20) all[id] = sentAt(id, 1_700_000_000 + id) }
        var store: MessageDb = InMemoryMessageDb()
        var now = NOW
        private var running: CoroutineScope? = null
        lateinit var session: ZulipSession

        /** Every list of tasks the session showed since the last [start], in order. */
        val seen = mutableListOf<List<Task>>()

        /** Starts the app, as after a kill: only what the store kept carries over. */
        fun start(settles: Boolean = true) {
            val scope = CoroutineScope(this.scope.backgroundScope.coroutineContext + Job(this.scope.backgroundScope.coroutineContext[Job]))
            running = scope
            session = ZulipSession(server.api, scope, dispatcher, now = { now }, messageDb = store, historyLimits = small,
                connectivity = object : Connectivity { override val isUnmetered = MutableStateFlow(false) })
            seen.clear()
            // Unconfined, to see every change rather than the last of a few.
            scope.launch(UnconfinedTestDispatcher(this.scope.testScheduler)) { session.running.collect { seen += it } }
            scope.launch { session.run() }
            if (settles) settle()
        }

        fun stop() {
            running?.cancel()
            settle()
        }

        fun settle(time: Duration = 5.seconds) {
            scope.advanceTimeBy(time)
            scope.runCurrent()
        }

        /** Each task as it first showed, then as it changed, in order. */
        fun steps(): List<Task> {
            val steps = mutableListOf<Task>()
            for (tasks in seen) for (task in tasks) if (task !in steps) steps += task
            return steps
        }

        /** The most tasks that ran at once. */
        fun mostAtOnce() = seen.maxOf { it.size }
    }

    private fun test(body: suspend Fixture.() -> Unit) = runTest { Fixture(this).body() }

    @Test fun aFirstStartConnectsLoadsTheAccountThenTheNewestMessages() = test {
        var duringRegister: List<Task>? = null
        server.onRegister = {
            duringRegister = session.running.value
            // The first screen is still waiting.
            assertNull(session.state.value)
        }
        start()
        assertEquals(listOf(Task.LoadingAccount), duringRegister)
        assertEquals(
            listOf(
                Task.OpeningSaved,
                Task.Connecting, // nothing saved: the server's version is asked first
                Task.LoadingAccount,
                Task.LoadingNewMessages(isFirst = true),
                Task.LoadingNewMessages(isFirst = true, received = 10), // the first batch
            ),
            steps())
        assertEquals(1, mostAtOnce())
        assertEquals(emptyList<Task>(), session.running.value)
    }

    @Test fun aStartWithASavedQueueCatchesUpBesideTheNewMessages() = test {
        start()
        stop()
        now += 3.hours.inWholeMilliseconds
        // While the app isn't running, only the old queue hears of these.
        server.push("""{"type":"update_message","message_id":5,"message_ids":[5],"rendered_content":"<p>edited</p>","flags":[]}""")
        server.push("""{"type":"delete_message","message_ids":[7],"message_type":"stream","stream_id":7,"topic":"lunch"}""")
        server.all[21] = server.sentAt(21, 1_700_000_021)
        server.all[22] = server.sentAt(22, 1_700_000_022)
        server.push("""{"type":"message","message":${server.all[21]},"flags":[]}""")
        server.push("""{"type":"message","message":${server.all[22]},"flags":[]}""")
        start()
        val steps = steps()
        // The feature level was saved: no asking for it.
        assertEquals(listOf(Task.OpeningSaved, Task.LoadingAccount), steps.take(2))
        assertTrue(Task.Connecting !in steps)
        // Both after the account, side by side.
        assertEquals(
            setOf(
                Task.CatchingUp(),
                Task.LoadingNewMessages(isFirst = false),
                // From the newest saved message: the fake server's 4 up to it, and the 2 that came after.
                Task.LoadingNewMessages(isFirst = false, received = 6),
            ),
            steps.drop(2).filter { it !is Task.CatchingUp || it.changes == null }.toSet())
        // Then counted up, one at a time, as the store takes each in.
        assertEquals((0..4).map { Task.CatchingUp(changes = 4, applied = it) },
            steps.filterIsInstance<Task.CatchingUp>().drop(1))
        assertEquals(Task.CatchingUp(), steps.filterIsInstance<Task.CatchingUp>().first())
        assertEquals(2, mostAtOnce())
        assertEquals(emptyList<Task>(), session.running.value)
    }

    @Test fun aStartAfterTheCacheWentStartsOver() = test {
        start()
        stop()
        // "Clear cache" while the app wasn't running.
        store = InMemoryMessageDb()
        start()
        assertEquals(
            listOf(
                Task.OpeningSaved,
                Task.Connecting,
                Task.LoadingAccount,
                Task.LoadingNewMessages(isFirst = true),
                Task.LoadingNewMessages(isFirst = true, received = 10),
            ),
            steps())
    }

    @Test fun aCacheThatGoesWhileRunningLoadsTheNewestAgain() {
        val vanishing = VanishingDb()
        test {
            store = vanishing
            start()
            seen.clear()
            vanishing.vanish()
            server.all[21] = server.sentAt(21, 1_700_000_021)
            server.newMessage(21)
            settle()
            assertEquals(
                listOf(Task.LoadingNewMessages(isFirst = true), Task.LoadingNewMessages(isFirst = true, received = 10)),
                steps())
        }
    }

    @Test fun theAccountStaysWhatIsLoadingWhileTriesFail() = test {
        repeat(3) { server.drops += "POST register" }
        start(settles = false)
        settle(1.seconds)
        // Between tries, it's still what the screen waits for.
        assertEquals(listOf(Task.LoadingAccount), session.running.value)
        settle(30.seconds)
        assertEquals(4, server.requests.count { it.first == "POST register" })
        assertTrue(session.state.value != null)
        assertTrue(Task.LoadingAccount !in session.running.value)
        // Each try was the same task: it never ended in between.
        val first = seen.indexOfFirst { Task.LoadingAccount in it }
        val last = seen.indexOfLast { Task.LoadingAccount in it }
        assertTrue(seen.subList(first, last + 1).all { Task.LoadingAccount in it })
    }

    @Test fun stoppingEndsTheTasksOfConnecting() = test {
        server.unreachable = true
        start()
        assertEquals(listOf(Task.LoadingAccount), session.running.value)
        stop()
        assertEquals(emptyList<Task>(), session.running.value)
    }

    @Test fun aFeedWithNothingSavedIsLoadingUntilItsFirstPageComes() = test {
        val hold = CompletableDeferred<Unit>()
        server.holdHistory = hold
        server.holdFeeds = hold
        start()
        val window = session.openFeed(Narrow.Mentions, Anchor.FirstUnread, scope.backgroundScope)
        settle()
        val feed = session.running.value.filterIsInstance<Task.LoadingFeed>().single()
        assertEquals(Narrow.Mentions, feed.narrow)
        // The history waits too, at the same time.
        assertTrue(Task.LoadingNewMessages(isFirst = true) in session.running.value)
        hold.complete(Unit)
        settle()
        assertTrue(window.state.value.isLoaded)
        assertEquals(emptyList<Task>(), session.running.value)
    }

    /** A database whose file can go, as "Clear cache" does. */
    private class VanishingDb(val db: InMemoryMessageDb = InMemoryMessageDb()) : MessageDb by db {
        override var generation = 0
        fun vanish() {
            db.clear()
            generation++
        }
    }

    private companion object {
        const val NOW = 1_700_100_000_000L
    }
}
