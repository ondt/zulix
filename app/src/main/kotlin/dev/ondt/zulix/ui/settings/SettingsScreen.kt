package dev.ondt.zulix.ui.settings

import androidx.annotation.DrawableRes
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
import dev.ondt.zulix.data.Hints
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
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
import kotlinx.coroutines.flow.combine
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
    private val hints: Hints,
    accounts: AccountStore,
    drafts: DraftStore,
    unseenFailures: UnseenFailures,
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

    /** The test notification. */
    val test = unseenFailures.request(viewModelScope, sessions.requireLogin().session, R.string.unseen_test_notification)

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

    /** Null for a moment at startup. */
    val channelTouches: StateFlow<ChannelTouches?> = channelTouchSettings.touches

    fun changeChannelTouches(change: (ChannelTouches) -> ChannelTouches) = channelTouchSettings.change(change)

    fun dismissPushesWhileOnlineHint() {
        appScope.launch { hints.dismissPushesWhileOnline() }
    }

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
        test.reset()
        test.start(pushRegistrar::sendTest)
    }

    fun retryRegistration() = pushRegistrar.requestRegistration()

    // Logging out closes this screen, so it can't run in this screen's scope.
    fun logOut() {
        appScope.launch { sessions.logOut() }
    }
}

/**
 * Settings' first page: who you are, then a page for what your Zulip account keeps, one for
 * what only this phone keeps, notifications, about, debug tools, and logging out.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val draftCount by viewModel.draftCount.collectAsStateWithLifecycle()
    val showsHint by viewModel.showsPushesWhileOnlineHint.collectAsStateWithLifecycle()
    val areAllowed = rememberNotificationsAllowed()
    account?.let {
        SettingsContent(
            it,
            realm,
            pushStatus(it, areAllowed),
            onBack,
            onNavigate,
            viewModel::logOut,
            showsPushesWhileOnlineHint = showsHint,
            onDismissPushesWhileOnlineHint = viewModel::dismissPushesWhileOnlineHint,
            draftCount = draftCount,
            showsDebug = LocalDebugOptions.current.isOn,
        )
    }
}

@Composable
fun SettingsContent(
    account: Account,
    realm: RealmState?,
    push: PushStatus,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onLogOut: () -> Unit,
    showsPushesWhileOnlineHint: Boolean = false,
    onDismissPushesWhileOnlineHint: () -> Unit = {},
    draftCount: Int = 0,
    showsDebug: Boolean = false,
) {
    var isConfirming by remember { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.settings), onBack) {
        if (showsPushesWhileOnlineHint) Hint(stringResource(R.string.settings_pushes_while_online_hint), onDismissPushesWhileOnlineHint)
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
                stringResource(R.string.settings_notifications),
                icon = push.icon,
                summary = stringResource(
                    when (push) {
                        PushStatus.BLOCKED -> R.string.settings_notifications_summary_blocked
                        PushStatus.FAILED -> R.string.settings_notifications_summary_error
                        PushStatus.PENDING -> R.string.settings_notifications_summary_pending
                        PushStatus.OK -> R.string.settings_notifications_summary_ok
                    },
                ),
                onClick = { onNavigate(Screen.NotificationStatus) },
            )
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

/** Where push notifications to this phone stand, most pressing first. */
enum class PushStatus(@param:DrawableRes val icon: Int) {
    BLOCKED(R.drawable.ic_symbol_notifications_off),
    FAILED(R.drawable.ic_symbol_notifications_off),
    PENDING(R.drawable.ic_symbol_notifications),
    OK(R.drawable.ic_symbol_notifications),
}

fun pushStatus(account: Account, areNotificationsAllowed: Boolean) = when {
    !areNotificationsAllowed -> PushStatus.BLOCKED
    account.push?.error != null -> PushStatus.FAILED
    account.push?.confirmedTokenId == null -> PushStatus.PENDING
    else -> PushStatus.OK
}

/** Whether Android lets Zulix show notifications, checked again each time the screen comes back. */
@Composable
internal fun rememberNotificationsAllowed(): Boolean {
    val context = LocalContext.current
    var areAllowed by remember { mutableStateOf(true) }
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

/** A one-time note, gone for good once dismissed. */
@Composable
private fun Hint(text: String, onDismiss: () -> Unit) = Group {
    GroupRow(
        lead = { AppIcon(R.drawable.ic_symbol_info, size = 24.dp) },
        buttons = {
            AppIconButton(
                R.drawable.ic_symbol_close,
                stringResource(R.string.dismiss),
                onDismiss,
                tint = ZulixTheme.colors.textMuted,
                iconSize = 24.dp,
            )
        },
    ) { Text(text, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
}
