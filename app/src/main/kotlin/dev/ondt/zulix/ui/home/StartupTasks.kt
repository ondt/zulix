package dev.ondt.zulix.ui.home

import android.os.SystemClock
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Task
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.text.NumberFormat

/** What the logged-in session is busy with, for the screens that wait for it. */
class StartupInfo(val running: StateFlow<List<Task>>, val serverAddress: String)

val LocalStartup = staticCompositionLocalOf<StartupInfo?> { null }

/** A task on screen, and whether it has been running for a while. */
private data class ShownTask(val task: Task, val isSlow: Boolean)

/** A task shorter than this never shows, so quick steps don't flicker. */
private const val APPEAR_MS = 150L

/** After this long, a task says it's still going. */
private const val SLOW_MS = 8_000L

/** At most this many lines; past that, the last one counts the rest. */
private const val MAX_LINES = 4

/**
 * Under a loading spinner: what it's waiting for, a muted line per task, in the order they
 * started, each gone when its task ends. Without any to show, [fallback], if any. TalkBack
 * hears of a task when it starts, ends or turns slow, not at every count.
 */
@Composable
fun StartupTasks(fallback: String? = null, modifier: Modifier = Modifier) {
    val info = LocalStartup.current
    val shown = if (info == null) emptyList() else {
        val running by info.running.collectAsStateWithLifecycle()
        rememberShown(running)
    }
    val lines = if (shown.size > MAX_LINES) {
        shown.take(MAX_LINES - 1).map { taskText(it, info!!.serverAddress) } +
            pluralStringResource(R.plurals.task_more, shown.size - MAX_LINES + 1, formatCount(shown.size - MAX_LINES + 1))
    } else shown.map { taskText(it, info!!.serverAddress) }.ifEmpty { listOfNotNull(fallback) }
    val signature = shown.map { it.task.key to it.isSlow }.ifEmpty { fallback }
    val announced = remember(signature) { lines.joinToString("\n") }
    Column(
        modifier.clearAndSetSemantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = announced
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (line in lines) {
            Text(line, color = ZulixTheme.colors.textMuted, style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The tasks of [running] that have run for [APPEAR_MS]. While some run that haven't yet, and
 * none has, the lines shown last stay, rather than leaving a gap between two steps.
 */
@Composable
private fun rememberShown(running: List<Task>): List<ShownTask> {
    val since = remember { HashMap<Any, Long>() }
    var shown by remember { mutableStateOf(emptyList<ShownTask>()) }
    LaunchedEffect(running) {
        val keys = running.map { it.key }.toSet()
        since.keys.retainAll(keys)
        val start = SystemClock.uptimeMillis()
        for (key in keys) since.getOrPut(key) { start }
        while (true) {
            val now = SystemClock.uptimeMillis()
            val visible = running.mapNotNull { task ->
                val age = now - since.getValue(task.key)
                if (age >= APPEAR_MS) ShownTask(task, isSlow = age >= SLOW_MS) else null
            }
            if (visible.isNotEmpty() || running.isEmpty()) shown = visible
            // Wake when the next task appears or turns slow.
            val next = running.flatMap { task ->
                val at = since.getValue(task.key)
                listOf(at + APPEAR_MS, at + SLOW_MS)
            }.filter { it > now }.minOrNull() ?: break
            delay(next - now)
        }
    }
    return shown
}

@Composable
private fun taskText(shown: ShownTask, serverAddress: String): String {
    val slow = shown.isSlow
    return when (val task = shown.task) {
        Task.OpeningSaved -> stringResource(if (slow) R.string.task_opening_saved_slow else R.string.task_opening_saved)
        Task.Connecting -> stringResource(if (slow) R.string.task_connecting_slow else R.string.connecting, serverAddress)
        Task.LoadingAccount -> stringResource(if (slow) R.string.task_loading_account_slow else R.string.task_loading_account)
        is Task.CatchingUp -> when (val changes = task.changes) {
            null -> stringResource(if (slow) R.string.task_catching_up_slow else R.string.task_catching_up)
            1 -> pluralStringResource(R.plurals.task_catching_up_count, 1, formatCount(1))
            else -> pluralStringResource(R.plurals.task_catching_up_progress, changes, formatCount(task.applied), formatCount(changes))
        }
        is Task.LoadingNewMessages -> task.received?.let { pluralStringResource(R.plurals.task_saving_messages, it, formatCount(it)) }
            ?: stringResource(when {
                task.isFirst -> if (slow) R.string.task_loading_recent_slow else R.string.task_loading_recent
                else -> if (slow) R.string.task_loading_new_slow else R.string.task_loading_new
            })
        is Task.LoadingFeed -> stringResource(if (slow) R.string.task_loading_feed_slow else R.string.task_loading_feed)
    }
}

private fun formatCount(count: Int): String = NumberFormat.getIntegerInstance().format(count)
