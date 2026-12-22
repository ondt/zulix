package dev.ondt.zulix.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A page that the debug page opens. */
private class DebugPage(
    @param:DrawableRes val icon: Int,
    @param:StringRes val title: Int,
    @param:StringRes val summary: Int,
    val screen: Screen,
)

/** All of them, in order. */
private val Pages = listOf(
    DebugPage(R.drawable.ic_archive, R.string.storage, R.string.storage_summary, Screen.Storage),
    DebugPage(R.drawable.ic_memory, R.string.memory, R.string.memory_summary, Screen.Memory),
    DebugPage(R.drawable.ic_exclamation_circle, R.string.crash_reports, R.string.crash_reports_summary, Screen.CrashReports),
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val options: DebugOptions,
    private val sessions: SessionManager,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val on: StateFlow<Set<DebugOption>> = options.on

    fun set(option: DebugOption, isOn: Boolean) = options.set(option, isOn)

    // It closes this screen, so it can't run in this screen's scope.
    fun resetSavedData() {
        appScope.launch { sessions.resetSavedData() }
    }
}

/** Pages for looking into the app itself, and a switch for each [DebugOption]. It's in every build. */
@Composable
fun DebugScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: DebugViewModel = hiltViewModel()) {
    val on by viewModel.on.collectAsStateWithLifecycle()
    DebugContent(on, onBack, onNavigate, viewModel::set, viewModel::resetSavedData)
}

@Composable
fun DebugContent(
    on: Set<DebugOption>,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onSet: (DebugOption, Boolean) -> Unit,
    onReset: () -> Unit,
) {
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.debug), onBack) {
        for (page in Pages) PageRow(page.icon, stringResource(page.title), stringResource(page.summary)) { onNavigate(page.screen) }
        SectionDivider()

        Section {
            SectionHeading(stringResource(R.string.debug_options))
            for (option in DebugOption.entries) {
                SwitchRow(stringResource(option.title), option in on, { onSet(option, it) }, stringResource(option.summary))
            }
        }
        SectionDivider()

        Section {
            SectionHeading(stringResource(R.string.debug_reset))
            Muted(stringResource(R.string.debug_reset_summary))
            OutlinedButton({ isConfirming = true }) { Text(stringResource(R.string.debug_reset_button)) }
        }
    }
    if (isConfirming) {
        AlertDialog(
            onDismissRequest = { isConfirming = false },
            title = { Text(stringResource(R.string.debug_reset_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.debug_reset_goes))
                    Text(stringResource(R.string.debug_reset_stays))
                    Text(stringResource(R.string.debug_reset_offline))
                }
            },
            confirmButton = {
                TextButton({
                    isConfirming = false
                    onReset()
                }) { Text(stringResource(R.string.debug_reset_confirm)) }
            },
            dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
