package dev.ondt.zulix.ui.home

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.core.session.Task.LoadingAccount.Phase
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.StoreException
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.home.LoadingError.Kind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import java.security.cert.CertificateException
import java.text.NumberFormat
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeMark

/** What the logged-in session is busy with, for the screens that wait for it. */
class StartupInfo(
    val running: StateFlow<List<Task>>,
    val since: (Task) -> TimeMark?,
    val hasAnswered: StateFlow<Boolean>,
    val errors: Flow<LoadingError?>,
    val serverAddress: String,
)

val LocalStartup = staticCompositionLocalOf<StartupInfo?> { null }

/** Why the last try to connect failed. [retryAt] is when the next one starts or started, where the server asked for a pause. */
data class LoadingError(val error: Throwable, val kind: Kind, val retryAt: TimeMark? = null) {
    enum class Kind { OFFLINE, UNREACHABLE, BROKEN, NOT_SECURE, RATE_LIMITED, SERVER_ERROR, REJECTED, INVALID, DATABASE, OTHER }

    companion object {
        fun of(error: Throwable, isOnline: Boolean = true, retryAt: TimeMark? = null) = LoadingError(
            error,
            if (error is StoreException) {
                Kind.DATABASE
            } else {
                when (Trouble.of(error, isOnline)) {
                    Trouble.NO_NETWORK -> Kind.OFFLINE

                    Trouble.TIMEOUT, Trouble.NOT_FOUND, Trouble.UNREACHABLE -> Kind.UNREACHABLE

                    Trouble.BROKEN -> Kind.BROKEN

                    Trouble.NOT_SECURE -> Kind.NOT_SECURE

                    Trouble.SERVER_BUSY -> when ((error as ZulipException).httpStatus) {
                        429 -> Kind.RATE_LIMITED
                        in 500..599 -> Kind.SERVER_ERROR
                        else -> Kind.REJECTED
                    }

                    Trouble.SERVER_ERROR -> Kind.SERVER_ERROR

                    Trouble.REFUSED -> Kind.REJECTED

                    Trouble.UNREADABLE -> Kind.INVALID

                    Trouble.OTHER -> Kind.OTHER
                }
            },
            retryAt,
        )
    }
}

/**
 * Why nothing has loaded yet, or null while a try is under way that may work: the first one, one whose answer is arriving,
 * and the one that a returning network starts. Where the server answers after an error, that stays for [ERROR_LINGER]:
 * most often the app shows right after, and another text would only flash.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun ZulipSession.loadingErrors(): Flow<LoadingError?> = connectionError.transformLatest { error ->
    if (error == null) {
        delay(ERROR_LINGER)
        return@transformLatest emit(null)
    }
    val known = LoadingError.of(error, retryAt = retryAt)
    val isArriving = running.map { tasks ->
        tasks.any { it is Task.LoadingAccount && (it.phase == Phase.Downloading || it.phase == Phase.Reading) }
    }.distinctUntilChanged()
    var isOver = false
    var wasOffline = false
    emitAll(
        combine(online, isArriving, ::Pair).transformLatest { (isOnline, isArriving) ->
            when {
                isOver || isArriving -> {
                    isOver = true
                    delay(ERROR_LINGER)
                    emit(null)
                }

                !isOnline -> {
                    val offline = LoadingError.of(error, isOnline = false, known.retryAt)
                    wasOffline = offline.kind == LoadingError.Kind.OFFLINE
                    emit(offline)
                }

                wasOffline -> {
                    isOver = true
                    emit(null)
                }

                else -> emit(known)
            }
        },
    )
}

/**
 * The text of a loading screen, each value on a line of its own: [title] says what happens. Below it is [server], cut in the
 * middle where it's too long, or a [note], cut at its end. With [DebugOption.LOADING_STEPS] on, [details] follow. That's never
 * more than [MOST_LINES].
 */
private data class LoadingLines(
    val title: String,
    val server: String? = null,
    val note: String? = null,
    val details: List<String> = emptyList(),
)

/**
 * All texts for what's under way. A step that has taken [seconds] says so, where that tells something. Until the server
 * [hasAnswered], a request is only an attempt to connect.
 */
private fun Context.linesOf(task: Task, server: String, hasAnswered: Boolean, seconds: Int): LoadingLines {
    val time = getString(R.string.duration_seconds, formatCount(seconds)).takeIf { seconds > 0 }

    fun account(vararg details: String?) = LoadingLines(getString(R.string.loading_account), details = details.filterNotNull())
    fun messages(vararg details: String?) = LoadingLines(getString(R.string.loading_messages), details = details.filterNotNull())
    // Between two tries, there's no time to tell.
    if (!hasAnswered && task.isRequest) return connecting(server, time.takeIf { task != Task.LoadingAccount() })
    return when (task) {
        Task.OpeningSaved -> LoadingLines(getString(R.string.loading_opening_database))

        Task.Connecting -> connecting(server, time)

        is Task.LoadingAccount -> when (task.phase) {
            // Between two tries. The next one, such as when a network returns, says at once what it does.
            null -> account()

            Phase.Waiting -> account(getString(R.string.step_waiting), time)

            Phase.Downloading -> {
                val received = Formatter.formatShortFileSize(this, task.received)
                account(
                    task.total?.let { getString(R.string.step_downloaded_of, received, Formatter.formatShortFileSize(this, it)) }
                        ?: getString(R.string.step_downloaded, received),
                )
            }

            Phase.Reading -> account(getString(R.string.step_decoding))
        }

        is Task.CatchingUp -> messages(
            getString(R.string.step_syncing),
            task.changes?.let { getString(R.string.step_count_of, formatCount(task.applied), formatCount(it)) },
        )

        is Task.LoadingNewMessages -> messages(
            task.received?.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.step_saving_messages, it, formatCount(it)) }
                ?: getString(if (task.isFirst) R.string.step_downloading_recent else R.string.step_downloading_new),
        )

        is Task.LoadingFeed -> messages(
            HomeView.entries.find { it.narrow == task.narrow }?.let { getString(R.string.step_downloading_view, getString(it.title)) }
                ?: getString(R.string.step_downloading_messages),
        )
    }
}

/** Whether it's waiting for an answer, rather than working with one or with what's saved. */
private val Task.isRequest
    get() = when (this) {
        Task.OpeningSaved -> false
        Task.Connecting, is Task.LoadingFeed -> true
        is Task.LoadingAccount -> phase == null || phase == Phase.Waiting
        is Task.CatchingUp -> changes == null
        is Task.LoadingNewMessages -> received == null
    }

private fun Context.connecting(server: String, time: String?) =
    LoadingLines(getString(R.string.loading_connecting), server, details = listOfNotNull(time))

/** All texts for errors. [secondsLeft] is how long until the next try, where the server asked for a pause. */
private fun Context.linesOf(failure: LoadingError, server: String, secondsLeft: Int): LoadingLines {
    val error = failure.error
    val pause = when {
        failure.retryAt == null -> null
        secondsLeft > 0 -> getString(R.string.loading_retrying_in, getString(R.string.duration_seconds, formatCount(secondsLeft)))
        else -> getString(R.string.loading_retrying)
    }
    val status = (error as? ZulipException)?.let { getString(R.string.step_http, it.httpStatus) }

    fun atServer(@StringRes title: Int, detail: String?) =
        LoadingLines(getString(title), server.takeIf { pause == null }, note = pause, details = listOfNotNull(detail))
    return when (failure.kind) {
        Kind.OFFLINE -> LoadingLines(getString(R.string.waiting_for_network), details = listOf(networkDetail(error)))

        Kind.UNREACHABLE -> atServer(R.string.loading_unreachable, networkDetail(error))

        Kind.BROKEN -> atServer(R.string.loading_broken, networkDetail(error))

        Kind.NOT_SECURE -> atServer(R.string.loading_not_secure, networkDetail(error))

        Kind.RATE_LIMITED -> atServer(R.string.loading_rate_limited, status)

        Kind.SERVER_ERROR -> atServer(R.string.loading_server_error, status)

        // Without a message from the server, the status is all there is to say.
        Kind.REJECTED -> if (pause != null || (error is ZulipException && error.code == "HTTP_${error.httpStatus}")) {
            atServer(R.string.loading_rejected, status)
        } else {
            LoadingLines(getString(R.string.loading_rejected), note = error.firstLine, details = listOfNotNull(status))
        }

        Kind.INVALID -> atServer(R.string.loading_invalid, status)

        Kind.DATABASE -> LoadingLines(
            getString(R.string.loading_database_error),
            details = listOf((error.cause ?: error).javaClass.simpleName),
        )

        Kind.OTHER -> LoadingLines(
            getString(R.string.loading_other_error),
            note = error.firstLine,
            details = listOf(error.javaClass.simpleName),
        )
    }
}

/** What went wrong on the way to the server, in a few technical words. */
internal fun Context.networkDetail(error: Throwable) = when (Trouble.of(error)) {
    Trouble.TIMEOUT -> getString(R.string.step_timeout)

    Trouble.NOT_FOUND -> getString(R.string.trouble_not_found)

    Trouble.UNREACHABLE -> getString(R.string.step_no_tcp)

    Trouble.NOT_SECURE -> when {
        error.isAboutCertificate -> getString(R.string.step_certificate)
        error is SSLHandshakeException -> getString(R.string.step_handshake)
        else -> error.javaClass.simpleName
    }

    else -> error.javaClass.simpleName
}

private val Throwable.firstLine get() = message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()

private val Throwable.isAboutCertificate
    get() = this is SSLPeerUnverifiedException || generateSequence(this) { it.cause }.take(MAX_CAUSES).any { it is CertificateException }

/**
 * Under a loading indicator: what a session with nothing to show is doing, or its [error]. While [hasState], only
 * messages are missing.
 *
 * TalkBack reads only errors. What's around the text says "Loading" as a whole, by [loadingSemantics], and nothing is
 * announced as the steps come and go.
 */
@Composable
fun LoadingText(
    running: List<Task>,
    since: (Task) -> TimeMark?,
    hasAnswered: Boolean,
    serverAddress: String,
    hasState: Boolean,
    error: LoadingError?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val task = running.leading()
    val lines = when {
        error != null -> context.linesOf(error, serverAddress, secondsUntil(error.retryAt))
        task != null -> context.linesOf(task, serverAddress, hasAnswered, secondsSince(since(task)))
        hasState -> LoadingLines(stringResource(R.string.loading_messages))
        else -> null // between two steps, or before the first
    }
    // Without the seconds left, which would change what TalkBack is reading.
    val read = error?.let { listOfNotNull(lines?.title, lines?.server ?: lines?.note.takeIf { _ -> it.retryAt == null }).joinToString() }
    Lines(lines, read, modifier)
}

/** The same steps where a tab waits for its messages, only with [DebugOption.LOADING_STEPS] on: the indicator alone says enough there. */
@Composable
fun StartupSteps(modifier: Modifier = Modifier) {
    val info = LocalStartup.current ?: return
    if (DebugOption.LOADING_STEPS !in LocalDebugOptions.current) return
    val running by info.running.collectAsStateWithLifecycle()
    val hasAnswered by info.hasAnswered.collectAsStateWithLifecycle()
    val error by info.errors.collectAsStateWithLifecycle(null)
    val context = LocalContext.current
    val lines = error?.let { context.linesOf(it, info.serverAddress, secondsUntil(it.retryAt)) }
        ?: running.leading()?.let { context.linesOf(it, info.serverAddress, hasAnswered, secondsSince(info.since(it))) }
    Lines(lines, read = null, modifier)
}

/** The task that the others wait for. Once the account is there, the missed changes come before new messages, and those before a feed's. */
private fun List<Task>.leading(): Task? = minByOrNull {
    when (it) {
        Task.OpeningSaved, Task.Connecting -> 0

        // Without a phase, it's between two tries, and what the next one does first comes before it.
        is Task.LoadingAccount -> 1

        is Task.CatchingUp -> 2

        is Task.LoadingNewMessages -> 3

        is Task.LoadingFeed -> 4
    }
}

/** Each value on a line that never wraps. The room of all lines there can be is always kept, so that nothing moves as they change. */
@Composable
private fun Lines(lines: LoadingLines?, read: String?, modifier: Modifier = Modifier) {
    val hasDetails = DebugOption.LOADING_STEPS in LocalDebugOptions.current
    val rest = lines?.server ?: lines?.note
    val below = listOfNotNull(rest) + lines?.details.orEmpty().takeIf { hasDetails }.orEmpty()
    // Digits of equal width, so that the text stands still while they change.
    val small = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    Column(
        modifier.clearAndSetSemantics { if (read != null) contentDescription = read },
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Line(lines?.title.orEmpty(), MaterialTheme.typography.bodyMedium)
        repeat((if (hasDetails) MOST_LINES else MOST_LINES - 1) - 1) { index ->
            val isServer = index == 0 && lines?.server != null
            Line(below.getOrNull(index).orEmpty(), small, if (isServer) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Line(text: String, style: TextStyle, overflow: TextOverflow = TextOverflow.Ellipsis) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = 1, softWrap = false, overflow = overflow)

@Composable
private fun secondsSince(mark: TimeMark?): Int = elapsedAt(mark)?.inWholeSeconds?.toInt() ?: 0

@Composable
private fun secondsUntil(mark: TimeMark?): Int =
    elapsedAt(mark)?.let { ceil(-it.toDouble(DurationUnit.SECONDS)).toInt().coerceAtLeast(0) } ?: 0

/** The time since [mark], or until it if negative, whenever another second of it is over. */
@Composable
private fun elapsedAt(mark: TimeMark?): Duration? {
    if (mark == null) return null
    var elapsed by remember(mark) { mutableStateOf(mark.elapsedNow()) }
    LaunchedEffect(mark) {
        while (true) {
            elapsed = mark.elapsedNow()
            delay(1000 - elapsed.inWholeMilliseconds.mod(1000L))
        }
    }
    return elapsed
}

/** A loading spinner and what's under it, as TalkBack reads them: one node that says "Loading". */
@Composable
fun Modifier.loadingSemantics(): Modifier {
    val loading = stringResource(R.string.loading)
    return clearAndSetSemantics { contentDescription = loading }
}

private fun formatCount(count: Int): String = NumberFormat.getIntegerInstance().format(count)

/** With [DebugOption.LOADING_STEPS] on. Without, it's one less. */
private const val MOST_LINES = 3

private val ERROR_LINGER = 1.seconds

/** Causes can form a circle. */
private const val MAX_CAUSES = 8
