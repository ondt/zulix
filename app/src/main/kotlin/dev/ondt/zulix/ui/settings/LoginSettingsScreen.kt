package dev.ondt.zulix.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.core.model.toolConfig
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.JoinedFields
import dev.ondt.zulix.ui.components.NoSidePadding
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.PlainSwitch
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SecretField
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import kotlinx.coroutines.launch

private enum class LoginForm { EMAIL, PASSWORD, KEY, NEW_KEY, DEACTIVATE }

/** Your email address, password and API key, and the end of the account. */
@Composable
fun LoginSettingsScreen(onBack: () -> Unit, viewModel: LoginSettingsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    var form by rememberSaveable { mutableStateOf<LoginForm?>(null) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    // The new address, until it's confirmed.
    var sentTo by rememberSaveable { mutableStateOf<String?>(null) }
    val email = realm?.let { it.users[it.selfUserId]?.deliveryEmail }
    val sent = sentTo?.takeIf { !it.equals(email, ignoreCase = true) }?.let { stringResource(R.string.login_email_sent, it) }
    LoginSettingsContent(realm, note ?: sent, viewModel.hasTwoFactor, onBack) {
        note = null
        sentTo = null
        form = it
    }
    val state = realm ?: return
    val close = {
        form = null
        viewModel.close()
    }
    val request = viewModel.request
    val changed = stringResource(R.string.login_password_changed)
    val organizations = LocalOrganizations.current
    LaunchedEffect(request.isDone) {
        if (!request.isDone) return@LaunchedEffect
        when (form) {
            LoginForm.PASSWORD -> {
                note = changed
                close()
            }

            LoginForm.DEACTIVATE -> organizations?.logOut(viewModel.account)

            LoginForm.NEW_KEY -> close()

            LoginForm.EMAIL, LoginForm.KEY, null -> {}
        }
    }
    when (form) {
        LoginForm.EMAIL -> EmailDialog(viewModel, { sentTo = it }, close)
        LoginForm.PASSWORD -> PasswordDialog(state.accountRules, viewModel, close)
        LoginForm.KEY -> KeyDialog(state.accountRules.hasPasswords, viewModel, close)
        LoginForm.NEW_KEY -> NewKeyQuestion(viewModel, close)
        LoginForm.DEACTIVATE -> DeactivateDialog(state.realmName, viewModel, close)
        null -> {}
    }
}

@Composable
private fun LoginSettingsContent(
    realm: RealmState?,
    note: String?,
    hasTwoFactor: Boolean,
    onBack: () -> Unit,
    onOpen: (LoginForm) -> Unit,
) = SettingsPage(stringResource(R.string.login), onBack) {
    val self = realm?.users?.get(realm.selfUserId)
    if (self == null) {
        GroupNote(stringResource(R.string.settings_connecting))
        return@SettingsPage
    }
    val rules = realm.accountRules
    Group {
        val isFixed = rules.areEmailsFixed && !self.isAdministrator
        GroupRow(
            onClick = { onOpen(LoginForm.EMAIL) }.takeUnless { isFixed },
            below = {
                Column {
                    Text(self.deliveryEmail.orEmpty())
                    if (isFixed) Text(stringResource(R.string.login_email_fixed))
                }
            },
        ) { Text(stringResource(R.string.account_email)) }
        if (rules.hasPasswords) {
            GroupRow(
                stringResource(R.string.account_password),
                summary = stringResource(R.string.login_password_change),
                onClick = { onOpen(LoginForm.PASSWORD) },
            )
        }
    }
    PartVisibility(note) { GroupNote(it) }

    GroupHeading(stringResource(R.string.login_key))
    Group {
        GroupRow(stringResource(R.string.login_key_show), onClick = { onOpen(LoginForm.KEY) })
        GroupRow(stringResource(R.string.login_key_renew), onClick = { onOpen(LoginForm.NEW_KEY) })
    }
    GroupNote(stringResource(R.string.login_key_note))

    Group {
        GroupRow(
            stringResource(R.string.login_deactivate),
            icon = R.drawable.ic_symbol_person_off,
            color = MaterialTheme.colorScheme.error,
            onClick = { onOpen(LoginForm.DEACTIVATE) },
        )
    }

    // Last, as it comes only once the server has answered.
    if (hasTwoFactor) {
        val open = LocalContentEnvironment.current.onOpenLink
        Group {
            GroupRow(
                stringResource(R.string.login_two_factor),
                summary = stringResource(R.string.login_two_factor_text),
                icon = R.drawable.ic_symbol_open_in_new,
                onClick = { open("/account/two_factor/") },
            )
        }
    }
}

@Composable
private fun EmailDialog(viewModel: LoginSettingsViewModel, onSent: (String) -> Unit, onDismiss: () -> Unit) {
    val field = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val request = viewModel.request
    val email = field.text.trim().toString()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(request.isDone) {
        if (request.isDone) {
            onSent(email)
            onDismiss()
        }
    }
    fun send() {
        if (email.isNotEmpty()) viewModel.changeEmail(email)
    }
    ConfirmDialog(
        stringResource(R.string.account_email),
        stringResource(R.string.login_email_send),
        ::send,
        onDismiss,
        isBusy = request.isRunning,
    ) {
        Text(stringResource(R.string.login_email_note))
        FormField(
            field,
            stringResource(R.string.login_email_new),
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentType = ContentType.EmailAddress },
            enabled = !request.isRunning,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
            onKeyboardAction = { send() },
        )
        request.error?.let { RequestError(errorMessage(it)) }
    }
}

@Composable
private fun PasswordDialog(rules: AccountRules, viewModel: LoginSettingsViewModel, onDismiss: () -> Unit) {
    val request = viewModel.request
    val new = viewModel.newPassword.text.toString()
    val strength by rememberStrength(new, rules)
    // While a longer one is being measured, what was said of the one before stays.
    val isWeak = new.isNotEmpty() && strength?.isAccepted == false
    val problem = when {
        new.isEmpty() -> null

        new.length < rules.minPasswordLength ->
            pluralStringResource(R.plurals.login_password_short, rules.minPasswordLength, rules.minPasswordLength)

        new.length > rules.maxPasswordLength ->
            pluralStringResource(R.plurals.login_password_long, rules.maxPasswordLength, rules.maxPasswordLength)

        isWeak ->
            strength?.warning?.let { stringResource(R.string.login_password_weak_because, it) }
                ?: stringResource(R.string.login_password_weak)

        else -> null
    }
    fun save() {
        if (viewModel.password.text.isNotEmpty() && new.isNotEmpty() && problem == null) viewModel.changePassword()
    }
    ConfirmDialog(
        stringResource(R.string.login_password_change),
        stringResource(R.string.save),
        ::save,
        onDismiss,
        isBusy = request.isRunning,
        properties = Secret,
    ) {
        JoinedFields(
            { shape ->
                SecretField(
                    viewModel.password,
                    stringResource(R.string.login_password_old),
                    Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                    onKeyboardAction = { it() },
                    shape = shape,
                )
            },
            { shape ->
                SecretField(
                    viewModel.newPassword,
                    stringResource(R.string.login_password_new),
                    Modifier.fillMaxWidth().semantics { contentType = ContentType.NewPassword },
                    supportingText = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StrengthBar(strength, Modifier.padding(top = 4.dp))
                            val accepted = if (new.isNotEmpty() &&
                                strength?.isAccepted == true
                            ) {
                                stringResource(R.string.login_password_accepted)
                            } else {
                                ""
                            }
                            // Room for the longest is always there, so that nothing below moves while typing.
                            Text(problem ?: accepted, minLines = 2)
                        }
                    },
                    isError = problem != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    onKeyboardAction = { save() },
                    shape = shape,
                )
            },
        )
        request.error?.let { RequestError(errorMessage(it)) }
        ForgotPassword()
    }
}

/** Opens the browser, as the link that sets a new password comes by email. */
@Composable
private fun ForgotPassword() {
    val open = LocalContentEnvironment.current.onOpenLink
    TextAction(stringResource(R.string.login_password_forgot), { open("/accounts/password/reset/") })
}

@Composable
private fun KeyDialog(hasPasswords: Boolean, viewModel: LoginSettingsViewModel, onDismiss: () -> Unit) {
    val key = viewModel.shownKey
    if (key != null) {
        val account = viewModel.account
        return ApiKeyDialog(
            stringResource(R.string.login_key),
            key,
            toolConfig(account.email, key, account.realmUrl),
            stringResource(R.string.login_key_note),
            onDismiss,
        )
    }
    if (!hasPasswords) {
        LaunchedEffect(Unit) { viewModel.showKey() }
        return
    }
    val request = viewModel.request
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun show() {
        if (viewModel.password.text.isNotEmpty()) viewModel.showKey()
    }
    ConfirmDialog(
        stringResource(R.string.login_key),
        stringResource(R.string.login_key_show_action),
        ::show,
        onDismiss,
        isBusy = request.isRunning,
        properties = Secret,
    ) {
        Text(stringResource(R.string.login_key_confirm))
        SecretField(
            viewModel.password,
            stringResource(R.string.account_password),
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentType = ContentType.Password },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            onKeyboardAction = { show() },
        )
        request.error?.let { RequestError(errorMessage(it)) }
        ForgotPassword()
    }
}

@Composable
private fun NewKeyQuestion(viewModel: LoginSettingsViewModel, onDismiss: () -> Unit) = QuestionDialog(
    Question.RENEW_API_KEY,
    stringResource(R.string.login_key_renew_title),
    stringResource(R.string.login_key_renew_action),
    viewModel::renewKey,
    onDismiss,
    isDestructive = true,
    isBusy = viewModel.request.isRunning,
    hasFailed = viewModel.request.error != null,
) {
    Text(stringResource(R.string.login_key_renew_text))
    viewModel.request.error?.let { RequestError(errorMessage(it)) }
}

/** Asked every time, and it takes two presses. */
@Composable
private fun DeactivateDialog(organization: String, viewModel: LoginSettingsViewModel, onDismiss: () -> Unit) {
    var isSure by rememberSaveable { mutableStateOf(false) }
    val request = viewModel.request
    ConfirmDialog(
        stringResource(R.string.login_deactivate_title),
        stringResource(R.string.login_deactivate_action),
        viewModel::deactivate,
        onDismiss,
        isDestructive = true,
        isBusy = request.isRunning,
        isEnabled = isSure,
        below = {
            PlainSwitch(
                stringResource(R.string.login_deactivate_sure),
                isSure,
                { isSure = it },
                isEnabled = !request.isRunning,
                contentPadding = NoSidePadding,
            )
        },
    ) {
        Text(stringResource(R.string.login_deactivate_text, organization))
        request.error?.let { RequestError(errorMessage(it)) }
    }
}
