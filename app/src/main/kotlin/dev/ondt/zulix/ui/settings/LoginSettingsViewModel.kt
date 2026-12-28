package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipPublicApi
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** The passwords and the key are only here: neither saved nor kept once their dialog closes. */
@HiltViewModel
class LoginSettingsViewModel @Inject constructor(
    shown: ShownLogin,
    private val failures: UnseenFailures,
    private val publicApi: ZulipPublicApi,
    private val sessions: SessionManager,
) : ViewModel() {
    private val login = shown.get()
    private val api get() = login.session.api
    val account = login.account
    val realm: StateFlow<RealmState?> = login.session.state

    val password = TextFieldState()
    val newPassword = TextFieldState()

    /** Your API key, once you've confirmed who you are. */
    var shownKey by mutableStateOf<String?>(null)
        private set

    /** Of the open dialog. */
    var request by mutableStateOf(newRequest())
        private set

    /** Whether the server lets you set up two-factor authentication. */
    var hasTwoFactor by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            try {
                hasTwoFactor = publicApi.hasTwoFactorPage(account.realmUrl)
            } catch (_: IOException) {
                // Then the row isn't there, as on most servers.
            }
        }
    }

    private fun newRequest(): ServerRequest = failures.request(viewModelScope, login.session, R.string.unseen_login)

    fun close() {
        request.close()
        request = newRequest()
        // Without the history that a field keeps for undoing.
        for (field in listOf(password, newPassword)) {
            field.edit { replace(0, length, "") }
            field.undoState.clearHistory()
        }
        shownKey = null
    }

    fun changeEmail(email: String) = request.start { sessions.changeEmail(login, email) }

    fun changePassword() {
        val old = password.text.toString()
        val new = newPassword.text.toString()
        request.start { api.changePassword(old, new) }
    }

    /** As the web app does, which asks nothing where nobody has a password. */
    fun showKey() {
        if (realm.value?.accountRules?.hasPasswords != true) {
            shownKey = account.apiKey
            return
        }
        val typed = password.text.toString()
        val asked = request
        asked.start {
            val key = publicApi.fetchApiKey(account.realmUrl, account.email, typed).apiKey
            if (request === asked) shownKey = key
        }
    }

    fun renewKey() = request.start { sessions.renewApiKey(login) }

    fun deactivate() = request.start { api.deactivateSelf() }

    override fun onCleared() = close()
}
