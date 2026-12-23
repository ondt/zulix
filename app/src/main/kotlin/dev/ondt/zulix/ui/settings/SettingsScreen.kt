package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.push.RegistrationProgress
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.BusyLabel
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.home.ChannelTouchSettings
import dev.ondt.zulix.ui.home.ChannelTouches
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** Serves Settings and each of its pages; every page gets its own. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val sessions: SessionManager,
    private val pushRegistrar: PushRegistrar,
    accounts: AccountStore,
    drafts: DraftStore,
    private val channelTouchSettings: ChannelTouchSettings,
    @param:AppScope private val appScope: CoroutineScope,
) : ViewModel() {
    /** The login's account from the first frame, as it was when the screen opened, until the saved one is read. */
    val account: StateFlow<Account?> =
        accounts.account.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), sessions.requireLogin().account)
    val realm: StateFlow<RealmState?> = sessions.requireLogin().session.state

    /** Logging out deletes them. */
    val draftCount: StateFlow<Int> = drafts.drafts.map { it.listed.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), drafts.drafts.value.listed.size)
    val markReadOnScroll: StateFlow<MarkReadOnScroll> = sessions.requireLogin().session.markReadOnScroll

    /** The account's own web_mark_read_on_scroll_policy, which "Same as desktop" follows, as it is now. */
    val desktopMarkReadOnScroll: StateFlow<MarkReadOnScroll?> = realm
        .map { it?.settings?.desktopMarkReadOnScroll }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), realm.value?.settings?.desktopMarkReadOnScroll)

    /** Null until read. */
    val registrationProgress: StateFlow<RegistrationProgress?> =
        pushRegistrar.progress.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Why the last emoji set change failed, if it did. */
    val emojisetError = MutableStateFlow<Throwable?>(null)

    /** Why the last change to notifications while online failed, if it did. */
    val pushesWhileOnlineError = MutableStateFlow<Throwable?>(null)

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

    /** Null for a moment at startup. */
    val channelTouches: StateFlow<ChannelTouches?> = channelTouchSettings.touches

    fun changeChannelTouches(change: (ChannelTouches) -> ChannelTouches) = channelTouchSettings.change(change)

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

    fun retryRegistration() = pushRegistrar.requestRegistration()

    // Logging out closes this screen, so it can't run in this screen's scope.
    fun logOut() {
        appScope.launch { sessions.logOut() }
    }
}

/**
 * Settings' first page: what keeps notifications from coming, if anything does, who you are, then a page
 * for what your Zulip account keeps, one for what only this phone keeps, about, debug tools, and logging out.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val draftCount by viewModel.draftCount.collectAsStateWithLifecycle()
    val progress by viewModel.registrationProgress.collectAsStateWithLifecycle()
    val areAllowed = rememberNotificationsAllowed()
    val context = LocalContext.current
    account?.let {
        SettingsContent(
            it,
            realm,
            onBack,
            onNavigate,
            viewModel::logOut,
            pushProblem = pushProblem(it, areAllowed, progress),
            isRegistering = progress == RegistrationProgress.RUNNING,
            onRetryPush = viewModel::retryRegistration,
            onOpenAndroidSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
            draftCount = draftCount,
            showsDebug = LocalDebugOptions.current.isOn,
        )
    }
}

@Composable
fun SettingsContent(
    account: Account,
    realm: RealmState?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onLogOut: () -> Unit,
    pushProblem: PushProblem? = null,
    isRegistering: Boolean = false,
    onRetryPush: () -> Unit = {},
    onOpenAndroidSettings: () -> Unit = {},
    draftCount: Int = 0,
    showsDebug: Boolean = false,
) {
    var isConfirming by remember { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.settings), onBack) {
        pushProblem?.let { PushProblemCard(it, account.push?.error, isRegistering, onRetryPush, onOpenAndroidSettings) }
        Group {
            val self = realm?.users?.get(account.userId)
            GroupRow(
                lead = { Avatar(self?.avatarUrl?.let { absoluteUrl(it) }, 56.dp) },
                below = {
                    Column {
                        Text(account.email)
                        Text(account.serverAddress)
                    }
                },
            ) { Text(self?.name ?: account.email, style = LargeTitle) }
        }

        Group {
            GroupRow(
                stringResource(R.string.settings_account),
                icon = R.drawable.ic_symbol_manage_accounts,
                summary = stringResource(R.string.settings_account_summary),
                onClick = { onNavigate(Screen.AccountSettings) },
            )
            GroupRow(
                stringResource(R.string.settings_app),
                icon = R.drawable.ic_symbol_smartphone,
                summary = stringResource(R.string.settings_app_summary),
                onClick = { onNavigate(Screen.AppSettings) },
            )
        }

        Group {
            GroupRow(
                stringResource(R.string.settings_about),
                icon = R.drawable.ic_symbol_info,
                summary = stringResource(R.string.settings_about_summary, BuildConfig.VERSION_NAME),
                onClick = { onNavigate(Screen.About) },
            )
        }

        if (showsDebug) {
            Group {
                GroupRow(
                    stringResource(R.string.debug),
                    icon = R.drawable.ic_symbol_bug_report,
                    summary = stringResource(R.string.debug_summary),
                    onClick = { onNavigate(Screen.Debug) },
                )
            }
        }

        Group {
            GroupRow(
                stringResource(R.string.settings_log_out),
                icon = R.drawable.ic_symbol_logout,
                color = ZulixTheme.colors.error,
                onClick = { isConfirming = true },
            )
        }
    }
    if (isConfirming) {
        AlertDialog(
            onDismissRequest = { isConfirming = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.settings_log_out_confirm, account.serverAddress))
                    if (draftCount > 0) Text(pluralStringResource(R.plurals.settings_log_out_drafts, draftCount, draftCount))
                }
            },
            confirmButton = {
                TextButton({
                    isConfirming = false
                    onLogOut()
                }) { Text(stringResource(R.string.settings_log_out)) }
            },
            dismissButton = { TextButton({ isConfirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Why push notifications don't reach this phone, most pressing first. */
enum class PushProblem { BLOCKED, FAILED, MISSING }

/** Null if they come, or may soon: a registration under way is no problem yet. */
fun pushProblem(account: Account, areNotificationsAllowed: Boolean, progress: RegistrationProgress?) = when {
    !areNotificationsAllowed -> PushProblem.BLOCKED
    account.push?.error != null -> PushProblem.FAILED
    account.push?.confirmedTokenId == null && progress == RegistrationProgress.NONE -> PushProblem.MISSING
    else -> null
}

/** Says what's wrong, with the button that fixes it. */
@Composable
private fun PushProblemCard(
    problem: PushProblem,
    error: String?,
    isRegistering: Boolean,
    onRetry: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) = Group {
    val color = ZulixTheme.colors.error
    GroupRow(lead = { AppIcon(R.drawable.ic_symbol_notifications_off, size = 24.dp, tint = color) }) {
        Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
            Text(
                when (problem) {
                    PushProblem.BLOCKED -> stringResource(R.string.settings_push_blocked)
                    PushProblem.FAILED -> stringResource(R.string.settings_push_error, error.orEmpty())
                    PushProblem.MISSING -> stringResource(R.string.settings_push_missing)
                },
                color = color,
            )
            when (problem) {
                PushProblem.BLOCKED -> MainButton(stringResource(R.string.settings_open_android), onOpenAndroidSettings)
                PushProblem.FAILED, PushProblem.MISSING -> MainButton(stringResource(R.string.retry), onRetry, isBusy = isRegistering)
            }
        }
    }
}

/** Whether Android lets Zulix show notifications, checked again each time the screen comes back. */
@Composable
internal fun rememberNotificationsAllowed(): Boolean {
    val context = LocalContext.current
    var areAllowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        // may have changed in Android's settings
        areAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    return areAllowed
}

/** Someone's or the app's name at the top of a page. */
internal val LargeTitle: TextStyle
    @Composable @ReadOnlyComposable
    get() = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal)

/** A page of Settings: a top bar with a back arrow, and the rest scrolling. */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Scaffold(
        topBar = { PageTopBar(title, scroll.canScrollBackward, onBack, actions) },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(padding).padding(vertical = 4.dp), content = content)
    }
}

/** The one thing a page's text asks for. */
@Composable
internal fun MainButton(text: String, onClick: () -> Unit, isBusy: Boolean = false) {
    val colors = ZulixTheme.colors
    Button(onClick, enabled = !isBusy, colors = ButtonDefaults.buttonColors(containerColor = colors.fab, contentColor = colors.onFab)) {
        BusyLabel(text, isBusy)
    }
}
