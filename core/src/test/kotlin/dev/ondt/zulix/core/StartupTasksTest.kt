package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.crash.RecentLog
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.core.session.Task.LoadingAccount.Phase.Downloading
import dev.ondt.zulix.core.session.Task.LoadingAccount.Phase.Reading
import dev.ondt.zulix.core.session.Task.LoadingAccount.Phase.Waiting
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
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** What the session says it's busy with while the first screen waits. You are user 5; channel 7 is "design". */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupTasksTest {
    private val small = HistoryLimits(firstBatch = 10, batch = 20, minimum = 50, maximum = 100, refresh = 4, catchUp = 10)

    private inner class Fixture(val scope: TestScope) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val server = FakeServer(dispatcher, scope.testScheduler.timeSource).apply { for (id in 1L..20) all[id] = sentAt(id, 1_700_000_000 + id) }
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
            session = ZulipSession(
                server.api,
                scope,
                dispatcher,
                now = { now },
                messageDb = store,
                historyLimits = small,
                connectivity = object : Connectivity {
                    override val isUnmetered = MutableStateFlow(false)
                },
                debugLog = { log += it },
            )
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

        /** What the session wrote to the log. */
        val log = mutableListOf<String>()

        /** Each task as it first showed, then as it changed, in order. The account's by its phases, without counts. */
        fun steps(): List<Task> {
            val steps = mutableListOf<Task>()
            for (tasks in seen) {
                for (task in tasks.map { if (it is Task.LoadingAccount) Task.LoadingAccount(it.phase) else it }) {
                    if (task !in steps) steps += task
                }
            }
            return steps
        }

        /** Each state of loading the account, in order, without repeats. */
        fun account(): List<Task.LoadingAccount> = seen.mapNotNull { it.filterIsInstance<Task.LoadingAccount>().singleOrNull() }
            .fold(emptyList()) { list, task -> if (list.lastOrNull() == task) list else list + task }

        /** The phases of loading the account, in order, each time one began. */
        fun phases(): List<Task.LoadingAccount.Phase?> = account().fold(emptyList()) { list, task -> if (list.isNotEmpty() && list.last() == task.phase) list else list + task.phase }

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
        assertEquals(listOf(Task.LoadingAccount(Waiting)), duringRegister)
        assertEquals(
            listOf(
                Task.OpeningSaved,
                Task.Connecting, // nothing saved: the server's version is asked first
                Task.LoadingAccount(Waiting),
                Task.LoadingAccount(Downloading),
                Task.LoadingAccount(Reading),
                Task.LoadingNewMessages(isFirst = true),
                Task.LoadingNewMessages(isFirst = true, received = 10), // the first batch
            ),
            steps(),
        )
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
        assertEquals(listOf(Task.OpeningSaved, Task.LoadingAccount(Waiting)), steps.take(2))
        assertTrue(Task.Connecting !in steps)
        // Both after the account, side by side.
        assertEquals(
            setOf(
                Task.CatchingUp(),
                Task.LoadingNewMessages(isFirst = false),
                // From the newest saved message: the fake server's 4 up to it, and the 2 that came after.
                Task.LoadingNewMessages(isFirst = false, received = 6),
            ),
            steps.drop(4).filter { it !is Task.CatchingUp || it.changes == null }.toSet(),
        )
        // Then counted up, one at a time, as the store takes each in.
        assertEquals(
            (0..4).map { Task.CatchingUp(changes = 4, applied = it) },
            steps.filterIsInstance<Task.CatchingUp>().drop(1),
        )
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
                Task.LoadingAccount(Waiting),
                Task.LoadingAccount(Downloading),
                Task.LoadingAccount(Reading),
                Task.LoadingNewMessages(isFirst = true),
                Task.LoadingNewMessages(isFirst = true, received = 10),
            ),
            steps(),
        )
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
                steps(),
            )
        }
    }

    @Test fun theAccountStaysWhatIsLoadingWhileTriesFail() = test {
        repeat(3) { server.drops += "POST register" }
        start(settles = false)
        settle(1.seconds)
        // Between tries, it's still what the screen waits for, as a whole.
        assertEquals(listOf(Task.LoadingAccount()), session.running.value)
        settle(30.seconds)
        assertEquals(4, server.requests.count { it.first == "POST register" })
        assertTrue(session.state.value != null)
        assertTrue(session.running.value.none { it is Task.LoadingAccount })
        // Each try was the same task: it never ended in between.
        val first = seen.indexOfFirst { tasks -> tasks.any { it is Task.LoadingAccount } }
        val last = seen.indexOfLast { tasks -> tasks.any { it is Task.LoadingAccount } }
        assertTrue(seen.subList(first, last + 1).all { tasks -> tasks.any { it is Task.LoadingAccount } })
        assertEquals(List(3) { listOf(Waiting, null) }.flatten() + listOf(Waiting, Downloading, Reading), phases())
        assertEquals(3, log.count { it.startsWith("Register: failed while waiting for the server, server 0.00 s so far") })
    }

    @Test fun theAccountLoadsInPhasesWithItsSizeAsItComes() = test {
        // After 2 seconds of the server's work, 10 chunks, one each 50 ms.
        server.slowRegisters += FakeServer.SlowAnswer(think = 2.seconds)
        start()
        val account = account()
        assertEquals(listOf(Waiting, Downloading, Reading), phases())
        val downloading = account.filter { it.phase == Downloading }
        val size = downloading.last().received
        assertTrue(size > 200_000)
        // From nothing to all of it, as it came, at most each 100 ms.
        assertEquals(0L, downloading.first().received)
        assertTrue(downloading.zipWithNext().all { (a, b) -> b.received > a.received })
        assertTrue(downloading.size in 4..8)
        assertTrue(downloading.all { it.total == size })
        assertEquals(emptyList<Task>(), session.running.value)
        val line = log.single { it.startsWith("Register: ") }
        assertTrue(line, Regex("""Register: server 2\.00 s, download 0\.50 s \(2\d\d kB\), decode 0\.00 s, state 0\.00 s""").matches(line))
        // A crash report's recent log keeps the timing line whole: none of it looks like a secret.
        val recent = RecentLog().apply { secrets = listOf("me@example.com") }
        log.forEach { recent.add(it, atMillis = 0) }
        assertTrue(recent.snapshot(ZoneOffset.UTC).any { it == "00:00:00.000 $line" })
    }

    @Test fun anAnswerOfUnknownSizeIsCountedWithoutATotal() = test {
        server.slowRegisters += FakeServer.SlowAnswer(statesLength = false)
        start()
        val downloading = account().filter { it.phase == Downloading }
        assertTrue(downloading.size > 2)
        assertTrue(downloading.zipWithNext().all { (a, b) -> b.received > a.received })
        assertTrue(downloading.all { it.total == null })
        assertTrue(session.state.value != null)
    }

    @Test fun aDownloadThatBreaksOffEndsItsLineUntilTheNextTry() = test {
        server.slowRegisters += FakeServer.SlowAnswer(dropsAfter = 4)
        start()
        assertTrue(session.state.value != null)
        // Not stuck at the bytes of the try that failed: until the next, the account as a whole.
        assertEquals(listOf(Waiting, Downloading, null, Waiting, Downloading, Reading), phases())
        assertTrue(account().first { it.phase == null }.let { account()[account().indexOf(it) - 1].received } > 0)
        assertTrue(log.any { it.startsWith("Register: failed while downloading, server 0.00 s, download 0.") })
        assertEquals(emptyList<Task>(), session.running.value)
    }

    @Test fun anErrorFromTheServerEndsTheLineToo() = test {
        server.failures += "POST register" to FakeServer.HttpResponseSpec(500, """{"result":"error","msg":"Oops","code":"BAD"}""")
        start()
        assertTrue(session.state.value != null)
        assertEquals(listOf(Waiting, null, Waiting, Downloading, Reading), phases())
        assertTrue(log.any { it.startsWith("Register: failed while waiting for the server") })
    }

    @Test fun stoppingEndsTheTasksOfConnecting() = test {
        server.unreachable = true
        start()
        assertEquals(listOf(Task.LoadingAccount()), session.running.value)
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
