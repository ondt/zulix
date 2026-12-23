package dev.ondt.zulix.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.home.ChannelTouchSettings
import dev.ondt.zulix.ui.home.ChannelTouches
import dev.ondt.zulix.ui.theme.AppFont
import dev.ondt.zulix.ui.theme.FontSetting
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
    private val fontSetting: FontSetting,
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

    fun setFont(font: AppFont) = fontSetting.choose(font)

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
 * what only this phone keeps, notifications, about, logging out, and debug tools.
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
        Section {
            if (showsPushesWhileOnlineHint) Hint(stringResource(R.string.settings_pushes_while_online_hint), onDismissPushesWhileOnlineHint)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                val self = realm?.users?.get(account.userId)
                val muted = ZulixTheme.colors.textMuted
                Avatar(self?.avatarUrl?.let { absoluteUrl(it) }, 56.dp)
                Column {
                    Text(self?.name ?: account.email, style = MaterialTheme.typography.titleLarge)
                    Text(account.email, color = muted)
                    Text(account.serverAddress, style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
        }
        SectionDivider()

        PageRow(R.drawable.ic_account, stringResource(R.string.settings_account), stringResource(R.string.settings_account_summary)) {
            onNavigate(Screen.AccountSettings)
        }
        PageRow(R.drawable.ic_phone, stringResource(R.string.settings_app), stringResource(R.string.settings_app_summary)) {
            onNavigate(Screen.AppSettings)
        }
        SectionDivider()

        PageRow(
            R.drawable.ic_bell,
            stringResource(R.string.settings_notifications),
            stringResource(
                when (push) {
                    PushStatus.BLOCKED -> R.string.settings_notifications_summary_blocked
                    PushStatus.FAILED -> R.string.settings_notifications_summary_error
                    PushStatus.PENDING -> R.string.settings_notifications_summary_pending
                    PushStatus.OK -> R.string.settings_notifications_summary_ok
                },
            ),
        ) { onNavigate(Screen.NotificationStatus) }
        PageRow(
            R.drawable.ic_info,
            stringResource(R.string.settings_about),
            stringResource(R.string.settings_about_summary, BuildConfig.VERSION_NAME),
        ) { onNavigate(Screen.About) }
        SectionDivider()

        Section {
            OutlinedButton({ isConfirming = true }) { Text(stringResource(R.string.settings_log_out)) }
        }
        if (showsDebug) {
            SectionDivider()
            PageRow(R.drawable.ic_bug_report, stringResource(R.string.debug), stringResource(R.string.debug_summary)) {
                onNavigate(Screen.Debug)
            }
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
enum class PushStatus { BLOCKED, FAILED, PENDING, OK }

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

/** A page of Settings: a top bar with a back arrow, and the rest scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
            )
        },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
            content = content,
        )
    }
}

internal val ContentPadding = 16.dp

/** Text and controls, kept off the screen's edges. Rows that open a page go between sections, edge to edge. */
@Composable
internal fun Section(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = ContentPadding, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

/** A line across the whole screen, between sections. */
@Composable
internal fun SectionDivider() = HorizontalDivider(color = ZulixTheme.colors.divider)

@Composable
internal fun SectionHeading(text: String) = Text(
    text,
    Modifier.semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
    color = ZulixTheme.colors.sectionHeading,
)

/** What a page's settings are and where they are kept, at its top. */
@Composable
internal fun PageNote(text: String) = Section {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
}

/** Opens another page: an icon, its name, and a line on what's there. */
@Composable
internal fun PageRow(@DrawableRes icon: Int, title: String, summary: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp)
        .padding(horizontal = ContentPadding, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, size = 22.dp, tint = ZulixTheme.colors.settingsIcon)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
    }
}

/** Turns something on and off, with a line on what it does if the name doesn't say. */
@Composable
internal fun SwitchRow(title: String, isOn: Boolean, onChange: (Boolean) -> Unit, summary: String? = null) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(isOn, role = Role.Switch, onValueChange = onChange),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title)
        summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ZulixTheme.colors.textMuted) }
    }
    Switch(isOn, onCheckedChange = null)
}

/** One of several to choose from, with a line on what it does if the name doesn't say. */
@Composable
internal fun ChoiceRow(title: String, isSelected: Boolean, summary: String? = null, titleFont: FontFamily? = null, onSelect: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isSelected, role = Role.RadioButton, onClick = onSelect),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(isSelected, onClick = null)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, fontFamily = titleFont)
            summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ZulixTheme.colors.textMuted) }
        }
    }

/** A one-time note, gone for good once dismissed. */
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
