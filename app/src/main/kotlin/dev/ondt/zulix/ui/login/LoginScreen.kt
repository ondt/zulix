package dev.ondt.zulix.ui.login

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ExternalAuthMethod
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.data.LoginException
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import dev.ondt.zulix.ui.theme.textFieldColors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class LoginUiState(val server: ServerSettings? = null, val isBusy: Boolean = false, val error: Throwable? = null)

@HiltViewModel
class LoginViewModel @Inject constructor(private val logins: LoginRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    /** A login page to open in the browser, without its existing logins if [isPrivate]. */
    data class LoginPage(val url: Uri, val isPrivate: Boolean)

    private val _pages = Channel<LoginPage>(Channel.BUFFERED)
    val pages = _pages.receiveAsFlow()

    fun findServer(typed: String) = attempt {
        val server = logins.findServer(typed)
        _uiState.update { it.copy(server = server) }
    }

    fun logInWithPassword(username: String, password: String) {
        val server = _uiState.value.server ?: return
        attempt { logins.logInWithPassword(server, username.trim(), password) }
    }

    fun logInWithApiKey(email: String, apiKey: String) {
        val server = _uiState.value.server ?: return
        attempt { logins.logInWithApiKey(server, email, apiKey) }
    }

    fun logInWithBrowser(method: ExternalAuthMethod, isPrivate: Boolean) {
        val server = _uiState.value.server ?: return
        attempt { _pages.send(LoginPage(logins.startBrowserLogin(server, method), isPrivate)) }
    }

    fun onBrowserResult(redirect: Uri?) {
        if (LoginRepository.isLoginRedirect(redirect)) attempt { logins.finishBrowserLogin(redirect!!) }
    }

    fun onNoBrowser(message: String) = _uiState.update { it.copy(error = LoginException(message)) }

    fun changeServer() {
        _uiState.value = LoginUiState()
    }

    private fun attempt(action: suspend () -> Unit) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            val error = try {
                action()
                null
            } catch (e: IOException) {
                e
            } catch (e: ZulipException) {
                e
            } catch (e: LoginException) {
                e
            }
            _uiState.update { it.copy(isBusy = false, error = error) }
        }
    }
}

@Composable
fun LoginScreen(wasRevoked: Boolean, redirect: Uri?, onRedirectHandled: () -> Unit, viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // An auth tab hands the result straight back to this app. Browsers without one redirect to
    // zulip://, which arrives as [redirect], and Android may ask which Zulip app should take it.
    val browser = rememberLauncherForActivityResult(AuthTabIntent.AuthenticateUserResultContract()) {
        viewModel.onBrowserResult(it.resultUri)
    }
    val noBrowser = stringResource(R.string.login_no_browser)
    LaunchedEffect(viewModel) {
        viewModel.pages.collect { page ->
            try {
                AuthTabIntent.Builder().setEphemeralBrowsingEnabled(page.isPrivate).build().launch(browser, page.url, "zulip")
            } catch (_: ActivityNotFoundException) {
                viewModel.onNoBrowser(noBrowser)
            }
        }
    }
    LaunchedEffect(redirect) {
        if (redirect != null) {
            viewModel.onBrowserResult(redirect)
            onRedirectHandled()
        }
    }
    val context = LocalContext.current
    val canBrowsePrivately = remember(context) {
        CustomTabsClient.getPackageName(context, null)?.let { CustomTabsClient.isEphemeralBrowsingSupported(context, it) } == true
    }
    LoginContent(
        state,
        wasRevoked,
        canBrowsePrivately,
        viewModel::findServer,
        viewModel::logInWithBrowser,
        viewModel::logInWithPassword,
        viewModel::logInWithApiKey,
        viewModel::changeServer,
    )
}

@Composable
fun LoginContent(
    state: LoginUiState,
    wasRevoked: Boolean,
    canBrowsePrivately: Boolean,
    onFindServer: (String) -> Unit,
    onBrowser: (ExternalAuthMethod, isPrivate: Boolean) -> Unit,
    onPassword: (String, String) -> Unit,
    onApiKey: (String, String) -> Unit,
    onChangeServer: () -> Unit,
) = Surface(color = ZulixTheme.colors.background) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.server == null) {
                ServerStep(state, wasRevoked, onFindServer)
            } else {
                MethodStep(state, state.server, canBrowsePrivately, onBrowser, onPassword, onApiKey, onChangeServer)
            }
        }
    }
}

@Composable
private fun Problem(state: LoginUiState) {
    state.error?.let { Text(if (it is LoginException) it.message!! else errorMessage(it), color = ZulixTheme.colors.error) }
}

@Composable
private fun ServerStep(state: LoginUiState, wasRevoked: Boolean, onFindServer: (String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    fun submit() {
        if (address.isNotBlank()) onFindServer(address)
    }
    Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineMedium)
    if (wasRevoked && state.error == null) Text(stringResource(R.string.login_revoked))
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.login_server)) }, placeholder = { Text(stringResource(R.string.login_server_hint)) },
        singleLine = true, isError = state.error != null, colors = textFieldColors(),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { submit() }),
    )
    Problem(state)
    Button(
        ::submit,
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = address.isNotBlank() && !state.isBusy,
        colors = filledButtonColors(),
    ) {
        if (state.isBusy) {
            CircularProgressIndicator(Modifier.size(20.dp), LocalContentColor.current, strokeWidth = 2.dp)
        } else {
            Text(stringResource(R.string.login_continue))
        }
    }
}

@Composable
private fun MethodStep(
    state: LoginUiState,
    server: ServerSettings,
    canBrowsePrivately: Boolean,
    onBrowser: (ExternalAuthMethod, Boolean) -> Unit,
    onPassword: (String, String) -> Unit,
    onApiKey: (String, String) -> Unit,
    onChangeServer: () -> Unit,
) {
    var usesApiKey by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (usesApiKey) usesApiKey = false else onChangeServer() }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(server.realmIcon?.let { resolveRealmUrl(server.realmUrl, it) }, 52.dp)
        Column {
            if (server.realmName.isVisible()) Text(server.realmName, style = MaterialTheme.typography.headlineSmall)
            Text(server.realmUrl.removePrefix("https://"), color = ZulixTheme.colors.textMuted)
        }
    }
    Problem(state)
    if (usesApiKey) {
        Text(stringResource(R.string.login_api_key_help), color = ZulixTheme.colors.textMuted)
        key("api key") {
            CredentialsForm(state, R.string.login_email, R.string.login_api_key, onApiKey)
        }
        TextButton({ usesApiKey = false }) { Text(stringResource(R.string.login_other_method)) }
        return
    }
    if (server.externalMethods.isNotEmpty()) BrowserMethods(state, server.externalMethods, canBrowsePrivately, onBrowser)
    if (server.emailAuthEnabled) {
        if (server.externalMethods.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f))
                Text(stringResource(R.string.login_or), color = ZulixTheme.colors.textMuted)
                HorizontalDivider(Modifier.weight(1f))
            }
        }
        CredentialsForm(
            state,
            if (server.requireEmailFormatUsernames) R.string.login_email else R.string.login_username,
            R.string.login_password,
            onPassword,
        )
    }
    Column {
        TextButton({ usesApiKey = true }) { Text(stringResource(R.string.login_with_api_key)) }
        TextButton(onChangeServer) { Text(stringResource(R.string.login_other_server)) }
    }
}

/**
 * When the browser is logged in to one Google account, Google uses it without
 * asking, even if it's the wrong one. A private session makes it ask.
 */
@Composable
private fun BrowserMethods(
    state: LoginUiState,
    methods: List<ExternalAuthMethod>,
    canBrowsePrivately: Boolean,
    onBrowser: (ExternalAuthMethod, Boolean) -> Unit,
) {
    var isPrivate by rememberSaveable { mutableStateOf(false) }
    methods.forEach { method ->
        Button(
            { onBrowser(method, isPrivate) },
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = !state.isBusy,
            colors = filledButtonColors(),
        ) {
            Text(stringResource(R.string.login_with, method.displayName))
        }
    }
    if (canBrowsePrivately) {
        Row(
            Modifier.fillMaxWidth().toggleable(isPrivate, role = Role.Switch) { isPrivate = it },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.login_private))
                Text(
                    stringResource(R.string.login_private_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZulixTheme.colors.textMuted,
                )
            }
            Switch(isPrivate, onCheckedChange = null)
        }
    }
}

@Composable
private fun CredentialsForm(
    state: LoginUiState,
    @StringRes nameLabel: Int,
    @StringRes secretLabel: Int,
    onSubmit: (String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val secret = rememberTextFieldState()
    fun submit() {
        if (name.isNotBlank() && secret.text.isNotBlank()) onSubmit(name, secret.text.toString())
    }
    OutlinedTextField(
        name,
        { name = it },
        Modifier.fillMaxWidth().semantics { contentType = ContentType.Username + ContentType.EmailAddress },
        label = { Text(stringResource(nameLabel)) },
        singleLine = true,
        colors = textFieldColors(),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Email, ImeAction.Next),
    )
    OutlinedSecureTextField(
        secret,
        Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
        label = { Text(stringResource(secretLabel)) },
        colors = textFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        onKeyboardAction = { submit() },
    )
    OutlinedButton(::submit, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.isBusy) {
        if (state.isBusy) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Text(stringResource(R.string.login_submit))
        }
    }
}

/** Some organizations have a name made only of spaces or characters that draw nothing. */
private fun String.isVisible() =
    any { !it.isWhitespace() && !it.isISOControl() && it.category != CharCategory.FORMAT && it !in BLANK_LETTERS }

/** Hangul fillers and the empty braille pattern count as letters and symbols, but look like nothing. */
private const val BLANK_LETTERS = "\u115F\u1160\u2800\u3164\uFFA0"
