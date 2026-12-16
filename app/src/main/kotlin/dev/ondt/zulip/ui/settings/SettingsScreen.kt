package dev.ondt.zulip.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulip.BuildConfig
import dev.ondt.zulip.R
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.data.Account
import dev.ondt.zulip.data.AccountStore
import dev.ondt.zulip.data.AppScope
import dev.ondt.zulip.data.SessionManager
import dev.ondt.zulip.data.requireLoggedIn
import dev.ondt.zulip.push.PushRegistrar
import dev.ondt.zulip.ui.absoluteUrl
import dev.ondt.zulip.ui.components.AppIconButton
import dev.ondt.zulip.ui.components.Avatar
import dev.ondt.zulip.ui.components.errorMessage
import dev.ondt.zulip.ui.theme.ZulipTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

sealed interface TestResult {
    data object Sent : TestResult
    data class Failed(val error: Throwable) : TestResult
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val sessions: SessionManager,
    private val pushRegistrar: PushRegistrar,
    accounts: AccountStore,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val account: StateFlow<Account?> = accounts.account.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val realm: StateFlow<RealmState?> = sessions.requireLoggedIn().session.state
    val test = MutableStateFlow<TestResult?>(null)

    fun sendTest() {
        test.value = null
        viewModelScope.launch {
            test.value = try {
                pushRegistrar.sendTest()
                TestResult.Sent
            } catch (e: IOException) {
                TestResult.Failed(e)
            } catch (e: ZulipException) {
                TestResult.Failed(e)
            }
        }
    }

    fun retryRegistration() = pushRegistrar.requestRegistration()

    // Logging out closes this screen, so it can't run in this screen's scope.
    fun logOut() { appScope.launch { sessions.logOut() } }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val test by viewModel.test.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var areAllowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) { // may have changed in Android's settings
        areAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    account?.let {
        SettingsContent(it, realm, areAllowed, test, onBack, viewModel::sendTest, viewModel::retryRegistration, viewModel::logOut,
            onOpenAndroidSettings = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(
    account: Account, realm: RealmState?, areNotificationsAllowed: Boolean, test: TestResult?,
    onBack: () -> Unit, onSendTest: () -> Unit, onRetry: () -> Unit, onLogOut: () -> Unit, onOpenAndroidSettings: () -> Unit,
) {
    var isConfirming by remember { mutableStateOf(false) }
    val muted = ZulipTheme.colors.textMuted
    val small = MaterialTheme.typography.bodySmall
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulipTheme.colors.navigation))
        },
        containerColor = ZulipTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val self = realm?.users?.get(account.userId)
                Avatar(self?.avatarUrl?.let { absoluteUrl(it) }, 56.dp)
                Column {
                    Text(self?.name ?: account.email, style = MaterialTheme.typography.titleLarge)
                    Text(account.email, color = muted)
                    Text("${account.realmName}, ${account.realmUrl.removePrefix("https://")}", style = small, color = muted)
                }
            }
            HorizontalDivider(color = ZulipTheme.colors.divider)

            Text(stringResource(R.string.settings_notifications), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium, color = ZulipTheme.colors.sectionHeading)
            val push = account.push
            when {
                !areNotificationsAllowed -> {
                    Text(stringResource(R.string.settings_push_blocked), color = ZulipTheme.colors.error)
                    OutlinedButton(onOpenAndroidSettings) { Text(stringResource(R.string.settings_open_android)) }
                }
                push?.error != null -> {
                    Text(stringResource(R.string.settings_push_error, push.error), color = ZulipTheme.colors.error)
                    OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
                }
                push?.confirmedTokenId == null -> {
                    Text(stringResource(R.string.settings_push_pending))
                    OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
                }
                else -> {
                    Text(stringResource(R.string.settings_push_ok))
                    OutlinedButton(onSendTest) { Text(stringResource(R.string.settings_send_test)) }
                }
            }
            when (test) {
                null -> Unit
                TestResult.Sent -> Text(stringResource(R.string.settings_test_sent), color = muted)
                is TestResult.Failed -> Text(errorMessage(test.error), color = ZulipTheme.colors.error)
            }
            HorizontalDivider(color = ZulipTheme.colors.divider)

            OutlinedButton({ isConfirming = true }) { Text(stringResource(R.string.settings_log_out)) }
            Text(stringResource(R.string.settings_theme_note), style = small, color = muted)
            if (realm != null) Text(stringResource(R.string.settings_server, realm.featureLevel), style = small, color = muted)
            Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = small, color = muted)
            Text(stringResource(R.string.settings_licenses), style = small, color = muted)
        }
    }
    if (isConfirming) AlertDialog(
        onDismissRequest = { isConfirming = false },
        text = { Text(stringResource(R.string.settings_log_out_confirm, account.realmName)) },
        confirmButton = { TextButton({ isConfirming = false; onLogOut() }) { Text(stringResource(R.string.settings_log_out)) } },
        dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } })
}
