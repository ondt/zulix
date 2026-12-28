package dev.ondt.zulix.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateInviteLinks
import dev.ondt.zulix.core.session.canInvite
import dev.ondt.zulix.core.session.canInviteByEmail
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.data.MarkReadStore
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.push.PushRegistrar
import dev.ondt.zulix.push.PushVersion
import dev.ondt.zulix.push.RegistrationProgress
import dev.ondt.zulix.ui.BuiltInParts
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NoticeCard
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PartVisibility
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.ChannelAction
import dev.ondt.zulix.ui.home.ChannelTapSettings
import dev.ondt.zulix.ui.invite.InviteSheet
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import dev.ondt.zulix.ui.organizations.LogOutDialog
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberPartsOfPlace
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** Serves Settings and each of its pages; every page gets its own. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    shown: ShownLogin,
    private val pushRegistrar: PushRegistrar,
    accounts: AccountStore,
    private val channelTapSettings: ChannelTapSettings,
    private val markReads: MarkReadStore,
) : ViewModel() {
    private val login = shown.get()

    /** The login's account from the first frame, as it was when the screen opened, until the saved one is read. */
    val account: StateFlow<Account?> =
        accounts.all.map { all -> all.find { it.key == login.account.key } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), login.account)
    val realm: StateFlow<RealmState?> = login.session.state

    /** Logging out deletes them. */
    val draftCount: StateFlow<Int> = login.drafts.drafts.map { it.listed.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), login.drafts.drafts.value.listed.size)
    val markReadOnScroll: StateFlow<MarkReadOnScroll> = login.session.markReadOnScroll

    /** The account's own web_mark_read_on_scroll_policy, which "Same as desktop" follows, as it is now. */
    val desktopMarkReadOnScroll: StateFlow<MarkReadOnScroll?> = realm
        .map { it?.settings?.desktopMarkReadOnScroll }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), realm.value?.settings?.desktopMarkReadOnScroll)

    /** The same for "Enter sends". */
    val desktopEnterSends: StateFlow<Boolean?> = realm
        .map { it?.settings?.get(AccountSettings.ENTER_SENDS) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), realm.value?.settings?.get(AccountSettings.ENTER_SENDS))

    /** The same for the theme. */
    val desktopTheme: StateFlow<ColorScheme?> = realm
        .map { it?.settings?.colorScheme }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), realm.value?.settings?.colorScheme)

    /** Null until read. */
    val registrationProgress: StateFlow<RegistrationProgress?> =
        pushRegistrar.progress(login.account.key).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Kept on this phone by [MarkReadStore]; the server never hears of it. */
    fun setMarkReadOnScroll(policy: MarkReadOnScroll) = markReads.choose(login.account, policy)

    val readsOnlyWhole: StateFlow<Boolean> = markReads.needsWhole

    fun setReadsOnlyWhole(isOn: Boolean) = markReads.setNeedsWhole(isOn)

    /** Null for a moment at startup. */
    val channelTap: StateFlow<ChannelAction?> = channelTapSettings.tap

    fun setChannelTap(tap: ChannelAction) = channelTapSettings.set(tap)

    fun retryRegistration() = pushRegistrar.requestRegistration(login.account.key)
}

/**
 * Settings' first page: what keeps notifications from coming, if anything does, then your account in the organization that's
 * open, the app with what it keeps for all of them, and about it with the debug tools.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val account by viewModel.account.collectAsStateWithLifecycle()
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val draftCount by viewModel.draftCount.collectAsStateWithLifecycle()
    val progress by viewModel.registrationProgress.collectAsStateWithLifecycle()
    val areAllowed = rememberNotificationsAllowed()
    val obstacle = rememberPushObstacle()
    val context = LocalContext.current
    val organizations = LocalOrganizations.current
    account?.let {
        SettingsContent(
            it,
            realm,
            onBack,
            onNavigate,
            onLogOut = { organizations?.logOut(it) },
            organization = organizations?.list?.nameOf(it) ?: it.organization,
            pushProblem = pushProblem(it, areAllowed, progress, isBlockedByPhone = obstacle != null),
            pushObstacle = obstacle,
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
    /** What this phone lacks for them, as a string resource, or null. */
    pushObstacle: Int? = null,
    isRegistering: Boolean = false,
    onRetryPush: () -> Unit = {},
    onOpenAndroidSettings: () -> Unit = {},
    draftCount: Int = 0,
    showsDebug: Boolean = false,
    /** What logging out calls the organization. */
    organization: String = account.organization,
) {
    var isConfirming by remember { mutableStateOf(false) }
    var isInviting by rememberSaveable { mutableStateOf(false) }
    SettingsPage(stringResource(R.string.settings), onBack) {
        PartVisibility(pushProblem?.let { it to account.push?.error }) { (problem, error) ->
            PushProblemCard(problem, error, pushObstacle, isRegistering, onRetryPush, onOpenAndroidSettings)
        }
        GroupHeading(stringResource(R.string.settings_section_account))
        Group {
            You(account, realm)
            GroupRow(
                stringResource(R.string.settings_account),
                icon = R.drawable.ic_symbol_manage_accounts,
                summary = stringResource(R.string.settings_account_summary),
                onClick = { onNavigate(Screen.AccountSettings) },
            )
            if (realm?.canInvite == true) InviteRow(realm) { isInviting = true }
            GroupRow(
                stringResource(R.string.groups),
                icon = R.drawable.ic_symbol_group,
                onClick = { onNavigate(Screen.UserGroups) },
            )
            GroupRow(
                stringResource(R.string.custom_emoji),
                icon = R.drawable.ic_symbol_sentiment_satisfied,
                onClick = { onNavigate(Screen.CustomEmoji) },
            )
            // The server refuses guests.
            if (realm?.users?.get(realm.selfUserId)?.isGuest == false) {
                GroupRow(
                    stringResource(R.string.statistics),
                    icon = R.drawable.ic_symbol_bar_chart,
                    onClick = { onNavigate(Screen.Statistics) },
                )
            }
            LogOutRow(organization) { isConfirming = true }
        }
        GroupHeading(stringResource(R.string.settings_section_app))
        Group {
            GroupRow(
                stringResource(R.string.settings_app),
                icon = R.drawable.ic_symbol_smartphone,
                summary = stringResource(R.string.settings_app_summary),
                onClick = { onNavigate(Screen.AppSettings()) },
            )
            GroupRow(
                stringResource(R.string.organization_add),
                icon = R.drawable.ic_symbol_add,
                onClick = { onNavigate(Screen.AddOrganization()) },
            )
        }
        GroupHeading(stringResource(R.string.settings_section_about))
        Group {
            GroupRow(
                stringResource(R.string.settings_about),
                icon = R.drawable.ic_symbol_info,
                summary = stringResource(R.string.settings_about_summary),
                onClick = { onNavigate(Screen.About) },
            )
            if (showsDebug) {
                GroupRow(
                    stringResource(R.string.debug),
                    icon = R.drawable.ic_symbol_bug_report,
                    summary = stringResource(R.string.debug_summary),
                    onClick = { onNavigate(Screen.Debug) },
                )
            }
        }
    }
    if (isInviting && realm?.canInvite == true) InviteSheet(realm, onNavigate, { isInviting = false })
    if (isConfirming) {
        LogOutDialog(account, organization, draftCount = { draftCount }, onDismiss = { isConfirming = false }) {
            isConfirming = false
            onLogOut()
        }
    }
}

/** Who you are, in which organization. */
@Composable
private fun You(account: Account, realm: RealmState?) {
    val self = realm?.users?.get(account.userId)
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    GroupRow(
        onClick = self?.let { { openPerson(it.id, null) } },
        hold = rememberHold(self?.sheet()),
        // As Material has it from three lines on.
        verticalAlignment = Alignment.Top,
        lead = { UserPicture(self, 56.dp) },
        below = {
            Column {
                Text(account.email)
                account.organizationName?.let { Text(it) }
                Text(account.serverAddress)
            }
        },
    ) { Text(self?.name ?: account.email, style = MaterialTheme.typography.titleLarge) }
}

@Composable
private fun InviteRow(realm: RealmState, onClick: () -> Unit) = GroupRow(
    stringResource(R.string.invite_users),
    icon = R.drawable.ic_symbol_person_add,
    summary = stringResource(
        when {
            !realm.canCreateInviteLinks -> R.string.invite_by_email
            !realm.canInviteByEmail -> R.string.invite_by_link
            else -> R.string.invite_users_summary
        },
    ),
    onClick = onClick,
)

/** One line, as the question that follows has the name in full. */
@Composable
private fun LogOutRow(organization: String, onClick: () -> Unit) = MaterialTheme.colorScheme.error.let { color ->
    GroupRow(
        onClick = onClick,
        color = color,
        lead = { AppIcon(R.drawable.ic_symbol_logout, tint = color) },
    ) { Text(stringResource(R.string.organization_log_out, organization), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Why push notifications don't reach this phone, most pressing first. */
enum class PushProblem { BLOCKED, FAILED, MISSING }

/** Null if they come, or may soon: a registration under way is no problem yet. */
fun pushProblem(
    account: Account,
    areNotificationsAllowed: Boolean,
    progress: RegistrationProgress?,
    /** Whether the phone lacks something they need, whatever was registered before. */
    isBlockedByPhone: Boolean = false,
) = when {
    !areNotificationsAllowed -> PushProblem.BLOCKED
    account.push?.error != null -> PushProblem.FAILED
    isBlockedByPhone -> PushProblem.MISSING
    account.push?.confirmedTokenId == null && progress == RegistrationProgress.NONE -> PushProblem.MISSING
    else -> null
}

/** Says what's wrong, with the button that fixes it. */
@Composable
private fun PushProblemCard(
    problem: PushProblem,
    error: String?,
    obstacle: Int?,
    isRegistering: Boolean,
    onRetry: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
) = NoticeCard(
    stringResource(R.string.settings_push_title),
    icon = { AppIcon(R.drawable.ic_symbol_notifications_off, tint = MaterialTheme.colorScheme.error) },
    buttons = {
        when (problem) {
            PushProblem.BLOCKED -> MainButton(stringResource(R.string.settings_open_android), onOpenAndroidSettings)
            PushProblem.FAILED, PushProblem.MISSING -> MainButton(stringResource(R.string.retry), onRetry, isBusy = isRegistering)
        }
    },
) {
    Text(
        when (problem) {
            PushProblem.BLOCKED -> stringResource(R.string.settings_push_blocked)
            PushProblem.FAILED if obstacle == null -> stringResource(R.string.settings_push_error, error.orEmpty())
            PushProblem.FAILED, PushProblem.MISSING -> stringResource(obstacle ?: R.string.settings_push_missing)
        },
    )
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

/** What this phone lacks for notifications to come ([PushVersion.obstacle]), checked again each time the screen comes back. */
@Composable
private fun rememberPushObstacle(): Int? {
    val context = LocalContext.current
    var obstacle by remember { mutableStateOf(PushVersion.obstacle(context)) }
    LifecycleResumeEffect(Unit) {
        obstacle = PushVersion.obstacle(context)
        onPauseOrDispose {}
    }
    return obstacle
}

/** A page of Settings: a top bar with a back arrow, and the rest scrolling. It opens at the row of [at], if that's given. */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** What it opens at, whose row is an [AskedSettingRow]. */
    at: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val asked = rememberAskedSetting(at, scroll)
    val parts = rememberPartsOfPlace()
    Scaffold(
        topBar = { PageTopBar(title, onBack, actions = actions) },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
    ) { padding ->
        val bars = padding.behindGestureBar()
        BuiltInParts(parts) {
            CompositionLocalProvider(LocalAskedSetting provides asked) {
                Column(
                    Modifier.padding(bars).fillMaxSize().onPlaced { asked?.page = it }.verticalScroll(scroll)
                        .padding(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
                    content = content,
                )
            }
        }
    }
}
