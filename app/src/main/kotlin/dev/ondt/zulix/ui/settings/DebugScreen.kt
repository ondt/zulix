package dev.ondt.zulix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.Screen

/** Tools for looking into the app itself, one row each. They're in every build. */
@Composable
fun DebugScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit) = SettingsPage(stringResource(R.string.debug), onBack) {
    PageRow(R.drawable.ic_archive, stringResource(R.string.storage), stringResource(R.string.storage_summary)) {
        onNavigate(Screen.Storage)
    }
}
