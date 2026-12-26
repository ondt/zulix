package dev.ondt.zulix.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.core.model.AccountSetting
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** For the pages with settings that the Zulip account keeps. */
@HiltViewModel
class AccountSettingsViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** Why the last change of each setting failed, by the API's name for it. */
    val errors: StateFlow<Map<String, Throwable>> field = MutableStateFlow(emptyMap())

    /** Shows at once; the session takes it back if the server refuses. */
    fun <T : Any> set(setting: AccountSetting<T>, value: T) {
        errors.update { it - setting.name }
        viewModelScope.launch {
            try {
                session.change(setting, value)
            } catch (e: IOException) {
                errors.update { it + (setting.name to e) }
            } catch (e: ZulipException) {
                errors.update { it + (setting.name to e) }
            }
        }
    }

    fun setForChannel(channelId: Int, kind: ChannelNotification, isOn: Boolean) {
        viewModelScope.launch { session.setChannelNotification(channelId, kind, isOn) }
    }

    fun unmute(userId: Int) {
        viewModelScope.launch { session.setUserMuted(userId, false) }
    }

    fun resetChannel(channelId: Int) {
        viewModelScope.launch { session.resetChannelNotifications(channelId) }
    }
}

/** The account's settings as they are, and what changes one. A setting this server doesn't have gets no row. */
@Stable
class AccountEditor(val settings: UserSettings, val rules: AccountRules, val errors: Map<String, Throwable>, private val onSet: Setter) {
    fun interface Setter {
        fun set(setting: AccountSetting<Any>, value: Any)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> set(setting: AccountSetting<T>, value: T) = onSet.set(setting as AccountSetting<Any>, value)

    fun has(setting: AccountSetting<*>) = settings[setting] != null
}

/** Null until Zulix knows the account, which a page then says. */
@Composable
fun rememberAccountEditor(viewModel: AccountSettingsViewModel): AccountEditor? {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val errors by viewModel.errors.collectAsStateWithLifecycle()
    val state = realm ?: return null
    return remember(state.settings, state.accountRules, errors) {
        AccountEditor(state.settings, state.accountRules, errors, viewModel::set)
    }
}

@Composable
fun AccountEditor.Switch(setting: AccountSetting<Boolean>, title: String, summary: String? = null, isEnabled: Boolean = true) {
    val isOn = settings[setting] ?: return
    GroupSwitch(title, isOn, { set(setting, it) }, summary = summary, isEnabled = isEnabled)
}

/** One of [choices], which a tap shows in a dialog. A value none of them stands for is shown as [other] says. */
@Composable
fun <T : Any> AccountEditor.Choice(
    setting: AccountSetting<T>,
    title: String,
    choices: Map<T, Int>,
    isEnabled: Boolean = true,
    other: @Composable (T) -> String = { it.toString() },
) {
    val value = settings[setting] ?: return
    val all = remember(choices, value) { if (value in choices) choices.keys.toList() else choices.keys + value }.toList()
    DialogChoiceRow(
        title,
        value,
        all,
        { choice -> choices[choice]?.let { stringResource(it) } ?: other(choice) },
        { set(setting, it) },
        isEnabled = isEnabled,
    )
}

/** Under the group of [settings]: why the last change of one of them failed. */
@Composable
fun AccountEditor.Errors(vararg settings: AccountSetting<*>?) =
    PartVisibility(settings.firstNotNullOfOrNull { errors[it?.name] }) { ChangeError(it) }

@Composable
internal fun ChangeError(error: Throwable) =
    GroupNote(stringResource(R.string.setting_error, errorMessage(error)), color = MaterialTheme.colorScheme.error)
