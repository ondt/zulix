package dev.ondt.zulix.ui.settings

import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.SettingsReset
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import javax.inject.Inject

@HiltViewModel
class SettingsResetViewModel @Inject constructor(private val settings: SettingsReset) : ViewModel() {
    fun reset() = settings.start()
}

/** "Reset all settings". Its question never gets a "Don't ask again", which the reset would take back. */
@Composable
internal fun ResetSettingsRow(onReset: () -> Unit, hasOtherIcon: Boolean, hasSeveralOrganizations: Boolean, showsDebug: Boolean) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Group {
        GroupRow(
            stringResource(R.string.settings_reset),
            icon = R.drawable.ic_symbol_restart_alt,
            summary = stringResource(R.string.settings_reset_summary),
            onClick = { isAsking = true },
        )
    }
    if (!isAsking) return
    ConfirmDialog(
        stringResource(R.string.settings_reset_title),
        stringResource(R.string.reset),
        {
            isAsking = false
            onReset()
            Toast.makeText(context, R.string.settings_reset_done, Toast.LENGTH_SHORT).show()
        },
        { isAsking = false },
        isDestructive = true,
    ) {
        Text(stringResource(if (hasSeveralOrganizations) R.string.settings_reset_goes_all else R.string.settings_reset_goes))
        if (hasOtherIcon) Text(stringResource(R.string.settings_reset_icon))
        Text(stringResource(if (showsDebug) R.string.settings_reset_stays_debug else R.string.settings_reset_stays))
    }
}
