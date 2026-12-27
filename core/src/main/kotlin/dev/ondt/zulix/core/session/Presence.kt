package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiPresence
import dev.ondt.zulix.core.api.PresenceResult
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

enum class PresenceStatus { ACTIVE, IDLE, OFFLINE, DEACTIVATED }

/** Who is around, by the web app's rules. */
data class Presence(
    /** Only people who are active or idle. */
    private val present: Map<Int, PresenceStatus>,
    private val selfUserId: Int,
    private val isSelfShared: Boolean,
) {
    /** Null for bots, which have no presence. */
    fun of(user: User): PresenceStatus? = when {
        !user.isActive -> PresenceStatus.DEACTIVATED

        user.isBot -> null

        // You always see yourself as active, unless you hide your presence from everyone.
        user.id == selfUserId -> if (isSelfShared) PresenceStatus.ACTIVE else PresenceStatus.OFFLINE

        else -> present[user.id] ?: PresenceStatus.OFFLINE
    }
}

/**
 * Reads who is around while someone is looking, and nothing the rest of the time.
 * Saying you're here is [PresenceReporter]'s job.
 */
internal class PresenceWatcher(private val session: ZulipSession, private val now: () -> Long) {
    /** When someone was last active, and last connected, in the server's seconds. */
    private class Seen(val activeAt: Long, val connectedAt: Long)

    /** The server's answer, and what the server's and this phone's clocks said then. */
    private class Answer(val byEmail: Map<String, Seen>, val serverSeconds: Double, val receivedAt: Long)

    private data class Rules(
        val users: Map<Int, User>,
        val selfUserId: Int,
        val isSelfShared: Boolean,
        val isOff: Boolean,
        val interval: Duration,
        val offlineAfter: Duration,
    )

    private val rules = session.state.filterNotNull().map {
        Rules(it.users, it.selfUserId, it.settings.isPresenceShared, it.isPresenceOff, it.presenceInterval, it.presenceOfflineAfter)
    }.distinctUntilChanged()

    // Kept between visits, so coming back doesn't ask again too soon.
    private val answer = MutableStateFlow<Answer?>(null)
    private var lastAskedAt: Long? = null

    /** Held by the one that asks for everyone who collects. When it stops, the next one goes on. */
    private val asking = Mutex()

    /** Asks the server only while collected, however many do. Null while there's nothing recent enough to show. */
    val presence: Flow<Presence?> = channelFlow {
        launch { asking.withLock { refresh() } }
        val clock = flow {
            while (true) {
                emit(Unit)
                delay(CLOCK_STEP)
            }
        }
        combine(answer, rules, clock) { answer, rules, _ -> evaluate(answer, rules) }
            .distinctUntilChanged().collect(::send)
    }.flowOn(session.confined)

    private suspend fun refresh() = rules.map { it.isOff to it.interval }.distinctUntilChanged().collectLatest { (isOff, interval) ->
        while (!isOff) {
            val waited = lastAskedAt?.let { (now() - it).milliseconds }
            // Negative when the phone's clock was set back.
            if (waited != null && waited >= Duration.ZERO && waited < interval) delay(interval - waited)
            session.status.first { it == ConnectionStatus.LIVE }
            lastAskedAt = now()
            try {
                answer.value = read(session.api.presence())
            } catch (_: IOException) {
                // What's known gets older, and goes away once it's too old.
            } catch (_: ZulipException) {
            }
        }
    }

    private fun read(result: PresenceResult): Answer {
        val before = answer.value?.byEmail.orEmpty()
        return Answer(
            result.presences.mapValues { (email, it) ->
                // Someone who went idle moments ago still counts as active for a while. The server
                // then only says when they were connected, so remember what it said before.
                if (it.latest.status == ApiPresence.ACTIVE) {
                    Seen(it.latest.timestamp, it.latest.timestamp)
                } else {
                    Seen(before[email]?.activeAt ?: 0, it.latest.timestamp)
                }
            },
            result.serverTimestamp,
            now(),
        )
    }

    private fun evaluate(answer: Answer?, rules: Rules): Presence? {
        if (answer == null || rules.isOff) return null
        val age = (now() - answer.receivedAt).milliseconds
        if (age < Duration.ZERO || age >= rules.offlineAfter) return null
        val serverNow = answer.serverSeconds + age.inWholeMilliseconds / 1000.0
        fun isRecent(seconds: Long) = (serverNow - seconds).seconds < rules.offlineAfter
        val present = HashMap<Int, PresenceStatus>()
        for (user in rules.users.values) {
            val seen = answer.byEmail[user.email] ?: continue
            when {
                user.isBot -> Unit
                isRecent(seen.activeAt) -> present[user.id] = PresenceStatus.ACTIVE
                isRecent(seen.connectedAt) -> present[user.id] = PresenceStatus.IDLE
            }
        }
        return Presence(present, rules.selfUserId, rules.isSelfShared)
    }

    private companion object {
        /** How closely a dot follows the clock between two answers. */
        val CLOCK_STEP = 10.seconds
    }
}

/**
 * Tells the server you're active while the app is on screen, like the other Zulip apps: once
 * when it shows, then at the server's interval, and nothing once it's gone. Never says "idle":
 * that wouldn't make the server see you as gone any sooner.
 *
 * The server holds back pushes from people active in the last few minutes only if they turned
 * off "Send mobile notifications even if I'm online"; by default these reports change nothing
 * about notifications.
 *
 * Nothing is sent where the organization turned presence off, nor in invisible mode, where
 * the server would throw the report away. A report that fails waits for the next one.
 */
internal class PresenceReporter(private val session: ZulipSession, private val now: () -> Long) {
    /** When the last report went out, so showing again soon after doesn't report again at once. */
    private var lastSentAt: Long? = null

    suspend fun run(isOnScreen: Flow<Boolean>, hadUserInput: AtomicBoolean): Nothing {
        val interval = session.state.filterNotNull()
            .map { state -> state.presenceInterval.takeIf { !state.isPresenceOff && state.settings.isPresenceShared } }
        combine(isOnScreen.distinctUntilChanged(), interval) { onScreen, interval -> interval.takeIf { onScreen } }
            .distinctUntilChanged()
            .collectLatest { interval ->
                while (interval != null) {
                    val waited = lastSentAt?.let { (now() - it).milliseconds }
                    // Negative when the phone's clock was set back.
                    if (waited != null && waited >= Duration.ZERO && waited < interval) delay(interval - waited)
                    lastSentAt = now()
                    report(hadUserInput)
                }
            }
        awaitCancellation()
    }

    private suspend fun report(hadUserInput: AtomicBoolean) {
        val newUserInput = hadUserInput.get()
        try {
            session.api.reportPresence(newUserInput)
            if (newUserInput) hadUserInput.set(false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Tried again at the next report.
        }
    }
}
