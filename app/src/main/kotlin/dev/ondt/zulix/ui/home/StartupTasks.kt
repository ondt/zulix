package dev.ondt.zulix.ui.home

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.LocalDebugOptions
import kotlinx.coroutines.flow.StateFlow
import java.text.NumberFormat

/** What the logged-in session is busy with, for the screens that wait for it. */
class StartupInfo(val running: StateFlow<List<Task>>, val serverAddress: String)

val LocalStartup = staticCompositionLocalOf<StartupInfo?> { null }

/** At most this many lines; past that, the last one counts the rest. */
private const val MAX_LINES = 4

private val LineGap = 4.dp

/** The height of [StartupTasks] with as many lines as it can have. */
@Composable
fun startupTasksRoom(): Dp {
    val line = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    return line * MAX_LINES + LineGap * (MAX_LINES - 1)
}

/**
 * Under a loading spinner: what it's waiting for, a muted line per task, in the order they
 * started, each from when its task starts until it ends. Only with [DebugOption.LOADING_STEPS] on.
 * Without any to show, [fallback], if any. TalkBack doesn't read these: what's around them says "Loading" as a whole, by
 * [loadingSemantics], and nothing is announced as steps come and go.
 */
@Composable
fun StartupTasks(fallback: String? = null, modifier: Modifier = Modifier) {
    val info = LocalStartup.current.takeIf { DebugOption.LOADING_STEPS in LocalDebugOptions.current }
    val running = if (info == null) emptyList() else info.running.collectAsStateWithLifecycle().value
    val lines = if (running.size > MAX_LINES) {
        running.take(MAX_LINES - 1).map { taskText(it, info!!.serverAddress) } +
            pluralStringResource(R.plurals.task_more, running.size - MAX_LINES + 1, formatCount(running.size - MAX_LINES + 1))
    } else {
        running.map { taskText(it, info!!.serverAddress) }.ifEmpty { listOfNotNull(fallback) }
    }
    Column(
        modifier.clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(LineGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (line in lines) {
            Text(
                line,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A loading spinner and what's under it, as TalkBack reads them: one node that says "Loading". */
@Composable
fun Modifier.loadingSemantics(): Modifier {
    val loading = stringResource(R.string.loading)
    return clearAndSetSemantics { contentDescription = loading }
}

@Composable
private fun taskText(task: Task, serverAddress: String): String = when (task) {
    Task.OpeningSaved -> stringResource(R.string.task_opening_saved)

    Task.Connecting -> stringResource(R.string.connecting, serverAddress)

    is Task.LoadingAccount -> when (task.phase) {
        null -> stringResource(R.string.task_loading_account)

        Task.LoadingAccount.Phase.Waiting -> stringResource(R.string.task_account_waiting, serverAddress)

        Task.LoadingAccount.Phase.Downloading -> {
            val context = LocalContext.current
            val received = Formatter.formatShortFileSize(context, task.received)
            task.total?.let { stringResource(R.string.task_account_downloading_of, received, Formatter.formatShortFileSize(context, it)) }
                ?: stringResource(R.string.task_account_downloading, received)
        }

        Task.LoadingAccount.Phase.Reading -> stringResource(R.string.task_account_reading)
    }

    is Task.CatchingUp -> when (val changes = task.changes) {
        null -> stringResource(R.string.task_catching_up)
        1 -> pluralStringResource(R.plurals.task_catching_up_count, 1, formatCount(1))
        else -> pluralStringResource(R.plurals.task_catching_up_progress, changes, formatCount(task.applied), formatCount(changes))
    }

    is Task.LoadingNewMessages -> task.received?.let { pluralStringResource(R.plurals.task_saving_messages, it, formatCount(it)) }
        ?: stringResource(if (task.isFirst) R.string.task_loading_recent else R.string.task_loading_new)

    is Task.LoadingFeed -> stringResource(R.string.task_loading_feed)
}

private fun formatCount(count: Int): String = NumberFormat.getIntegerInstance().format(count)
