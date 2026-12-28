package dev.ondt.zulix.ui.login

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.Deactivation
import dev.ondt.zulix.core.api.ExternalAuthMethod
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.Ending
import dev.ondt.zulix.data.LoginException
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.data.organizationName
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SecretField
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val server: ServerSettings? = null,
    val isBusy: Boolean = false,
    val error: Throwable? = null,
    /** If nobody can log in to the [server]'s organization any more. */
    val deactivation: Deactivation? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(private val logins: LoginRepository) : ViewModel() {
    private var server by mutableStateOf<ServerSettings?>(null)
    private var deactivation by mutableStateOf<Deactivation?>(null)

    /** Leaving this screen without a login gives it up, so there's nothing to tell. */
    private val request = ServerRequest(viewModelScope, onFailedUnseen = {})
    val uiState: LoginUiState get() = LoginUiState(server, request.isRunning, request.error, deactivation)

    /** A login page to open in the browser, without its existing logins if [isPrivate]. */
    data class LoginPage(val url: Uri, val isPrivate: Boolean)

    private val _pages = Channel<LoginPage>(Channel.BUFFERED)
    val pages = _pages.receiveAsFlow()

    private val _done = Channel<Account>(Channel.BUFFERED)

    /** The account logged in to. */
    val done = _done.receiveAsFlow()

    private var hasStarted = false

    /** Goes to the server at [address] by itself, once. */
    fun start(address: String) {
        if (!hasStarted) findServer(address)
        hasStarted = true
    }

    fun findServer(typed: String) = attempt {
        val found = logins.findServer(typed)
        deactivation = logins.deactivation(found)
        server = found
    }

    fun logInWithPassword(username: String, password: String) {
        val server = server ?: return
        attempt { _done.send(logins.logInWithPassword(server, username.trim(), password)) }
    }

    fun logInWithApiKey(email: String, apiKey: String) {
        val server = server ?: return
        attempt { _done.send(logins.logInWithApiKey(server, email, apiKey)) }
    }

    fun logInWithBrowser(method: ExternalAuthMethod, isPrivate: Boolean) {
        val server = server ?: return
        attempt { _pages.send(LoginPage(logins.startBrowserLogin(server, method), isPrivate)) }
    }

    fun onBrowserResult(redirect: Uri?) {
        if (LoginRepository.isLoginRedirect(redirect)) attempt { _done.send(logins.finishBrowserLogin(redirect!!)) }
    }

    fun onNoBrowser(message: String) = attempt { throw LoginException(message) }

    fun changeServer() {
        server = null
        request.reset()
    }

    private fun attempt(action: suspend () -> Unit) {
        request.reset()
        request.start(action)
    }
}

/** What the login screen says of it. */
private val Ending.explanation
    get() = when (this) {
        Ending.LOGIN -> R.string.login_revoked
        Ending.ACCOUNT_DEACTIVATED -> R.string.login_account_deactivated
        Ending.ORGANIZATION_DEACTIVATED -> R.string.login_organization_deactivated
    }

/** What a login screen has besides the login itself, which depends on where it's shown. */
class LoginOptions(
    /** Whose login the server ended. */
    val again: Account? = null,
    /** Leaves it without a login. */
    val onClose: (() -> Unit)? = null,
    /** To the list of organizations, where there's no other way to them. */
    val onOthers: (() -> Unit)? = null,
    /** Asks whether to forget the account that's to log in [again]. */
    val onRemove: (() -> Unit)? = null,
    /** Imports what another installation exported, in place of a login. */
    val onImport: (() -> Unit)? = null,
)

@Composable
fun LoginScreen(
    redirect: Uri?,
    onRedirectHandled: () -> Unit,
    options: LoginOptions = LoginOptions(),
    /** The server's, to start with. */
    address: String = options.again?.serverAddress.orEmpty(),
    onDone: (Account) -> Unit = {},
    // Another address starts over, also if a login to another server was begun before.
    viewModel: LoginViewModel = hiltViewModel(key = "login $address"),
) {
    val state = viewModel.uiState
    // An auth tab hands the result straight back to this app. Browsers without one redirect to
    // zulip://, which arrives as [redirect], and Android may ask which Zulip app should take it.
    val browser = rememberLauncherForActivityResult(AuthTabIntent.AuthenticateUserResultContract()) {
        viewModel.onBrowserResult(it.resultUri)
    }
    if (options.again != null) LaunchedEffect(viewModel) { viewModel.start(address) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(viewModel) { viewModel.done.collect { done(it) } }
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
        canBrowsePrivately,
        viewModel::findServer,
        viewModel::logInWithBrowser,
        viewModel::logInWithPassword,
        viewModel::logInWithApiKey,
        viewModel::changeServer,
        address,
        options,
    )
}

@Composable
fun LoginContent(
    state: LoginUiState,
    canBrowsePrivately: Boolean,
    onFindServer: (String) -> Unit,
    onBrowser: (ExternalAuthMethod, isPrivate: Boolean) -> Unit,
    onPassword: (String, String) -> Unit,
    onApiKey: (String, String) -> Unit,
    onChangeServer: () -> Unit,
    address: String = "",
    options: LoginOptions = LoginOptions(),
) = Surface {
    Column(Modifier.fillMaxSize()) {
        val isAdding = options.onClose != null && options.again == null
        val hasTitle = isAdding && state.server == null
        options.onClose?.let { PageTopBar(if (hasTitle) stringResource(R.string.organization_add) else "", it, isForm = true) }
        val insets = if (options.onClose == null) WindowInsets.safeDrawing else WindowInsets.safeDrawing.withoutTop()
        Column(
            // From the top, so that nothing moves when the keyboard opens.
            Modifier.fillMaxSize().windowInsetsPadding(insets).verticalScroll(rememberScrollState())
                .padding(start = 24.dp, top = if (options.onClose == null) 40.dp else 8.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 420.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                if (state.server == null) {
                    ServerStep(state, options.again?.ending, hasTitle, address, onFindServer)
                    OtherWays(options)
                    options.onImport?.let { TextAction(stringResource(R.string.import_data), it) }
                } else {
                    MethodStep(
                        state,
                        state.server,
                        canBrowsePrivately,
                        onFindServer,
                        onBrowser,
                        onPassword,
                        onApiKey,
                        onChangeServer,
                        options,
                    )
                }
            }
        }
    }
}

private fun WindowInsets.withoutTop() = only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

/** What to do instead of logging in again. */
@Composable
private fun OtherWays(options: LoginOptions) {
    if (options.onOthers == null && options.onRemove == null) return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        options.onOthers?.let { TextAction(stringResource(R.string.organization_others), it) }
        options.onRemove?.let {
            val name = options.again?.organization.orEmpty()
            TextAction(stringResource(R.string.organization_remove, name), it, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ServerStep(
    state: LoginUiState,
    /** Why the server ended the login before. */
    ending: Ending?,
    /** Whether the screen has a title already. */
    hasTitle: Boolean,
    startAddress: String,
    onFindServer: (String) -> Unit,
) {
    val address = rememberTextFieldState(startAddress)
    fun submit() {
        if (address.text.isNotBlank()) onFindServer(address.text.toString())
    }
    if (!hasTitle) {
        AppMark()
        Text(stringResource(R.string.login_title), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMedium)
    }
    if (ending != null && state.error == null) Text(stringResource(ending.explanation), textAlign = TextAlign.Center)
    FormField(
        address,
        stringResource(R.string.login_server),
        Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.login_server_hint)) },
        supportingText = state.error?.let { { RequestError(errorMessage(it)) } },
        isError = state.error != null,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Go),
        onKeyboardAction = { submit() },
    )
    MainButton(
        stringResource(R.string.login_continue),
        ::submit,
        Modifier.fillMaxWidth(),
        enabled = address.text.isNotBlank(),
        isBusy = state.isBusy,
        isLarge = true,
    )
}

/** The app's icon, whichever one is chosen for the launcher. */
@Composable
private fun AppMark() = Box(
    Modifier.size(PictureSize).clip(MaterialTheme.shapes.large).background(colorResource(R.color.icon_violet)),
    Alignment.Center,
) {
    // A launcher shows the middle 72 dp of the picture's 108.
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.requiredSize(PictureSize * 1.5f))
}

/** Of the app and of the organization, which takes its place. */
private val PictureSize = 72.dp

private enum class LoginMethod { BROWSER, PASSWORD, API_KEY }

@Composable
private fun MethodStep(
    state: LoginUiState,
    server: ServerSettings,
    canBrowsePrivately: Boolean,
    onFindServer: (String) -> Unit,
    onBrowser: (ExternalAuthMethod, Boolean) -> Unit,
    onPassword: (String, String) -> Unit,
    onApiKey: (String, String) -> Unit,
    onChangeServer: () -> Unit,
    options: LoginOptions,
) {
    var usesApiKey by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf<LoginMethod?>(null) }
    // Only where it was tried, so that a wrong password isn't an error of the API key.
    val error = state.error.takeIf { tried == null || (tried == LoginMethod.API_KEY) == usesApiKey }
    // What the server says of a password or key is shown at its field.
    val refusal = (error as? ZulipException).takeUnless { tried == LoginMethod.BROWSER }?.let { errorMessage(it) }
    BackHandler(usesApiKey || options.again == null) { if (usesApiKey) usesApiKey = false else onChangeServer() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        OrganizationPicture(server.realmIcon?.let { resolveRealmUrl(server.realmUrl, it) }, PictureSize)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            organizationName(server.realmName, server.realmUrl)?.let {
                Text(it, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
            }
            Text(
                server.realmUrl.removePrefix("https://"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (state.deactivation != null) {
        val address = state.deactivation.movedTo
        Text(
            if (address == null) stringResource(R.string.login_organization_deactivated) else stringResource(R.string.login_moved, address),
            textAlign = TextAlign.Center,
        )
        if (error != null) RequestError(errorMessage(error))
        if (address != null) {
            MainButton(
                stringResource(R.string.login_continue),
                { onFindServer(address) },
                Modifier.fillMaxWidth(),
                isBusy = state.isBusy,
                isLarge = true,
            )
        }
        if (options.again == null) TextAction(stringResource(R.string.login_other_server), onChangeServer)
        OtherWays(options)
        return
    }
    if (options.again != null && error == null) {
        Text(stringResource(options.again.ending.explanation), textAlign = TextAlign.Center)
    }
    if (error != null && refusal == null) RequestError(errorMessage(error))
    if (usesApiKey) {
        Text(
            stringResource(R.string.login_api_key_help),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        key("api key") {
            CredentialsForm(state, refusal, R.string.login_email, R.string.login_api_key, options.again?.email.orEmpty()) { email, key ->
                tried = LoginMethod.API_KEY
                onApiKey(email, key)
            }
        }
        TextAction(stringResource(R.string.login_other_method), { usesApiKey = false })
        return
    }
    if (server.externalMethods.isNotEmpty()) {
        Column {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BrowserMethods(state, server.externalMethods, canBrowsePrivately) { method, isPrivate ->
                    tried = LoginMethod.BROWSER
                    onBrowser(method, isPrivate)
                }
            }
            if (server.emailAuthEnabled) {
                // The switch has space of its own below it.
                val above = if (canBrowsePrivately) 4.dp else 20.dp
                Row(
                    Modifier.padding(top = above),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HorizontalDivider(Modifier.weight(1f))
                    Text(stringResource(R.string.login_or), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(Modifier.weight(1f))
                }
            }
        }
    }
    if (server.emailAuthEnabled) {
        CredentialsForm(
            state,
            refusal,
            if (server.requireEmailFormatUsernames) R.string.login_email else R.string.login_username,
            R.string.login_password,
            options.again?.email.orEmpty(),
        ) { name, password ->
            tried = LoginMethod.PASSWORD
            onPassword(name, password)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val context = LocalContext.current
        if (server.emailAuthEnabled) {
            // The page sends a link for a new password, which is then typed here.
            TextAction(stringResource(R.string.login_forgot), { context.openPage(server.realmUrl, "accounts/password/reset/") })
        }
        // The server doesn't say who can, but the page does, such as that one needs an invitation.
        if (options.again == null) TextAction(stringResource(R.string.login_sign_up), { context.openPage(server.realmUrl, "register/") })
        TextAction(stringResource(R.string.login_with_api_key), { usesApiKey = true })
        if (options.again == null) TextAction(stringResource(R.string.login_other_server), onChangeServer)
    }
    OtherWays(options)
}

/** Opens the [path] on the organization's website. */
private fun Context.openPage(realmUrl: String, path: String) = try {
    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, "${realmUrl.trimEnd('/')}/$path".toUri())
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, R.string.open_failed, Toast.LENGTH_LONG).show()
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
        MainButton(
            stringResource(R.string.login_with, method.displayName),
            { onBrowser(method, isPrivate) },
            Modifier.fillMaxWidth(),
            enabled = !state.isBusy,
            isLarge = true,
        )
    }
    if (canBrowsePrivately) {
        PlainSwitch(
            stringResource(R.string.login_private),
            isPrivate,
            { isPrivate = it },
            summary = stringResource(R.string.login_private_help),
            // The page has its own margins.
            contentPadding = NoSidePadding,
        )
    }
}

@Composable
private fun CredentialsForm(
    state: LoginUiState,
    /** Why the server refused what was in the fields, or null. */
    refusal: String?,
    @StringRes nameLabel: Int,
    @StringRes secretLabel: Int,
    startName: String,
    onSubmit: (String, String) -> Unit,
) {
    val name = rememberTextFieldState(startName)
    val secret = rememberTextFieldState()
    val isComplete = name.text.isNotBlank() && secret.text.isNotBlank()
    fun submit() {
        if (isComplete) onSubmit(name.text.toString(), secret.text.toString())
    }
    JoinedFields(
        { shape ->
            FormField(
                name,
                stringResource(nameLabel),
                Modifier.fillMaxWidth().semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                keyboardOptions = KeyboardOptions(
                    KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    KeyboardType.Email,
                    ImeAction.Next,
                ),
                shape = shape,
            )
        },
        { shape ->
            SecretField(
                secret,
                stringResource(secretLabel),
                Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                supportingText = refusal?.let { { RequestError(it) } },
                isError = refusal != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                onKeyboardAction = { submit() },
                shape = shape,
            )
        },
    )
    MainButton(
        stringResource(R.string.login_submit),
        ::submit,
        Modifier.fillMaxWidth(),
        enabled = isComplete,
        isBusy = state.isBusy,
        isLarge = true,
    )
}
