package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.Hints
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
    private val hints: Hints,
    accounts: AccountStore,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    val account: StateFlow<Account?> = accounts.account.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val realm: StateFlow<RealmState?> = sessions.requireLogin().session.state
    val markReadOnScroll: StateFlow<MarkReadOnScroll> = sessions.requireLogin().session.markReadOnScroll
    val test = MutableStateFlow<TestResult?>(null)
    /** Why the last emoji set change failed, if it did. */
    val emojisetError = MutableStateFlow<Throwable?>(null)
    /** Why the last change to notifications while online failed, if it did. */
    val pushesWhileOnlineError = MutableStateFlow<Throwable?>(null)
    /** Whether to explain, once, what "Send mobile notifications even if I'm online" being off means now. */
    val showsPushesWhileOnlineHint: StateFlow<Boolean> =
        combine(realm, hints.isPushesWhileOnlineDismissed) { realm, isDismissed ->
            realm?.settings?.pushesWhileOnline == false && !isDismissed
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Shows at once; the session takes it back if the server refuses. */
    fun setPushesWhileOnline(enabled: Boolean) {
        pushesWhileOnlineError.value = null
        viewModelScope.launch {
            try {
                sessions.requireLogin().session.setPushesWhileOnline(enabled)
            } catch (e: IOException) {
                pushesWhileOnlineError.value = e
            } catch (e: ZulipException) {
                pushesWhileOnlineError.value = e
            }
        }
    }

    /** Kept on this phone by [dev.ondt.zulix.data.MarkReadStore]; the server never hears of it. */
    fun setMarkReadOnScroll(policy: MarkReadOnScroll) = sessions.requireLogin().session.setMarkReadOnScroll(policy)

    fun dismissPushesWhileOnlineHint() { appScope.launch { hints.dismissPushesWhileOnline() } }

    /** Shows at once; the session takes it back if the server refuses. */
    fun setEmojiset(key: String) {
        emojisetError.value = null
        viewModelScope.launch {
            try {
                sessions.requireLogin().session.setEmojiset(key)
            } catch (e: IOException) {
                emojisetError.value = e
            } catch (e: ZulipException) {
                emojisetError.value = e
            }
        }
    }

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
    val emojisetError by viewModel.emojisetError.collectAsStateWithLifecycle()
    val pushesWhileOnlineError by viewModel.pushesWhileOnlineError.collectAsStateWithLifecycle()
    val showsHint by viewModel.showsPushesWhileOnlineHint.collectAsStateWithLifecycle()
    val markReadOnScroll by viewModel.markReadOnScroll.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var areAllowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) { // may have changed in Android's settings
        areAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    account?.let {
        SettingsContent(it, realm, areAllowed, test, onBack, viewModel::sendTest, viewModel::retryRegistration, viewModel::logOut,
            emojisetError = emojisetError, onSetEmojiset = viewModel::setEmojiset,
            pushesWhileOnlineError = pushesWhileOnlineError, onSetPushesWhileOnline = viewModel::setPushesWhileOnline,
            showsPushesWhileOnlineHint = showsHint, onDismissPushesWhileOnlineHint = viewModel::dismissPushesWhileOnlineHint,
            markReadOnScroll = markReadOnScroll, onSetMarkReadOnScroll = viewModel::setMarkReadOnScroll,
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
    emojisetError: Throwable? = null, onSetEmojiset: (String) -> Unit = {},
    pushesWhileOnlineError: Throwable? = null, onSetPushesWhileOnline: (Boolean) -> Unit = {},
    showsPushesWhileOnlineHint: Boolean = false, onDismissPushesWhileOnlineHint: () -> Unit = {},
    markReadOnScroll: MarkReadOnScroll = MarkReadOnScroll.DEFAULT, onSetMarkReadOnScroll: (MarkReadOnScroll) -> Unit = {},
) {
    var isConfirming by remember { mutableStateOf(false) }
    val muted = ZulixTheme.colors.textMuted
    val small = MaterialTheme.typography.bodySmall
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation))
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(ContentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showsPushesWhileOnlineHint) Hint(stringResource(R.string.settings_pushes_while_online_hint), onDismissPushesWhileOnlineHint)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val self = realm?.users?.get(account.userId)
                Avatar(self?.avatarUrl?.let { absoluteUrl(it) }, 56.dp)
                Column {
                    Text(self?.name ?: account.email, style = MaterialTheme.typography.titleLarge)
                    Text(account.email, color = muted)
                    Text(account.serverAddress, style = small, color = muted)
                }
            }
            SectionDivider()

            Text(stringResource(R.string.settings_notifications), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium, color = ZulixTheme.colors.sectionHeading)
            val push = account.push
            when {
                !areNotificationsAllowed -> {
                    Text(stringResource(R.string.settings_push_blocked), color = ZulixTheme.colors.error)
                    OutlinedButton(onOpenAndroidSettings) { Text(stringResource(R.string.settings_open_android)) }
                }
                push?.error != null -> {
                    Text(stringResource(R.string.settings_push_error, push.error), color = ZulixTheme.colors.error)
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
                is TestResult.Failed -> Text(errorMessage(test.error), color = ZulixTheme.colors.error)
            }
            if (realm != null) {
                val isOn = realm.settings.pushesWhileOnline
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(isOn, role = Role.Switch, onValueChange = onSetPushesWhileOnline),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.settings_pushes_while_online), Modifier.weight(1f))
                    Switch(isOn, onCheckedChange = null)
                }
                if (!isOn) Text(stringResource(R.string.settings_pushes_while_online_off), style = small, color = muted)
                pushesWhileOnlineError?.let {
                    Text(stringResource(R.string.settings_pushes_while_online_error, errorMessage(it)), color = ZulixTheme.colors.error)
                }
            }
            SectionDivider()

            MarkReadChoices(markReadOnScroll, onSetMarkReadOnScroll)
            Text(stringResource(R.string.settings_mark_read_note), style = small, color = muted)
            SectionDivider()

            if (realm != null) {
                EmojisetChoices(realm, onSetEmojiset)
                Text(stringResource(R.string.settings_emojiset_note), style = small, color = muted)
                emojisetError?.let { Text(stringResource(R.string.settings_emojiset_error, errorMessage(it)), color = ZulixTheme.colors.error) }
                SectionDivider()
            }

            OutlinedButton({ isConfirming = true }) { Text(stringResource(R.string.settings_log_out)) }
            Text(stringResource(R.string.settings_theme_note), style = small, color = muted)
            if (realm != null) Text(stringResource(R.string.settings_server, realm.featureLevel), style = small, color = muted)
            Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = small, color = muted)
            Text(stringResource(R.string.settings_licenses), style = small, color = muted)
        }
    }
    if (isConfirming) AlertDialog(
        onDismissRequest = { isConfirming = false },
        text = { Text(stringResource(R.string.settings_log_out_confirm, account.serverAddress)) },
        confirmButton = { TextButton({ isConfirming = false; onLogOut() }) { Text(stringResource(R.string.settings_log_out)) } },
        dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } })
}

/** A one-time note, gone for good once dismissed. */
private val ContentPadding = 16.dp

/** A line across the whole screen: it reaches past the content's side padding on both sides. */
@Composable
private fun SectionDivider() = HorizontalDivider(Modifier.layout { measurable, constraints ->
    val extra = (ContentPadding * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-ContentPadding.roundToPx(), 0) }
}, color = ZulixTheme.colors.divider)

@Composable
private fun Hint(text: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(ZulixTheme.colors.row, RoundedCornerShape(8.dp)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
        AppIconButton(R.drawable.ic_close, stringResource(R.string.dismiss), onDismiss, tint = ZulixTheme.colors.textMuted)
    }
}

/** The web app's "Automatically mark messages as read", with its three choices and their names. */
@Composable
private fun MarkReadChoices(selected: MarkReadOnScroll, onSelect: (MarkReadOnScroll) -> Unit) {
    Text(stringResource(R.string.settings_mark_read), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = ZulixTheme.colors.sectionHeading)
    Column(Modifier.selectableGroup()) {
        for (policy in MarkReadOnScroll.entries) {
            val isSelected = policy == selected
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(policy) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(isSelected, onClick = null)
                Text(stringResource(when (policy) {
                    MarkReadOnScroll.ALWAYS -> R.string.settings_mark_read_always
                    MarkReadOnScroll.CONVERSATIONS_ONLY -> R.string.settings_mark_read_conversations
                    MarkReadOnScroll.NEVER -> R.string.settings_mark_read_never
                }), Modifier.weight(1f))
            }
        }
    }
}

/** The web app's "Emoji theme" setting: each set the server offers, with a few emoji drawn in it. */
@Composable
private fun EmojisetChoices(realm: RealmState, onSelect: (String) -> Unit) {
    Text(stringResource(R.string.settings_emojiset), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = ZulixTheme.colors.sectionHeading)
    Column(Modifier.selectableGroup()) {
        for (set in realm.emojisets) {
            val isSelected = set.key == realm.settings.emojiset
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(set.key) }),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(isSelected, onClick = null)
                Text(set.name, Modifier.weight(1f))
                Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (set.isText) Text(":relaxed:", color = ZulixTheme.colors.textMuted)
                    else for (code in PREVIEW) {
                        EmojiImage(listOf(absoluteUrl(Emojiset.imageUrl(set.key, code))), Modifier.size(22.dp), fallback = emojiText(code))
                    }
                }
            }
        }
    }
}

/** The ones the web app's setting shows. */
private val PREVIEW = listOf("1f604", "1f44d", "1f680", "1f389")
