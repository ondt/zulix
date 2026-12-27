package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiPresence
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.PresenceResult
import dev.ondt.zulix.core.api.PresenceUpdate
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.User
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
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
 * Tells the server you're active while the app is on screen, and finds out who else is. As in the
 * web app, one request at the server's interval does both, whether or not something shows who is
 * around, so that it's known by the time something does. Between two of them the server's events
 * say who came online. With the app gone, nothing is sent.
 *
 * The report never says "idle": that wouldn't make the server see you as gone any sooner. The
 * server holds back pushes from people active in the last few minutes only if they turned
 * off "Send mobile notifications even if I'm online"; by default these reports change nothing
 * about notifications.
 *
 * Nothing is reported in invisible mode. Who is around is then read with a request that says
 * nothing about you, and only while someone is looking. Where the organization turned presence
 * off, nothing is sent at all. A request that fails waits for the next one.
 */
internal class PresenceExchange(private val session: ZulipSession, private val now: () -> Long) {
    /** When someone was last active and last connected, and when the server said so, all by its clock. */
    private class Seen(val activeAt: Long, val connectedAt: Long, val toldAt: Double)

    /** What the server said about people, and what its and this phone's clocks said at its last answer. */
    private data class Known(val people: Map<Int, Seen>, val serverSeconds: Double, val receivedAt: Long?)

    private data class Rules(
        val users: Map<Int, User>,
        val selfUserId: Int,
        val isSelfShared: Boolean,
        val isOff: Boolean,
        val interval: Duration,
        val offlineAfter: Duration,
    )

    /** What to send at each [interval]: a report, or without [reports] only the question who is around. */
    private data class Need(val interval: Duration, val reports: Boolean)

    private val rules = session.state.filterNotNull().map {
        Rules(it.users, it.selfUserId, it.settings.isPresenceShared, it.isPresenceOff, it.presenceInterval, it.presenceOfflineAfter)
    }.distinctUntilChanged()

    private val known = MutableStateFlow(Known(emptyMap(), 0.0, null))

    private val current = MutableStateFlow<Presence?>(null)

    /**
     * Who is around, or null while there's nothing recent enough to show. It's as of the server's last word
     * while nobody collects it, and follows the clock while someone does.
     */
    val presence: StateFlow<Presence?> = current.asStateFlow()

    private val isWatched = current.subscriptionCount.map { it > 0 }.distinctUntilChanged()

    /** Null where nobody says ([report]). */
    private val isOnScreen = MutableStateFlow<Boolean?>(null)
    private var hadUserInput = AtomicBoolean(false)

    // Kept between visits, so coming back doesn't send again too soon.
    private var lastSentAt: Long? = null

    /** How far the server's changes are in [known], for it to send only what changed since. */
    private var lastUpdateId = -1L

    /** When people were last active, by user ID, as far as the server has told. */
    val lastActive = MutableStateFlow<Map<Int, Instant>>(emptyMap())

    /** Whether [findHistory] was called. */
    private var wantsHistory = false

    /** Whether the server has told it, or is being asked. */
    private var hasHistory = false

    /** Reports while [isOnScreen] says so. */
    suspend fun report(isOnScreen: Flow<Boolean>, hadUserInput: AtomicBoolean): Nothing {
        this.hadUserInput = hadUserInput
        try {
            isOnScreen.collect { this.isOnScreen.value = it }
            awaitCancellation()
        } finally {
            this.isOnScreen.value = false
        }
    }

    /** Sends the requests, and keeps [presence] current. Only on [ZulipSession.confined]. */
    suspend fun run(): Unit = coroutineScope {
        launch {
            val clock = channelFlow {
                isWatched.collectLatest { isWatched ->
                    do {
                        send(Unit)
                        delay(CLOCK_STEP)
                    } while (isWatched)
                }
            }
            combine(known, rules, clock) { known, rules, _ -> evaluate(known, rules) }.collect { current.value = it }
        }
        combine(rules, isOnScreen, isWatched) { rules, isOnScreen, isWatched ->
            when {
                rules.isOff || isOnScreen == false -> null
                isOnScreen == true && rules.isSelfShared -> Need(rules.interval, reports = true)
                isWatched -> Need(rules.interval, reports = false)
                else -> null
            }
        }.distinctUntilChanged().collectLatest { need ->
            while (need != null) {
                delay(untilNext(lastSentAt, need.interval))
                session.status.first { it == ConnectionStatus.LIVE }
                lastSentAt = now()
                // On its own, so that looking away or at something else doesn't cancel it halfway.
                session.scope.launch(session.confined) { if (need.reports) report() else ask() }
            }
        }
    }

    private fun untilNext(last: Long?, interval: Duration): Duration {
        val passed = last?.let { (now() - it).milliseconds } ?: return Duration.ZERO
        // Negative when the phone's clock was set back.
        return if (passed < Duration.ZERO) Duration.ZERO else (interval - passed).coerceAtLeast(Duration.ZERO)
    }

    private suspend fun report() {
        val newUserInput = hadUserInput.get()
        val asksHistory = wantsHistory && !hasHistory
        if (asksHistory) hasHistory = true
        var isAnswered = false
        try {
            isAnswered = attempt {
                val since = if (asksHistory) -1 else lastUpdateId
                add(session.api.reportPresence(newUserInput, since, historyDays = if (asksHistory) HISTORY_DAYS else 1))
                if (newUserInput) hadUserInput.set(false)
            }
        } finally {
            if (asksHistory && !isAnswered) hasHistory = false
        }
        if (!isAnswered) return
        if (asksHistory) hearJoined()
        // Wanted while this was under way.
        if (wantsHistory && !hasHistory && isOnScreen.value == true) report()
    }

    private suspend fun ask() = attempt { add(session.api.presence()) }

    /** Whether it was answered. */
    private inline fun attempt(request: () -> Unit): Boolean = try {
        request()
        true
    } catch (_: IOException) {
        // What's known gets older, and goes away once it's too old.
        false
    } catch (_: ZulipException) {
        false
    }

    /**
     * Has [lastActive] go back a year, which the web app asks for at every start. It's one report that asks for more, sent once, and
     * not in invisible mode, where a report would give you away. If the session's first report hasn't been sent yet, that one asks.
     * If it fails, the next one does. Only on [ZulipSession.confined].
     */
    suspend fun findHistory() {
        wantsHistory = true
        val realm = session.state.value ?: return
        if (hasHistory || lastUpdateId == -1L || session.status.value != ConnectionStatus.LIVE) return
        if (isOnScreen.value != true || realm.isPresenceOff || !realm.settings.isPresenceShared) return
        lastSentAt = now()
        report()
    }

    /** Who wasn't active in all that time counts from when they joined. */
    private fun hearJoined() {
        val joined = session.state.value?.users.orEmpty().values.filter { !it.isBot && it.isActive }
        hear(joined.mapNotNull { user -> user.joinedAt?.let { user.id to it } })
    }

    /** People were active at these times, in seconds. */
    private fun hear(activeAt: List<Pair<Int, Long>>) {
        val before = lastActive.value
        val later = activeAt.filter { (id, at) -> at > 0 && at > (before[id]?.epochSecond ?: 0) }
        if (later.isNotEmpty()) lastActive.update { it + later.map { (id, at) -> id to Instant.ofEpochSecond(at) } }
    }

    private fun add(update: PresenceUpdate) {
        add(update.presences.mapValues { (_, it) -> Seen(it.activeAt, it.connectedAt, update.serverTimestamp) }, update.serverTimestamp)
        lastUpdateId = update.lastUpdateId
    }

    private fun add(all: PresenceResult) {
        val ids = session.state.value?.users.orEmpty().values.associate { it.email to it.id }
        val people = HashMap<Int, Seen>()
        for ((email, presence) in all.presences) {
            val id = ids[email] ?: continue
            people[id] = seen(id, presence.latest, all.serverTimestamp)
        }
        add(people, all.serverTimestamp)
    }

    private fun add(people: Map<Int, Seen>, serverSeconds: Double) {
        known.update { Known(it.people + people.filterNewer(it), serverSeconds, now()) }
        hear(people.map { (id, seen) -> id to seen.activeAt })
    }

    /** Someone came online, or changed whether they share it. Only on [ZulipSession.confined]. */
    fun hear(event: Event.PresenceChanged) {
        val latest = event.latest ?: return
        val people = mapOf(event.userId to seen(event.userId, latest, event.serverTimestamp))
        known.update { it.copy(people = it.people + people.filterNewer(it)) }
        hear(people.map { (id, seen) -> id to seen.activeAt })
    }

    /** Without what's older than what's known: events can come late, after an answer that was sent later. */
    private fun Map<Int, Seen>.filterNewer(known: Known) = filter { (id, seen) -> seen.toldAt >= (known.people[id]?.toldAt ?: 0.0) }

    /**
     * Someone who went idle moments ago still counts as active for a while. The server
     * then only says when they were connected, so this remembers what it said before.
     */
    private fun seen(userId: Int, latest: ApiPresence.Latest, toldAt: Double) = Seen(
        if (latest.status == ApiPresence.ACTIVE) latest.timestamp else known.value.people[userId]?.activeAt ?: 0,
        latest.timestamp,
        toldAt,
    )

    private fun evaluate(known: Known, rules: Rules): Presence? {
        if (known.receivedAt == null || rules.isOff) return null
        val age = (now() - known.receivedAt).milliseconds
        if (age < Duration.ZERO || age >= rules.offlineAfter) return null
        val serverNow = known.serverSeconds + age.inWholeMilliseconds / 1000.0
        fun isRecent(seconds: Long) = (serverNow - seconds).seconds < rules.offlineAfter
        val present = HashMap<Int, PresenceStatus>()
        for ((id, seen) in known.people) {
            val user = rules.users[id] ?: continue
            when {
                // The server may tell guests about people they can't see.
                user.isBot || user.isInaccessible -> Unit

                isRecent(seen.activeAt) -> present[id] = PresenceStatus.ACTIVE

                isRecent(seen.connectedAt) -> present[id] = PresenceStatus.IDLE
            }
        }
        return Presence(present, rules.selfUserId, rules.isSelfShared)
    }

    private companion object {
        /** How closely a dot follows the clock between two answers. */
        val CLOCK_STEP = 10.seconds

        /** As presence_history_limit_days in the web app's ui_init.js. */
        const val HISTORY_DAYS = 365
    }
}
