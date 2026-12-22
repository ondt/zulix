package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.ui.Screen
import javax.inject.Inject

@HiltViewModel
class DebugViewModel @Inject constructor(private val options: DebugOptions) : ViewModel() {
    val testNotification = options.testNotification

    fun setTestNotification(isOn: Boolean) = options.setTestNotification(isOn)
}

/** Tools for looking into the app itself, one row each, and options that help with it. They're in every build. */
@Composable
fun DebugScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: DebugViewModel = hiltViewModel()) {
    val testNotification by viewModel.testNotification.collectAsStateWithLifecycle()
    DebugContent(testNotification, onBack, onNavigate, viewModel::setTestNotification)
}

@Composable
fun DebugContent(testNotification: Boolean, onBack: () -> Unit, onNavigate: (Screen) -> Unit, onSetTestNotification: (Boolean) -> Unit) =
    SettingsPage(stringResource(R.string.debug), onBack) {
        PageRow(R.drawable.ic_archive, stringResource(R.string.storage), stringResource(R.string.storage_summary)) {
            onNavigate(Screen.Storage)
        }
        SectionDivider()

        Section {
            SectionHeading(stringResource(R.string.debug_options))
            SwitchRow(
                stringResource(R.string.debug_test_notification),
                testNotification,
                onSetTestNotification,
                summary = stringResource(R.string.debug_test_notification_summary),
            )
        }
    }
