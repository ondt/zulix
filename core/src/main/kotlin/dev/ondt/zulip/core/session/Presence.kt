package dev.ondt.zulip.core.session

import dev.ondt.zulip.core.api.ApiPresence
import dev.ondt.zulip.core.api.PresenceResult
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.model.User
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
import java.io.IOException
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
    fun of(user: User): PresenceStatus = when {
        !user.isActive -> PresenceStatus.DEACTIVATED
        // You always see yourself as active, unless you hide your presence from everyone.
        user.id == selfUserId -> if (isSelfShared) PresenceStatus.ACTIVE else PresenceStatus.OFFLINE
        else -> present[user.id] ?: PresenceStatus.OFFLINE // bots too: they have no presence
    }
}

/**
 * Reads who is around while someone is looking, and nothing the rest of the time.
 *
 * Only ever reads. Zulip apps normally report their own user as online and get
 * everyone's presence in return, but the server holds back mobile notifications
 * from people who are online, so this app must not do that.
 */
internal class PresenceWatcher(private val session: ZulipSession, private val now: () -> Long) {
    /** When someone was last active, and last connected, in the server's seconds. */
    private class Seen(val activeAt: Long, val connectedAt: Long)

    /** The server's answer, and what the server's and this phone's clocks said then. */
    private class Answer(val byEmail: Map<String, Seen>, val serverSeconds: Double, val receivedAt: Long)

    private data class Rules(
        val users: Map<Int, User>, val selfUserId: Int, val isSelfShared: Boolean, val isOff: Boolean,
        val interval: Duration, val offlineAfter: Duration,
    )

    private val rules = session.state.filterNotNull().map {
        Rules(it.users, it.selfUserId, it.settings.isPresenceShared, it.isPresenceOff, it.presenceInterval, it.presenceOfflineAfter)
    }.distinctUntilChanged()

    // Kept between visits, so coming back doesn't ask again too soon.
    private val answer = MutableStateFlow<Answer?>(null)
    private var lastAskedAt: Long? = null

    /** Asks the server only while collected. Null while there's nothing recent enough to show. */
    val presence: Flow<Presence?> = channelFlow {
        launch { refresh() }
        val clock = flow { while (true) { emit(Unit); delay(CLOCK_STEP) } }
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
        return Answer(result.presences.mapValues { (email, it) ->
            // Someone who went idle moments ago still counts as active for a while. The server
            // then only says when they were connected, so remember what it said before.
            if (it.latest.status == ApiPresence.ACTIVE) Seen(it.latest.timestamp, it.latest.timestamp)
            else Seen(before[email]?.activeAt ?: 0, it.latest.timestamp)
        }, result.serverTimestamp, now())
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
