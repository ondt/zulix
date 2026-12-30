package dev.ondt.zulix.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.ondt.zulix.InAppRequest
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.AlertWords
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.CrashRecorder
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.bots.BotFormScreen
import dev.ondt.zulix.ui.bots.BotsScreen
import dev.ondt.zulix.ui.bots.IntegrationUrlScreen
import dev.ondt.zulix.ui.channel.ChannelScreen
import dev.ondt.zulix.ui.channelform.ChannelPermissionsScreen
import dev.ondt.zulix.ui.channelform.ChannelWhoCanScreen
import dev.ondt.zulix.ui.channelform.ChannelWhoElseCanScreen
import dev.ondt.zulix.ui.channelsettings.AddSubscribersScreen
import dev.ondt.zulix.ui.channelsettings.ChannelSettingsScreen
import dev.ondt.zulix.ui.channelsettings.ChannelSubscribersScreen
import dev.ondt.zulix.ui.components.KeyboardTurn
import dev.ondt.zulix.ui.components.LocalConnection
import dev.ondt.zulix.ui.components.LocalHasNameLinks
import dev.ondt.zulix.ui.components.LocalKeyboardTurn
import dev.ondt.zulix.ui.components.LocalNewestInTopic
import dev.ondt.zulix.ui.components.LocalReconnects
import dev.ondt.zulix.ui.components.NameLinksViewModel
import dev.ondt.zulix.ui.components.OpenedConnectionSheet
import dev.ondt.zulix.ui.components.rememberConnectionView
import dev.ondt.zulix.ui.components.rememberNewestInTopic
import dev.ondt.zulix.ui.components.rememberReconnects
import dev.ondt.zulix.ui.compose.FormattingHelpScreen
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.FileAction
import dev.ondt.zulix.ui.content.FileTransferDialog
import dev.ondt.zulix.ui.content.FileTransfers
import dev.ondt.zulix.ui.content.HoldMenuSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.file
import dev.ondt.zulix.ui.content.rememberContentDirectory
import dev.ondt.zulix.ui.content.viewerSource
import dev.ondt.zulix.ui.createchannel.CreateChannelScreen
import dev.ondt.zulix.ui.createchannel.NewChannelSubscribersScreen
import dev.ondt.zulix.ui.drafts.DraftsScreen
import dev.ondt.zulix.ui.emoji.AddEmojiScreen
import dev.ondt.zulix.ui.emoji.CustomEmojiScreen
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.NextUnreadViewModel
import dev.ondt.zulix.ui.groups.AddGroupMembersScreen
import dev.ondt.zulix.ui.groups.AssignedPermissionsScreen
import dev.ondt.zulix.ui.groups.CreateGroupScreen
import dev.ondt.zulix.ui.groups.DeactivatedGroupsScreen
import dev.ondt.zulix.ui.groups.GroupMembersScreen
import dev.ondt.zulix.ui.groups.GroupPermissionsScreen
import dev.ondt.zulix.ui.groups.GroupSettingsScreen
import dev.ondt.zulix.ui.groups.GroupWhoCanScreen
import dev.ondt.zulix.ui.groups.GroupWhoElseCanScreen
import dev.ondt.zulix.ui.groups.NewGroupMembersScreen
import dev.ondt.zulix.ui.groups.RolesScreen
import dev.ondt.zulix.ui.groups.UserGroupsScreen
import dev.ondt.zulix.ui.history.EditHistoryScreen
import dev.ondt.zulix.ui.home.AllTopicsScreen
import dev.ondt.zulix.ui.home.ArchivedChannelsScreen
import dev.ondt.zulix.ui.home.BrowseChannelsScreen
import dev.ondt.zulix.ui.home.CustomizeTabsScreen
import dev.ondt.zulix.ui.home.HomeListScreen
import dev.ondt.zulix.ui.home.HomeScreen
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.HomeView
import dev.ondt.zulix.ui.home.LastChannelsViewModel
import dev.ondt.zulix.ui.home.LocalStartup
import dev.ondt.zulix.ui.home.PeopleScreen
import dev.ondt.zulix.ui.home.StartupInfo
import dev.ondt.zulix.ui.home.loadingErrors
import dev.ondt.zulix.ui.home.openedChannel
import dev.ondt.zulix.ui.invite.InvitationsScreen
import dev.ondt.zulix.ui.invite.InviteChannelsScreen
import dev.ondt.zulix.ui.invite.InviteGroupsScreen
import dev.ondt.zulix.ui.invite.InviteScreen
import dev.ondt.zulix.ui.login.ForeignShortcutScreen
import dev.ondt.zulix.ui.login.LoginOptions
import dev.ondt.zulix.ui.login.LoginScreen
import dev.ondt.zulix.ui.media.MediaViewerScreen
import dev.ondt.zulix.ui.media.ViewerTheme
import dev.ondt.zulix.ui.move.MoveMessagesScreen
import dev.ondt.zulix.ui.newconversation.NewConversationScreen
import dev.ondt.zulix.ui.newconversation.NewTopicScreen
import dev.ondt.zulix.ui.notices.AccountNotices
import dev.ondt.zulix.ui.notices.AccountNoticesViewModel
import dev.ondt.zulix.ui.notices.LocalAccountNotices
import dev.ondt.zulix.ui.organizations.LeftNote
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import dev.ondt.zulix.ui.organizations.LocalWayBack
import dev.ondt.zulix.ui.organizations.LogOutDialog
import dev.ondt.zulix.ui.organizations.NewStart
import dev.ondt.zulix.ui.organizations.OrganizationsSheet
import dev.ondt.zulix.ui.organizations.OrganizationsUi
import dev.ondt.zulix.ui.organizations.OrganizationsViewModel
import dev.ondt.zulix.ui.organizations.SwitchNote
import dev.ondt.zulix.ui.organizations.WayBack
import dev.ondt.zulix.ui.organizations.rememberAccountScreens
import dev.ondt.zulix.ui.organizations.rememberLoginStores
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.LocalOwnSheets
import dev.ondt.zulix.ui.person.OpenCard
import dev.ondt.zulix.ui.person.OpenSheet
import dev.ondt.zulix.ui.person.PersonCardSheet
import dev.ondt.zulix.ui.person.PersonCardViewModel
import dev.ondt.zulix.ui.person.ProfileListScreen
import dev.ondt.zulix.ui.person.ProfileScreen
import dev.ondt.zulix.ui.reminders.RemindersScreen
import dev.ondt.zulix.ui.scheduled.ScheduledScreen
import dev.ondt.zulix.ui.search.SearchScreen
import dev.ondt.zulix.ui.search.numberOf
import dev.ondt.zulix.ui.settings.AboutScreen
import dev.ondt.zulix.ui.settings.AccountSettingsScreen
import dev.ondt.zulix.ui.settings.AlertWordsScreen
import dev.ondt.zulix.ui.settings.AppSettingsScreen
import dev.ondt.zulix.ui.settings.ChannelNotificationsScreen
import dev.ondt.zulix.ui.settings.ConfiguredTopicsScreen
import dev.ondt.zulix.ui.settings.ConnectionLogScreen
import dev.ondt.zulix.ui.settings.CrashPrompt
import dev.ondt.zulix.ui.settings.CrashReportScreen
import dev.ondt.zulix.ui.settings.CrashReportsScreen
import dev.ondt.zulix.ui.settings.DebugScreen
import dev.ondt.zulix.ui.settings.DebugViewModel
import dev.ondt.zulix.ui.settings.EditProfileScreen
import dev.ondt.zulix.ui.settings.GoingOnScreen
import dev.ondt.zulix.ui.settings.LicenseTextScreen
import dev.ondt.zulix.ui.settings.LicensesScreen
import dev.ondt.zulix.ui.settings.LoginSettingsScreen
import dev.ondt.zulix.ui.settings.MemoryScreen
import dev.ondt.zulix.ui.settings.MessageMenuScreen
import dev.ondt.zulix.ui.settings.MutedPeopleScreen
import dev.ondt.zulix.ui.settings.NotificationSettingsScreen
import dev.ondt.zulix.ui.settings.PreferencesScreen
import dev.ondt.zulix.ui.settings.PrivacyScreen
import dev.ondt.zulix.ui.settings.PushLogScreen
import dev.ondt.zulix.ui.settings.SettingsScreen
import dev.ondt.zulix.ui.settings.StartTimesScreen
import dev.ondt.zulix.ui.settings.StorageDetailsScreen
import dev.ondt.zulix.ui.settings.StorageScreen
import dev.ondt.zulix.ui.settings.UploadsScreen
import dev.ondt.zulix.ui.settings.rememberDataImport
import dev.ondt.zulix.ui.statistics.StatisticsScreen
import dev.ondt.zulix.ui.theme.BouncyAnimationsViewModel
import dev.ondt.zulix.ui.theme.DifferencesViewModel
import dev.ondt.zulix.ui.theme.SplashTheme
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.chosenScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/**
 * What the activity was asked to show, until it has been shown: a [conversation] from a
 * notification or shortcut, a [screen]: what a bubble or the share sheet sent here, or a channel's shortcut, or a [link]. All
 * are in the account [owner].
 */
data class LaunchRequest(
    val conversation: Conversation? = null,
    val loginRedirect: Uri? = null,
    val screen: Screen? = null,
    /** To anything that opens in Zulix, see [isZulipLink]. */
    val link: String? = null,
    val owner: ShortcutOwner? = null,
    /** Another app shared something for [conversation], or the [link], and back returns to that app. */
    val isShared: Boolean = false,
    /** The [screen] opens above whatever is open there, which back returns to. The others take the place of that. */
    val isOnTop: Boolean = false,
) {
    /**
     * What the app starts with below the [screen], if nothing of it is left: where the screen was opened from. Search results
     * are no screen by themselves.
     */
    val below: Screen? get() = (screen as? Screen.MediaViewer)?.feed?.takeIf { isOnTop && !it.isFound }
}

/**
 * A conversation's bubble: its feed, and what opens over it (images, videos, a message's history, moving messages,
 * search in it, drafts and scheduled messages).
 * Everything else, another conversation or the app's other screens, opens in the full app.
 */
class Bubble(val conversation: Conversation, val openInApp: (Screen) -> Unit) {
    fun keeps(screen: NavKey, root: NavKey?) = when (screen) {
        is Screen.Feed -> screen.narrow == (root as? Screen.Feed)?.narrow

        is Screen.MediaViewer, is Screen.EditHistory, is Screen.MoveMessages, is Screen.Drafts,
        Screen.Scheduled,
        -> true

        is Screen.Search -> screen.scope != null

        else -> false
    }
}

/**
 * Shortcuts that earlier versions made spell out the display name of the empty topic ("general chat"); the app knows
 * it by "". In other letters, such as "General chat", it's a topic like any other.
 */
fun Conversation.withEmptyTopic(emptyTopicName: String): Conversation =
    if (this is Conversation.Topic && topic == emptyTopicName) Conversation.Topic(channelId, "") else this

/** The login to show over the app: to a new organization, or to one again. [from] is the account whose screens it's asked for on. */
private data class AskedLogin(val screen: Screen.AddOrganization, val from: String?) {
    companion object {
        val Saver = Saver<AskedLogin?, List<String>>(
            save = { asked -> asked?.let { listOf(it.screen.address, it.screen.again.orEmpty(), it.from.orEmpty()) } },
            restore = { (address, again, from) ->
                AskedLogin(Screen.AddOrganization(address, again.ifEmpty { null }), from.ifEmpty { null })
            },
        )
    }
}

@Composable
fun ZulixApp(state: SessionState, request: LaunchRequest?, onRequestHandled: () -> Unit) {
    val organizations = hiltViewModel<OrganizationsViewModel>()
    val list = organizations.list.collectAsStateWithLifecycle().value
    val note by organizations.note.collectAsStateWithLifecycle()
    val isReady by organizations.isReady.collectAsStateWithLifecycle()
    if (state == SessionState.Loading || list == null || !isReady) return Box(Modifier) // the splash screen covers this
    val login = state as? SessionState.LoggedIn
    val ended = (state as? SessionState.LoggedOut)?.ended
    val isAnyOpen = login != null || ended != null
    var showsList by rememberSaveable { mutableStateOf(false) }
    // A login asked for here. While an account is open, it becomes one of its screens.
    var asksLogin by rememberSaveable(stateSaver = AskedLogin.Saver) { mutableStateOf(null) }
    val shownId = login?.account?.key?.id
    fun askLogin(screen: Screen.AddOrganization) {
        asksLogin = AskedLogin(screen, from = shownId)
    }
    // Another organization opened instead.
    if (login != null && asksLogin != null && asksLogin?.from != shownId) asksLogin = null
    val screens = rememberAccountScreens(list)
    val changes = remember { mutableStateOf<ScreenChanges?>(null) }

    @Composable
    fun uiFor(account: AccountKey?) = remember(list, organizations, account) {
        OrganizationsUi(list, account, openList = { showsList = true }, organizations::open, organizations::logOut)
    }

    // What's asked for from outside doesn't open under it. Logging out of the last one leaves nothing to list.
    if (showsList && (request != null || list.all.isEmpty())) showsList = false

    val asked = request?.owner
    val foreign = asked?.takeIf { it.account != login?.account?.key }
    if (foreign != null) {
        val context = LocalContext.current
        val owner = remember(foreign) { ShortcutOwner.ofShortcuts(context, foreign) }
        if (owner == null) return LaunchedEffect(foreign) { onRequestHandled() }
        return ThemeOf(login, isAnyOpen) {
            SideEffect { CrashRecorder.screens = "ForeignShortcut" }
            ForeignShortcutScreen(
                owner,
                onLogIn = {
                    askLogin(Screen.AddOrganization(owner.serverAddress, again = list.find(owner.account)?.key?.id))
                    onRequestHandled()
                },
                onBack = onRequestHandled,
            )
        }
    }
    if (login == null) {
        ThemeOf(login, isAnyOpen) {
            LoggedOutApp(state as SessionState.LoggedOut, uiFor(ended?.key), asksLogin?.screen, request?.loginRedirect, onRequestHandled) {
                asksLogin = null
            }
        }
    } else {
        // Another organization fades in over the last one, like the tabs.
        screens.show(login) { hasScreens, isFirst -> organizations.newStart(login.account.key, hasScreens, isFirst) }
        val key = login.screensKey
        val switch = rememberTabSwitch(key, backTo = key, enabled = false, onBack = {})
        TabCrossfade(switch, Color.Transparent, Modifier.fillMaxSize()) { shown ->
            screens.Content(shown) { its, isReturn, firstTab, newStart ->
                val isOpen = shown == key
                CompositionLocalProvider(LocalOrganizations provides uiFor(its.account.key)) {
                    LoggedInApp(
                        its,
                        request.takeIf { isOpen },
                        onRequestHandled,
                        isReturn = isReturn,
                        firstTab = firstTab,
                        newStart = newStart,
                        asksLogin = asksLogin?.screen.takeIf { isOpen },
                        onLoginAsked = { asksLogin = null },
                        note = (note as? SwitchNote.Opened)?.takeIf { isOpen && it.here == its.account.key },
                        onDropNote = organizations::dropNote,
                        changesOfOpen = changes.takeIf { isOpen },
                    )
                }
            }
        }
    }
    ThemeOf(login, isAnyOpen) {
        Box(Modifier.fillMaxSize()) {
            val left = note as? SwitchNote.LoggedOut
            LeftNote(left) { left?.let(organizations::dropNote) }
        }
        if (showsList) {
            // Every sheet asks for one. This one is above all organizations, and shows nothing of what's in them.
            val nobody = remember { ContentEnvironment(realmUrl = "", selfUserId = 0, use24HourTime = false) }
            CompositionLocalProvider(LocalContentEnvironment provides nobody, LocalScreenChanges provides changes.value) {
                OrganizationsSheet(
                    list,
                    onDismiss = { showsList = false },
                    onOpen = organizations::switchTo,
                    onLogInAgain = { key -> list.find(key)?.let { askLogin(Screen.AddOrganization(it.serverAddress, it.key.id)) } },
                    onAdd = { askLogin(Screen.AddOrganization()) },
                    organizations::draftCount,
                    organizations::logOut,
                )
            }
        }
    }
}

/** The login, while no account is open: to the first organization, or to the open one again, whose login the server ended. */
@Composable
private fun LoggedOutApp(
    state: SessionState.LoggedOut,
    organizations: OrganizationsUi,
    asked: Screen.AddOrganization?,
    redirect: Uri?,
    onRedirectHandled: () -> Unit,
    onCloseAsked: () -> Unit,
) {
    SideEffect { CrashRecorder.screens = "Login" }
    val ended = state.ended
    val isFirst = ended == null
    // Without any account, what was asked for only fills in the address.
    if (asked != null && !isFirst && asked.again != ended?.key?.id) {
        BackHandler(onBack = onCloseAsked)
        AddOrganizationScreen(asked, organizations, redirect, onRedirectHandled, onCloseAsked)
    } else {
        var isRemoving by remember { mutableStateOf(false) }
        // Only with nothing here yet, as after a new installation. Otherwise it's in the settings.
        val import = if (organizations.list.all.isEmpty()) rememberDataImport() else null
        LoginScreen(
            redirect,
            onRedirectHandled,
            LoginOptions(
                again = ended,
                onOthers = organizations.openList.takeIf { organizations.list.hasSeveral },
                onRemove = { isRemoving = true }.takeIf { ended != null },
                onImport = import,
            ),
            address = ended?.serverAddress ?: asked?.address.orEmpty(),
            onDone = { onCloseAsked() },
        )
        if (isRemoving && ended != null) RemoveDialog(ended, organizations) { isRemoving = false }
    }
    CrashPrompt()
}

/** The login to one more organization, or to one again whose login the server ended. */
@Composable
private fun AddOrganizationScreen(
    screen: Screen.AddOrganization,
    organizations: OrganizationsUi,
    redirect: Uri?,
    onRedirectHandled: () -> Unit,
    onClose: () -> Unit,
) {
    // As it was on opening: logging in changes it before this closes.
    val again = remember(screen) { organizations.list.all.find { it.key.id == screen.again && it.hasEnded } }
    var isRemoving by remember { mutableStateOf(false) }
    LoginScreen(
        redirect,
        onRedirectHandled,
        LoginOptions(again, onClose, onRemove = { isRemoving = true }.takeIf { again != null }),
        address = again?.serverAddress ?: screen.address,
        onDone = { onClose() },
    )
    if (isRemoving && again != null) {
        RemoveDialog(again, organizations, onRemoved = onClose) { isRemoving = false }
    }
}

@Composable
private fun RemoveDialog(account: Account, organizations: OrganizationsUi, onRemoved: () -> Unit = {}, onDismiss: () -> Unit) {
    val drafts = hiltViewModel<OrganizationsViewModel>()
    LogOutDialog(account, organizations.list.nameOf(account), drafts::draftCount, onDismiss) {
        onDismiss()
        organizations.logOut(account)
        onRemoved()
    }
}

/** The theme with the choices of the account that's open, if one is: [isAnyOpen] is also true for one whose [login] ended. */
@Composable
private fun ThemeOf(login: SessionState.LoggedIn?, isAnyOpen: Boolean, content: @Composable () -> Unit) {
    val isBouncy by hiltViewModel<BouncyAnimationsViewModel>().isOn.collectAsStateWithLifecycle()
    val differences by hiltViewModel<DifferencesViewModel>().chosen.collectAsStateWithLifecycle()
    val realm = login?.session?.state?.collectWithoutUnreadsAndColors()?.value
    val scheme = chosenScheme(if (isAnyOpen) realm?.settings?.colorScheme else ColorScheme.AUTOMATIC)
    SplashTheme(scheme)
    ZulixTheme(scheme ?: ColorScheme.AUTOMATIC, isBouncy, differences) {
        SystemBarIcons(isDarkTheme = ZulixTheme.colors.isDark)
        content()
    }
}

/**
 * A conversation's bubble. It starts once the server's settings tell the empty topic's name,
 * which the conversation of an earlier version's notification may spell out.
 */
@Composable
fun BubbleApp(state: SessionState.LoggedIn, conversation: Conversation, openInApp: (Screen) -> Unit) {
    key(state.key) {
        val realm by state.session.state.collectAsStateWithLifecycle()
        val scheme = chosenScheme(realm?.settings?.colorScheme)
        var bubble by remember { mutableStateOf(realm?.let { Bubble(conversation.withEmptyTopic(it.emptyTopicName), openInApp) }) }
        LaunchedEffect(realm == null) {
            val emptyName = realm?.emptyTopicName ?: return@LaunchedEffect
            if (bubble == null) bubble = Bubble(conversation.withEmptyTopic(emptyName), openInApp)
        }
        val ready = bubble
        when {
            scheme == null -> Unit // only a moment, rather than the wrong theme
            ready == null -> ZulixTheme(scheme) { Surface(Modifier.fillMaxSize()) {} }
            else -> LoggedInApp(state, request = null, onRequestHandled = {}, bubble = ready)
        }
    }
}

@Composable
private fun LoggedInApp(
    state: SessionState.LoggedIn,
    request: LaunchRequest?,
    onRequestHandled: () -> Unit,
    bubble: Bubble? = null,
    /** Whether another account was open since this one last was. */
    isReturn: Boolean = false,
    firstTab: HomeView? = null,
    /** If it has none of its earlier screens. */
    newStart: NewStart? = null,
    asksLogin: Screen.AddOrganization? = null,
    onLoginAsked: () -> Unit = {},
    note: SwitchNote.Opened? = null,
    onDropNote: (SwitchNote) -> Unit = {},
    /** Where to put its [ScreenChanges], for what's above all organizations. Null unless this one is open. */
    changesOfOpen: MutableState<ScreenChanges?>? = null,
) {
    val debugOptions by hiltViewModel<DebugViewModel>().effective.collectAsStateWithLifecycle()
    val isBouncy by hiltViewModel<BouncyAnimationsViewModel>().isOn.collectAsStateWithLifecycle()
    val differences by hiltViewModel<DifferencesViewModel>().chosen.collectAsStateWithLifecycle()
    val hasNameLinks by hiltViewModel<NameLinksViewModel>().isOn.collectAsStateWithLifecycle()
    val realm by state.session.state.collectWithoutUnreadsAndColors()

    /** Only for the sheets, which show channels too. */
    val realmOfSheets by state.session.state.collectWithoutUnreads()
    // Starts with what a notification opens, rather than showing the home screen first.
    val asked = if (bubble == null) request?.let { it.screen ?: it.conversation?.toScreen() } else bubble.conversation.toScreen()
    val left = remember { newStart?.left?.takeIf { (asked == null || request?.isOnTop == true) && request?.link == null } }
    val opensWith = left?.screens?.let { it + listOfNotNull(asked) }
        ?: listOfNotNull(Screen.Home.takeIf { bubble == null }, request?.below, asked)
    val backStack = rememberNavBackStack(*opensWith.toTypedArray<NavKey>())

    /** Whether a channel on the back stack shows its topics or its feed, which is no step of its own. */
    val showsTopics = remember { mutableStateMapOf<NavKey, Boolean>() }
    // Asked once, by the home screen.
    val returned = remember { AtomicBoolean(isReturn) }
    var isTidy by remember { mutableStateOf(!isReturn) }
    if (!isTidy) {
        // The login that led to the other account is done.
        while (backStack.lastOrNull() is Screen.AddOrganization) backStack.removeAt(backStack.lastIndex)
        isTidy = true
    }
    // Where in the stack what was asked for from outside is.
    var askedAt by rememberSaveable { mutableIntStateOf(1) }
    // Back leads from there to the app that shared something, which is right behind this one.
    var returnsToSharer by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transforms = remember { ContainerTransform() }
    val focus = LocalFocusManager.current
    val lastChannels = hiltViewModel<LastChannelsViewModel>()
    fun recordChannel(screen: NavKey) {
        screen.openedChannel(state.session.state.value)?.let { lastChannels.onOpened(state.account.key, it) }
    }
    val trail = if (bubble == null) rememberConversationTrail() else null
    fun navigate(screen: NavKey) {
        if (bubble != null && !bubble.keeps(screen, backStack.firstOrNull())) return bubble.openInApp(screen as Screen)
        recordChannel(screen)
        if (backStack.lastOrNull() == screen) return
        trail?.onOpen(screen)
        transforms.willNavigate(screen, backStack)
        // The keyboard goes down as the screen comes in, unless that has a field for it at once.
        if (screen !is Screen.Search && screen !is Screen.NewConversation) focus.clearFocus(force = true)
        backStack.add(screen)
    }
    fun generalChatOnly(channelId: Int) = realm?.channels?.get(channelId)?.isGeneralChatOnly == true
    val homeStates = remember(context) { HomeStates.get(context) }
    fun back() {
        // The home lists may be a moment old while they aren't shown: going back brings them up to date first.
        scope.launch { homeStates.freshen(state) }
        if (backStack.size <= 1) return
        focus.clearFocus(force = true)
        trail?.onBack()
        backStack.removeAt(backStack.lastIndex)
    }

    /** To the message box of [conversation], which may be under this screen. */
    fun goOnWriting(conversation: Conversation) {
        val below = backStack.getOrNull(backStack.lastIndex - 1) as? Screen.Feed
        if (below?.narrow == Narrow.InConversation(conversation)) back() else navigate(conversation.toScreen())
    }

    if (bubble == null) {
        KeepLeftScreens(state) {
            backStack.map { screen ->
                val channelId =
                    (screen as? Screen.ChannelTopics)?.channelId ?: ((screen as? Screen.Feed)?.narrow as? Narrow.InChannel)?.channelId
                when {
                    channelId == null -> screen as Screen
                    showsTopics[screen] == true -> Screen.ChannelTopics(channelId)
                    showsTopics[screen] == false -> Screen.Feed(Narrow.InChannel(channelId))
                    else -> screen as Screen
                }
            }
        }
        // What moved or went away meanwhile, wherever you are by now.
        LaunchedEffect(left) {
            for ((screen, now) in left?.changed(state.session).orEmpty()) {
                val index = backStack.indexOf(screen)
                if (index <= 0) continue
                if (now == null) backStack.removeAt(index) else backStack[index] = now
            }
        }
        AskForNotifications()
    }
    TellUnseenFailures(state.session)
    // For crash reports: which screens were open, by name only.
    LaunchedEffect(backStack) {
        // R8 drops InnerClasses attributes, and then a nested class's simple name still has its outer class: "Screen$Home".
        snapshotFlow { backStack.joinToString(" > ") { it::class.simpleName?.substringAfterLast('$') ?: "?" } }
            .collect { CrashRecorder.screens = it }
    }
    LaunchedEffect(request, realm == null) {
        val screen = request?.screen
        val conversation = request?.conversation
        if (screen == null && conversation == null) {
            if (request?.owner != null && request.link == null) onRequestHandled()
            return@LaunchedEffect
        }
        // Earlier versions' shortcuts spell out the display name of the empty topic, so this needs the server's settings first.
        val emptyName = realm?.emptyTopicName ?: return@LaunchedEffect
        val target = screen ?: conversation!!.withEmptyTopic(emptyName).toScreen()
        if (backStack.lastOrNull() != target) {
            if (!request.isOnTop) while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            navigate(target)
        } else {
            recordChannel(target)
        }
        askedAt = backStack.lastIndex
        returnsToSharer = request.isShared
        onRequestHandled()
    }
    if (returnsToSharer) {
        LaunchedEffect(askedAt) {
            snapshotFlow { backStack.lastIndex }.first { it < askedAt }
            returnsToSharer = false
        }
        // Once you've left Zulix, what's behind it can be any app.
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) returnsToSharer = false }
    }

    LaunchedEffect(asksLogin) {
        if (asksLogin == null) return@LaunchedEffect
        navigate(asksLogin)
        onLoginAsked()
    }
    // The browser's answer goes to the login that opened it, or to a new one if Android closed that meanwhile.
    val redirect = request?.loginRedirect
    LaunchedEffect(redirect) {
        if (redirect != null && backStack.lastOrNull() !is Screen.AddOrganization) navigate(Screen.AddOrganization())
    }

    val organizations = LocalOrganizations.current
    val wayBack = remember(note, organizations) {
        val list = organizations?.list
        val here = list?.find(note?.here)
        val before = list?.find(note?.back)?.takeUnless { it.hasEnded }
        if (note == null || here == null || before == null) return@remember null
        WayBack(list.nameOf(here), list.nameOf(before), onBack = { organizations.open(before.key) }, onDismiss = { onDropNote(note) })
    }
    if (note != null) {
        // It's for what was opened, so it goes when you leave that.
        LaunchedEffect(note, askedAt) {
            snapshotFlow { backStack.lastIndex }.dropWhile { it < askedAt }.first { it < askedAt }
            onDropNote(note)
        }
    }

    val stores = rememberLoginStores(state)
    val owner = rememberViewModelStoreOwner(stores)
    val people = hiltViewModel<PersonCardViewModel>(owner)
    val files = hiltViewModel<FileTransfers>(owner)
    fun openPerson(userId: Int, conversation: Conversation? = null) {
        people.card = OpenCard(state, userId, conversation)
    }

    fun open(sheet: HasSheet, hadKeyboard: Boolean = false) {
        people.sheet = OpenSheet(state, sheet, backStack.lastOrNull(), hadKeyboard)
    }

    val nextUnread = hiltViewModel<NextUnreadViewModel>(owner)
    val noticesModel = hiltViewModel<AccountNoticesViewModel>(owner)
    val notices = remember(noticesModel) { if (bubble == null) AccountNotices(noticesModel, ::navigate) else null }
    trail?.follow(backStack, scope, nextUnread, ::navigate, ::back)
    if (trail != null) LaunchedEffect(trail, nextUnread) { trail.watchTopics(nextUnread) }
    val side = trail?.let { rememberConversationSwipe(backStack, it, nextUnread) }

    // From a bubble, the browser and other apps open full screen.
    val browsers = hiltViewModel<LinkBrowserViewModel>()
    val others = hiltViewModel<OrganizationsViewModel>().list
    val links = remember(state) {
        LinkOpener(
            context, scope, state.session.api, state.account.userId, ::navigate,
            onOpenPerson = { openPerson(it) },
            onOpenSheet = { open(it) },
            newTask = bubble != null,
            browser = { browsers.chosen.value },
            openElsewhere = { link ->
                // It opens as a notification does.
                val owner = others.value?.ownerOfLink(link)
                owner?.let { context.startActivity(InAppRequest.intent(context, LaunchRequest(link = link, owner = ShortcutOwner(it)))) }
                owner != null
            },
            placeOf = { state.session.placeNow(it, state.account.userId) },
            shown = { backStack.lastOrNull() },
        ) { state.session.state.value }
    }
    val resources = LocalResources.current
    LaunchedEffect(request, realm == null) {
        val link = request?.link
        if (link == null || realm == null) return@LaunchedEffect
        val isOpen = links.follow(link) {
            people.sheet = null
            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        }
        if (isOpen) {
            askedAt = backStack.lastIndex
            returnsToSharer = request.isShared && askedAt > 0
            val opened = backStack.last()
            if (wayBack != null && opened !is Screen.Feed && opened !is Screen.ChannelTopics) {
                // Only those two have a place for the way back.
                Toast.makeText(context, resources.getString(R.string.organization_now_in, wayBack.here), Toast.LENGTH_LONG).show()
                wayBack.onDismiss()
            }
        }
        onRequestHandled()
    }
    if (bubble == null) {
        // Like the web app, a new account starts with what Welcome Bot wrote, unless something else was asked for.
        LaunchedEffect(realm == null) {
            val welcome = realm?.welcomeToOpen() ?: return@LaunchedEffect
            if (request == null && backStack.size == 1) navigate(welcome.toScreen())
            try {
                state.session.api.markOnboardingStepRead(STEP_WELCOME)
            } catch (_: IOException) {
                // Then it opens once more at the next start.
            } catch (_: ZulipException) {
            }
        }
    }
    val use24Hour = use24HourTime(realm?.settings)
    val emojiset = realm?.settings?.emojiset ?: Emojiset.GOOGLE
    val selfGroupIds = realm?.selfGroupIds ?: emptySet()
    val mediaPreviewSize = realm?.mediaPreviewSize ?: 100
    val animatesImagePreviews = realm?.settings?.animateImagePreviews == "always"
    val directory = rememberContentDirectory(realm)
    val alertWords = remember(realm?.alertWords) { AlertWords(realm?.alertWords.orEmpty()) }
    val codePlaygrounds = remember(realm?.codePlaygrounds) { CodePlaygrounds(realm?.codePlaygrounds.orEmpty()) }
    val environment = remember(
        state, use24Hour, links, emojiset, selfGroupIds, mediaPreviewSize, animatesImagePreviews, directory, alertWords,
        codePlaygrounds,
    ) {
        ContentEnvironment(
            realmUrl = state.account.realmUrl, selfUserId = state.account.userId, use24HourTime = use24Hour,
            emojiset = emojiset, selfGroupIds = selfGroupIds, directory = directory, alertWords = alertWords,
            codePlaygrounds = codePlaygrounds,
            mediaPreviewSize = mediaPreviewSize, animatesImagePreviews = animatesImagePreviews,
            onOpenLink = links::open,
            targetOf = links::targetOf,
            onHold = { people.held = it },
            onFile = files::start,
            onOpenPerson = ::openPerson,
            onOpenGroup = { groupId, conversation -> open(HasSheet.Group(groupId, conversation)) },
            onOpenHeld = ::open,
            onOpenVideo = links::openVideo,
            onOpenInViewer = { navigate(Screen.MediaViewer(listOf(it))) },
        )
    }

    fun here() = ((backStack.lastOrNull() as? Screen.Feed)?.narrow as? Narrow.InConversation)?.conversation

    /** The conversation on the screen that a sheet is opened on, also while another screen already comes in. */
    @Composable
    fun rememberHere(): () -> Conversation? {
        val index = remember { backStack.lastIndex }
        return { ((backStack.getOrNull(index) as? Screen.Feed)?.narrow as? Narrow.InConversation)?.conversation }
    }

    val hereNow = remember(backStack) { ::here }

    // For those opened from a sheet, as a step in it.
    val ownSheets = rememberOwnSheets(state, { realmOfSheets }, people, { rememberHere() }, ::navigate)

    val scheme = chosenScheme(realm?.settings?.colorScheme) ?: ColorScheme.AUTOMATIC
    ZulixTheme(scheme, isBouncy, differences) {
        // The app does it for whichever account is open, as another one's screens may still be fading out.
        if (bubble != null) SystemBarIcons(isDarkTheme = ZulixTheme.colors.isDark)
        val startup =
            remember(state) {
                val session = state.session
                StartupInfo(session.running, session::since, session.hasAnswered, session.loadingErrors(), state.account.serverAddress)
            }
        val connection = rememberConnectionView(state.session)
        CompositionLocalProvider(
            LocalContentEnvironment provides environment,
            LocalReconnects provides rememberReconnects(state.session.status),
            LocalOwnSheets provides ownSheets,
            LocalHere provides hereNow,
            LocalContainerTransform provides transforms,
            LocalSideSwipe provides side,
            LocalConversationTrail provides trail,
            LocalStartup provides startup,
            LocalAccountNotices provides notices,
            LocalConnection provides connection,
            LocalDebugOptions provides debugOptions,
            LocalHasNameLinks provides hasNameLinks,
            LocalNewestInTopic provides rememberNewestInTopic(state.session),
        ) {
            Surface(Modifier.fillMaxSize()) {
                OpenedConnectionSheet(connection)
                val places = rememberPlaces<Any>()
                val changes = remember(places) { ScreenChanges(backStack, places) }
                DisposableEffect(changes, changesOfOpen) {
                    changesOfOpen?.value = changes
                    onDispose { if (changesOfOpen?.value === changes) changesOfOpen.value = null }
                }
                val turn = remember { KeyboardTurn() }
                val systemBack = rememberScreenBack(backStack, places::outdateBelow) {
                    homeStates.freshen(state)
                    places.wakeBelow()
                }
                val gestures = remember(systemBack) { systemBack.decorator<NavKey>() }
                val morphs = remember(transforms, systemBack) { transforms.decorator<NavKey>(systemBack) }
                // The screens, and everything on them, get Android's back through systemBack.
                CompositionLocalProvider(
                    LocalNavigationEventDispatcherOwner provides systemBack,
                    LocalScreenBack provides systemBack,
                    LocalScreenChanges provides changes,
                    LocalKeyboardTurn provides turn,
                ) {
                    ScreenStack(
                        backStack = backStack,
                        onBack = ::back,
                        places = places,
                        decorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(stores),
                            gestures,
                            morphs,
                        ),
                        // A screen opened from a spot grows out of it and shrinks back into it.
                        moveOf = { from, to, step ->
                            when {
                                transforms.opens(if (step == ScreenStep.FORWARD) to else from) -> ScreenMotion.Container
                                step == ScreenStep.FORWARD -> ScreenMotion.Forward
                                step == ScreenStep.BACK -> ScreenMotion.Backward
                                else -> ScreenMotion.BackwardAfterGesture
                            }
                        },
                        modifier = trail?.still?.run { Modifier.drawStillButtons() } ?: Modifier,
                        side = side,
                        isReturn = { trail?.isReturn(it) == true },
                        entryProvider = entryProvider {
                            entry<Screen.Home>(metadata = Kept.metadata) {
                                HomeScreen(
                                    state.account.serverAddress,
                                    ::navigate,
                                    isCurrent = backStack.size == 1,
                                    isReturn = { returned.getAndSet(false) },
                                    firstTab = firstTab,
                                    isOnMore = newStart?.isOnMore == true,
                                )
                            }
                            entry<Screen.AddOrganization> { screen ->
                                if (organizations == null) return@entry
                                AddOrganizationScreen(screen, organizations, redirect, onRequestHandled) { backStack.remove(screen) }
                            }
                            entry<Screen.Feed>(metadata = Kept.metadata) { screen ->
                                // Before the feed's own, which come first, such as to close the tray.
                                val isShared = returnsToSharer && backStack.lastIndex == askedAt && backStack.last() == screen
                                BackHandler(isShared) { activity?.moveTaskToBack(true) }
                                WithWayBack(wayBack.takeIf { backStack.getOrNull(askedAt) == screen }) {
                                    val onReplace = { new: Screen ->
                                        val index = backStack.lastIndexOf(screen)
                                        when {
                                            index < 0 -> Unit
                                            trail != null && new is Screen.Feed -> trail.replace(index, new)
                                            else -> backStack[index] = new
                                        }
                                    }
                                    val channelId = (screen.narrow as? Narrow.InChannel)?.channelId
                                    if (channelId != null) {
                                        ChannelScreen(
                                            channelId,
                                            screen,
                                            startWithTopics = false,
                                            generalChatOnly(channelId),
                                            ::back,
                                            ::navigate,
                                            onReplace,
                                            onView = { showsTopics[screen] = it },
                                        )
                                    } else {
                                        // A bubble's own conversation has nowhere to go up to: back closes the bubble.
                                        val isBubbleRoot = bubble != null && backStack.firstOrNull() == screen
                                        FeedScreen(screen, if (isBubbleRoot) null else ::back, ::navigate, onReplace)
                                    }
                                }
                            }
                            entry<Screen.HomeList>(metadata = Kept.metadata) {
                                HomeListScreen(it.view, state.account.serverAddress, ::back, ::navigate)
                            }
                            entry<Screen.Drafts> { screen ->
                                DraftsScreen(screen.from, ::back, ::navigate, ::goOnWriting)
                            }
                            entry<Screen.Scheduled> { ScheduledScreen(::back, ::goOnWriting) }
                            entry<Screen.Reminders> { RemindersScreen(::back, ::navigate) }
                            entry<Screen.ChannelTopics>(metadata = Kept.metadata) {
                                WithWayBack(wayBack.takeIf { _ -> backStack.getOrNull(askedAt) == it }) {
                                    ChannelScreen(
                                        it.channelId,
                                        it.feed,
                                        startWithTopics = true,
                                        generalChatOnly(it.channelId),
                                        ::back,
                                        ::navigate,
                                        onReplace = {},
                                        onView = { isTopics -> showsTopics[it] = isTopics },
                                    )
                                }
                            }
                            entry<Screen.NewConversation>(metadata = { ContainerTransform.metadata(it) }) { screen ->
                                NewConversationScreen(
                                    screen.isDirect,
                                    ::back,
                                    onStart = {
                                        back()
                                        navigate(it.toScreen())
                                    },
                                    onPickChannel = { navigate(Screen.NewTopic(it)) },
                                )
                            }
                            entry<Screen.NewTopic>(metadata = { ContainerTransform.metadata(it) }) { screen ->
                                NewTopicScreen(
                                    screen.channelId,
                                    ::back,
                                    ::navigate,
                                    onOpen = {
                                        back()
                                        if (backStack.lastOrNull() is Screen.NewConversation) back()
                                        navigate(it)
                                    },
                                )
                            }
                            entry<Screen.MediaViewer>(metadata = { ContainerTransform.metadata(it) }) {
                                ViewerTheme {
                                    MediaViewerScreen(
                                        it,
                                        environment::absolute,
                                        ::back,
                                        onOpenExternally = {
                                            when (it.kind) {
                                                MediaKind.VIDEO -> links.openVideo(it.url, isFile = true)
                                                else -> links.open(it.url)
                                            }
                                        },
                                    )
                                }
                            }
                            entry<Screen.Profile> { profile ->
                                ProfileScreen(profile, ::back, onNavigate = {
                                    // Often a message to them, or a mention, in the conversation it was opened from.
                                    if (it == backStack.getOrNull(backStack.lastIndex - 1)) back() else navigate(it)
                                })
                            }
                            entry<Screen.ProfileList> { ProfileListScreen(it, ::back, ::navigate) }
                            entry<Screen.EditHistory> { EditHistoryScreen(it, ::back) }
                            entry<Screen.MoveMessages> { screen ->
                                // The move may end just as you go back yourself.
                                MoveMessagesScreen(screen, onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            // Never by what's searched for, as errors may name the key.
                            entry<Screen.Search>(metadata = Kept.metadata, clazzContentKey = { "Search ${numberOf(it)}" }) {
                                SearchScreen(it, ::back, ::navigate)
                            }
                            // The same goes for what's typed here.
                            entry<Screen.BrowseChannels>(
                                metadata = Kept.metadata,
                                clazzContentKey = { "BrowseChannels ${numberOf(it)}" },
                            ) { BrowseChannelsScreen(it, ::back, ::navigate) }
                            entry<Screen.AllTopics>(metadata = Kept.metadata, clazzContentKey = { "AllTopics ${numberOf(it)}" }) {
                                AllTopicsScreen(it, ::back, ::navigate)
                            }
                            // Named by number too: errors may name the key, and it has a topic's name.
                            entry<Screen.People>(metadata = Kept.metadata, clazzContentKey = { "People ${numberOf(it)}" }) { screen ->
                                PeopleScreen(screen.from, ::back, onNavigate = {
                                    // Often the conversation it was opened from.
                                    val before = backStack.getOrNull(backStack.lastIndex - 1) as? Screen.Feed
                                    if (it is Screen.Feed && it.narrow == before?.narrow) back() else navigate(it)
                                })
                            }
                            entry<Screen.ArchivedChannels>(metadata = Kept.metadata) { ArchivedChannelsScreen(::back, ::navigate) }
                            entry<Screen.CreateChannel> { screen ->
                                CreateChannelScreen(
                                    screen.folderId,
                                    // It may be created just as you go back yourself.
                                    onClose = { if (backStack.lastOrNull() == screen) back() },
                                    onCreated = { channelId ->
                                        noticesModel.onChannelCreated(channelId)
                                        if (backStack.lastOrNull() == screen) {
                                            back()
                                            navigate(Screen.ChannelTopics(channelId))
                                        }
                                    },
                                    ::navigate,
                                )
                            }
                            entry<Screen.NewChannelSubscribers> { NewChannelSubscribersScreen(::back) }
                            entry<Screen.ChannelSettings> { screen ->
                                // It may be saved just as you go back yourself.
                                ChannelSettingsScreen(
                                    screen.channelId,
                                    onClose = { if (backStack.lastOrNull() == screen) back() },
                                    ::navigate,
                                )
                            }
                            entry<Screen.ChannelPermissions> { ChannelPermissionsScreen(it.channelId, ::back, ::navigate) }
                            entry<Screen.ChannelWhoCan> { ChannelWhoCanScreen(it.permission, it.channelId, ::back, ::navigate) }
                            entry<Screen.ChannelWhoElseCan> { ChannelWhoElseCanScreen(it.permission, it.channelId, ::back) }
                            entry<Screen.ChannelSubscribers> { ChannelSubscribersScreen(it.channelId, ::back, ::navigate) }
                            entry<Screen.AddSubscribers> { screen ->
                                AddSubscribersScreen(screen.channelId, onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            entry<Screen.UserGroups>(metadata = Kept.metadata) { UserGroupsScreen(::back, ::navigate) }
                            entry<Screen.Roles>(metadata = Kept.metadata) { RolesScreen(::back) }
                            entry<Screen.DeactivatedGroups>(metadata = Kept.metadata) { DeactivatedGroupsScreen(::back) }
                            entry<Screen.CreateGroup> { screen ->
                                CreateGroupScreen(
                                    // It may be created just as you go back yourself.
                                    onClose = { if (backStack.lastOrNull() == screen) back() },
                                    onCreated = { groupId ->
                                        if (backStack.lastOrNull() == screen) {
                                            back()
                                            open(HasSheet.Group(groupId))
                                        }
                                    },
                                    ::navigate,
                                )
                            }
                            entry<Screen.NewGroupMembers> { NewGroupMembersScreen(::back) }
                            entry<Screen.GroupSettings> { screen ->
                                // It may be saved just as you go back yourself.
                                GroupSettingsScreen(
                                    screen.groupId,
                                    onClose = { if (backStack.lastOrNull() == screen) back() },
                                    ::navigate,
                                )
                            }
                            entry<Screen.GroupPermissions> { GroupPermissionsScreen(it.groupId, ::back, ::navigate) }
                            entry<Screen.GroupWhoCan> { GroupWhoCanScreen(it.permission, it.groupId, ::back, ::navigate) }
                            entry<Screen.GroupWhoElseCan> { GroupWhoElseCanScreen(it.permission, it.groupId, ::back) }
                            entry<Screen.AssignedPermissions> { AssignedPermissionsScreen(it.groupId, ::back) }
                            entry<Screen.GroupMembers> { GroupMembersScreen(it.groupId, ::back, ::navigate) }
                            entry<Screen.AddGroupMembers> { screen ->
                                AddGroupMembersScreen(screen.groupId, onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            entry<Screen.CustomEmoji>(metadata = Kept.metadata) { CustomEmojiScreen(::back, ::navigate) }
                            entry<Screen.AddEmoji> { screen ->
                                // It may be added just as you go back yourself.
                                AddEmojiScreen(onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            entry<Screen.Invite> { screen ->
                                // They may be sent just as you go back yourself.
                                InviteScreen(screen.way, onClose = { if (backStack.lastOrNull() == screen) back() }, ::navigate)
                            }
                            entry<Screen.InviteChannels> { InviteChannelsScreen(it.way, ::back) }
                            entry<Screen.InviteGroups> { InviteGroupsScreen(it.way, ::back) }
                            entry<Screen.Invitations> { InvitationsScreen(::back) }
                            entry<Screen.Settings>(metadata = Kept.metadata) { SettingsScreen(::back, ::navigate) }
                            entry<Screen.Statistics> { StatisticsScreen(::back) }
                            entry<Screen.AccountSettings> { AccountSettingsScreen(::back, ::navigate) }
                            entry<Screen.EditProfile> { EditProfileScreen(it.showsMissing, ::back) }
                            entry<Screen.LoginSettings> { LoginSettingsScreen(::back) }
                            entry<Screen.Uploads> { UploadsScreen(::back, ::navigate) }
                            entry<Screen.Bots> { BotsScreen(::back, ::navigate) }
                            entry<Screen.BotForm> { screen ->
                                // It may be saved just as you go back yourself.
                                BotFormScreen(screen.botId, onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            entry<Screen.IntegrationUrl> { IntegrationUrlScreen(it.botId, ::back) }
                            entry<Screen.Preferences> { PreferencesScreen(::back, ::navigate) }
                            entry<Screen.Privacy> { PrivacyScreen(::back) }
                            entry<Screen.NotificationSettings> { NotificationSettingsScreen(::back, ::navigate) }
                            entry<Screen.ChannelNotifications> { ChannelNotificationsScreen(::back, ::navigate) }
                            entry<Screen.ConfiguredTopics> { ConfiguredTopicsScreen(::back, ::navigate) }
                            entry<Screen.MutedPeople> { MutedPeopleScreen(::back) }
                            entry<Screen.AlertWords> { AlertWordsScreen(::back) }
                            entry<Screen.AppSettings> { AppSettingsScreen(::back, ::navigate, it.at) }
                            entry<Screen.About> {
                                AboutScreen(realm?.server, ::back, onOpenLink = links::open) { navigate(Screen.Licenses) }
                            }
                            entry<Screen.Debug> { DebugScreen(::back, ::navigate) }
                            entry<Screen.Memory> { MemoryScreen(::back) }
                            entry<Screen.Storage> { StorageScreen(::back, onOpen = { navigate(Screen.StorageDetails(it)) }) }
                            entry<Screen.StorageDetails> { StorageDetailsScreen(it.part, ::back) }
                            entry<Screen.ConnectionLog> { ConnectionLogScreen(::back) }
                            entry<Screen.PushLog> { PushLogScreen(::back, ::navigate) }
                            entry<Screen.StartTimes> { StartTimesScreen(::back) }
                            entry<Screen.CrashReports> { CrashReportsScreen(::back, onOpen = { navigate(Screen.CrashReport(it)) }) }
                            entry<Screen.CrashReport> { CrashReportScreen(it.name, ::back) }
                            entry<Screen.Licenses> { LicensesScreen(::back) { navigate(Screen.LicenseText(it)) } }
                            entry<Screen.LicenseText> { LicenseTextScreen(it.name, ::back) }
                            entry<Screen.CustomizeTabs> { CustomizeTabsScreen(::back) }
                            entry<Screen.MessageMenuSettings> { MessageMenuScreen(::back) }
                            entry<Screen.GoingOnSettings> { GoingOnScreen(::back) }
                            entry<Screen.FormattingHelp> {
                                FormattingHelpScreen(::back) {
                                    people.card = OpenCard(state, it.user.id, conversation = null, madeUp = it)
                                }
                            }
                        },
                    )
                }
                // Outside the screens, there would be only the view models of the activity, which know no login.
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides owner,
                    LocalScreenChanges provides changes,
                    LocalKeyboardTurn provides turn,
                ) {
                    people.card?.takeIf { it.session === state.session }?.let { card ->
                        realmOfSheets?.let {
                            PersonCardSheet(card, it, key(card) { rememberHere() }, people, ::navigate) { people.card = null }
                        }
                    }
                    WithKeyboardAfter(people.sheet, { backStack.lastOrNull() }) { sheet ->
                        if (sheet.login.session === state.session) ownSheets(sheet.open) { people.sheet = null }
                    }
                }
                people.held?.let { HoldMenuSheet(it) { people.held = null } }
                FileTransferDialog(files)
                LinkLoading { links.isLooking }
                if (bubble == null) CrashPrompt()
            }
        }
    }
}

/** Saves the [open] screens of the account at each change, and as the app is left: from then on Android may end it at any time. */
@Composable
private fun KeepLeftScreens(login: SessionState.LoggedIn, open: () -> List<Screen>) {
    val organizations = hiltViewModel<OrganizationsViewModel>()
    val now by rememberUpdatedState(open)
    fun keep(screens: List<Screen>) {
        if (!login.scope.isActive) return // Logging out deletes them, for good.
        organizations.keepScreens(login.account.key, LeftScreens.of(screens) { login.session.store.newest.value?.get(it)?.id })
    }
    LaunchedEffect(login) { snapshotFlow { now() }.collect { withContext(Dispatchers.Default) { keep(it) } } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { keep(now()) }
}

/** Shows the [sheet], and as it goes the keyboard again if that was open, but not where the sheet led to. */
@Composable
private fun WithKeyboardAfter(sheet: OpenSheet?, screen: () -> NavKey?, content: @Composable (OpenSheet) -> Unit) {
    var last by remember { mutableStateOf<OpenSheet?>(null) }
    var done by remember { mutableStateOf<OpenSheet?>(null) }
    if (sheet != null) {
        content(sheet)
        SideEffect { if (sheet !== done) last = sheet }
    }
    val opened = last?.takeIf { it.hadKeyboard } ?: return
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    val turn = LocalKeyboardTurn.current
    LaunchedEffect(opened) {
        // The sheet's window takes the focus first.
        withTimeoutOrNull(1.seconds) { snapshotFlow { window.isWindowFocused }.first { !it } }
        turn.await(window)
        if (screen() == opened.screen) keyboard?.show()
        // It may still be on its way down.
        done = opened
        last = null
    }
}

@Composable
private fun WithWayBack(way: WayBack?, content: @Composable () -> Unit) = CompositionLocalProvider(LocalWayBack provides way, content)

@Composable
private fun AskForNotifications() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) } // Android stops asking after two refusals
}
