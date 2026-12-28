package dev.ondt.zulix.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.untilAnswered
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.home.loadingSemantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/**
 * Something to show that [request] fetches from the server: for a screen or a sheet of its own.
 * For what a button asks, there's [ServerRequest]. Messages come from the message store, and what
 * the account's state has is in the session, so neither needs this.
 *
 * Make it in a view model, with its [scope], and it stays as the screen turns. What it has got is
 * never replaced by an error. If the server couldn't be reached and nothing shows yet, it asks
 * again by itself once [status] says the connection is back. [ServerContentView] shows it.
 */
@Stable
class ServerContent<T : Any>(
    private val scope: CoroutineScope,
    private val status: StateFlow<ConnectionStatus>,
    initial: T? = null,
    /** Gives what shows a moment later, once the server is done with all of it, or null if it was already. */
    private val finish: suspend (T) -> T? = { null },
    private val request: suspend () -> T,
) {
    /** What the server sent last, or null until it has. */
    var value by mutableStateOf(initial)
        private set

    /** Why the last try failed. With a [value] it stays until a later try works, without one until the next try. */
    var error by mutableStateOf<Throwable?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set

    /** Whether any try has failed. */
    var hasFailed by mutableStateOf(false)
        private set

    /** Whether there's something to show, if only why there's nothing. */
    val isAnswered: Boolean get() = value != null || error != null

    private var job: Job? = null

    /** Fetches it, unless that was started before. */
    fun start() {
        if (job == null) load()
    }

    /** Fetches it, again if it's there already. */
    fun load() {
        job?.cancel()
        job = scope.launch {
            try {
                value = if (value == null) status.untilAnswered(::fail, ::ask) else ask()
                error = null
                isLoading = false
            } catch (e: IOException) {
                return@launch fail(e)
            } catch (e: ZulipException) {
                return@launch fail(e)
            }
            try {
                value?.let { finish(it) }?.let { value = it }
            } catch (_: IOException) {
                // What there is stays.
            } catch (_: ZulipException) {
            }
        }
    }

    /** Drops what shows, because it's gone or no longer yours to see, and asks the server about it. */
    fun startOver() {
        value = null
        load()
    }

    private suspend fun ask(): T {
        if (value == null) error = null
        isLoading = true
        return request()
    }

    private fun fail(e: Throwable) {
        error = e
        hasFailed = true
        isLoading = false
    }

    /** It won't show anymore, so there's no use in going on. */
    fun close() {
        job?.cancel()
    }
}

/**
 * Shows [from] with [content] once it's there, and starts fetching it. Until then there's a spinner,
 * or why it failed and a way to try again, with [failure] saying what failed if that isn't clear.
 * If only a later try fails, a line below the content says so, where nothing moves for it. A sheet as
 * low as its content is [isCompact].
 */
@Composable
fun <T : Any> ServerContentView(
    from: ServerContent<T>,
    modifier: Modifier = Modifier,
    failure: String? = null,
    isCompact: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    LaunchedEffect(from) { from.start() }
    val value = from.value
    val error = from.error
    when {
        value != null -> AboveNote(modifier, { content(value) }) {
            if (error != null) {
                Box(if (isCompact) Modifier else Modifier.navigationBarsPadding()) {
                    RefreshFailed(error, from::load, isRetrying = from.isLoading)
                }
            }
        }

        error == null -> LoadingSpinner(modifier, isSlow = from.hasFailed)

        isCompact -> Column(modifier.padding(horizontal = if (LocalIsOnSheet.current) SheetMargin else 20.dp, vertical = 4.dp)) {
            if (failure != null) Text(failure, color = MaterialTheme.colorScheme.error)
            Text(
                errorMessage(error),
                Modifier.padding(top = 4.dp),
                color = if (failure == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextAction(stringResource(R.string.retry), from::load, Modifier.padding(vertical = 8.dp).align(Alignment.End))
        }

        else -> EmptyState(
            R.drawable.ic_symbol_error,
            failure ?: errorMessage(error),
            modifier,
            text = if (failure == null) null else errorMessage(error),
            action = stringResource(R.string.retry),
            onAction = from::load,
        )
    }
}

/**
 * [content] with [note] below it, for which it leaves room. A column with a weight on [content] would do the same, but
 * inside something that scrolls, where the height has no limit, a column gives what has a weight no height at all.
 */
@Composable
private fun AboveNote(modifier: Modifier, content: @Composable () -> Unit, note: @Composable () -> Unit) = Layout(
    {
        Column { content() }
        Column { note() }
    },
    modifier,
) { (above, below), constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val noteNow = below.measure(loose)
    val contentNow = above.measure(loose.offset(vertical = -noteNow.height))
    val width = constraints.constrainWidth(maxOf(contentNow.width, noteNow.width))
    layout(width, constraints.constrainHeight(contentNow.height + noteNow.height)) {
        contentNow.placeRelative(0, 0)
        noteNow.placeRelative(0, contentNow.height)
    }
}

/**
 * Unless it's sure to be [isSlow], nothing shows at first: most answers take a moment, and a
 * spinner would flash. TalkBack reads it and what's [below] it as "Loading".
 */
@Composable
fun LoadingSpinner(modifier: Modifier = Modifier, isSlow: Boolean = false, below: @Composable () -> Unit = {}) {
    var isShown by remember { mutableStateOf(isSlow) }
    LaunchedEffect(Unit) {
        delay(SPINNER_DELAY)
        isShown = true
    }
    Column(
        modifier.loadingSemantics(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isShown) {
            WhileAwake { CenteredLoadingIndicator() }
            below()
        }
    }
}

private val SPINNER_DELAY = 250.milliseconds

/** What shows couldn't be fetched again, so it may be out of date. */
@Composable
fun RefreshFailed(error: Throwable, onRetry: () -> Unit, isRetrying: Boolean = false) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        errorMessage(error),
        Modifier.weight(1f),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    RequestButton(stringResource(R.string.retry), isRetrying, onRetry)
}
