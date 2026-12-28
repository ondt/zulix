package dev.ondt.zulix.ui.settings

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.data.debug.ConnectionEntry
import dev.ondt.zulix.data.debug.ConnectionEntry.What
import dev.ondt.zulix.data.debug.DebugLogs
import dev.ondt.zulix.data.debug.Simulation
import dev.ondt.zulix.ui.components.GroupNote
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ConnectionLogViewModel @Inject constructor(private val logs: DebugLogs) : ViewModel() {
    /** Oldest first, or null until read. */
    val entries: StateFlow<List<ConnectionEntry>?> =
        logs.connection.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun clear() {
        viewModelScope.launch { logs.connection.clear() }
    }
}

/** From Debug: when Zulix connected, lost the connection and caught up, and how long each took. */
@Composable
fun ConnectionLogScreen(onBack: () -> Unit, viewModel: ConnectionLogViewModel = hiltViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    ConnectionLogContent(entries, onBack, viewModel::clear)
}

@Composable
fun ConnectionLogContent(entries: List<ConnectionEntry>?, onBack: () -> Unit, onClear: () -> Unit) {
    val resources = LocalResources.current
    val copy = entries?.takeIf { it.isNotEmpty() }?.let { all ->
        { resources: Resources -> logText(all, { it.at }, resources::title, resources::details) }
    }
    LogPage(stringResource(R.string.connection_log), onBack, copy, onClear.takeUnless { entries.isNullOrEmpty() }) {
        item { GroupNote(stringResource(R.string.connection_log_note)) }
        if (entries == null) return@LogPage
        if (entries.isEmpty()) item { GroupNote(stringResource(R.string.log_empty)) }
        logRows(entries, { it.at }) { entry, shapes -> LogRow(entry.at, resources.title(entry), resources.details(entry), shapes) }
    }
}

private fun Resources.title(entry: ConnectionEntry): String = when (entry.what) {
    What.OPENED_SAVED -> getString(R.string.connection_opened_saved)
    What.OPENED_WITHOUT_SAVED -> getString(R.string.connection_opened_without_saved)
    What.REGISTERED -> getString(R.string.connection_registered)
    What.CONNECTED -> getString(R.string.connection_connected)
    What.RESUMED -> getString(R.string.connection_resumed)
    What.COULD_NOT_CONNECT -> getString(R.string.connection_failed, trouble(entry.trouble ?: Trouble.OTHER, entry.httpStatus))
    What.LOST -> getString(R.string.connection_lost, trouble(entry.trouble ?: Trouble.OTHER, entry.httpStatus))
    What.QUEUE_EXPIRED -> getString(R.string.connection_queue_expired)
    What.EARLIER_QUEUE_EXPIRED -> getString(R.string.connection_earlier_queue_expired)
    What.CHANGES_APPLIED -> (entry.count ?: 0).let { getQuantityString(R.plurals.connection_changes, it, it) }
    What.MESSAGES_CAUGHT_UP -> (entry.count ?: 0).let { getQuantityString(R.plurals.connection_messages, it, it) }
    What.CLOSED -> getString(R.string.connection_closed)
    What.ON_SCREEN -> getString(R.string.connection_on_screen)
    What.OFF_SCREEN -> getString(R.string.connection_off_screen)
    What.ON_WIFI -> getString(R.string.connection_wifi)
    What.ON_MOBILE_DATA -> getString(R.string.connection_mobile)
    What.ON_OTHER_NETWORK -> getString(R.string.connection_other_network)
    What.NO_NETWORK -> getString(R.string.connection_no_network)
    What.NETWORK_BLOCKED -> getString(R.string.connection_blocked)
    What.SIMULATING -> getString(R.string.connection_simulating)
    What.NOT_RECORDED -> getString(R.string.log_not_recorded)
}

private fun Resources.details(entry: ConnectionEntry): List<String> = listOfNotNull(
    if (entry.what == What.SIMULATING) getString((entry.simulation ?: Simulation.NORMAL).title) else null,
    entry.took?.let {
        val text = when (entry.what) {
            What.CONNECTED, What.RESUMED -> R.string.log_after
            What.COULD_NOT_CONNECT, What.LOST -> R.string.connection_request_open
            else -> R.string.log_took
        }
        getString(text, duration(it))
    },
    entry.count?.takeIf { entry.what == What.RESUMED && it > 0 }?.let { getQuantityString(R.plurals.connection_changes_at_once, it, it) },
    entry.failures?.takeIf { it > 0 }?.let { getQuantityString(R.plurals.connection_failures, it, it) },
)
