package dev.ondt.zulix.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.ondt.zulix.core.content.AlertWords
import dev.ondt.zulix.core.content.CodePlaygrounds
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.CrashRecorder
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.channel.ChannelScreen
import dev.ondt.zulix.ui.components.ChannelSquaresViewModel
import dev.ondt.zulix.ui.components.LocalChannelSquares
import dev.ondt.zulix.ui.compose.FormattingHelpScreen
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.rememberContentDirectory
import dev.ondt.zulix.ui.content.viewerSource
import dev.ondt.zulix.ui.drafts.DraftsScreen
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.history.EditHistoryScreen
import dev.ondt.zulix.ui.home.CustomizeTabsScreen
import dev.ondt.zulix.ui.home.HomeListScreen
import dev.ondt.zulix.ui.home.HomeScreen
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.LocalStartup
import dev.ondt.zulix.ui.home.StartupInfo
import dev.ondt.zulix.ui.image.ImageViewerScreen
import dev.ondt.zulix.ui.image.ViewerTheme
import dev.ondt.zulix.ui.login.ForeignShortcutScreen
import dev.ondt.zulix.ui.login.LoginScreen
import dev.ondt.zulix.ui.move.MoveMessagesScreen
import dev.ondt.zulix.ui.newconversation.NewConversationScreen
import dev.ondt.zulix.ui.person.LocalPersonCards
import dev.ondt.zulix.ui.person.OpenCard
import dev.ondt.zulix.ui.person.PersonCardSheet
import dev.ondt.zulix.ui.person.PersonCardViewModel
import dev.ondt.zulix.ui.person.PersonCards
import dev.ondt.zulix.ui.scheduled.ScheduledScreen
import dev.ondt.zulix.ui.search.SearchScreen
import dev.ondt.zulix.ui.settings.AboutScreen
import dev.ondt.zulix.ui.settings.AccountSettingsScreen
import dev.ondt.zulix.ui.settings.AppSettingsScreen
import dev.ondt.zulix.ui.settings.ChannelTouchScreen
import dev.ondt.zulix.ui.settings.ConnectionLogScreen
import dev.ondt.zulix.ui.settings.CrashPrompt
import dev.ondt.zulix.ui.settings.CrashReportScreen
import dev.ondt.zulix.ui.settings.CrashReportsScreen
import dev.ondt.zulix.ui.settings.DebugScreen
import dev.ondt.zulix.ui.settings.DebugViewModel
import dev.ondt.zulix.ui.settings.LicenseTextScreen
import dev.ondt.zulix.ui.settings.LicensesScreen
import dev.ondt.zulix.ui.settings.MemoryScreen
import dev.ondt.zulix.ui.settings.MessageMenuScreen
import dev.ondt.zulix.ui.settings.PushLogScreen
import dev.ondt.zulix.ui.settings.SettingsScreen
import dev.ondt.zulix.ui.settings.StartTimesScreen
import dev.ondt.zulix.ui.settings.StorageDetailsScreen
import dev.ondt.zulix.ui.settings.StorageScreen
import dev.ondt.zulix.ui.theme.BouncyAnimationsViewModel
import dev.ondt.zulix.ui.theme.FeedLookViewModel
import dev.ondt.zulix.ui.theme.MessageFontViewModel
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.video.VideoPlayerScreen
import kotlinx.coroutines.launch

/**
 * What the activity was asked to show, until it has been shown: a [conversation] from a
 * notification or shortcut, or a [screen]: what a bubble sent here, or a channel's shortcut. [owner] is the account it's in, if it says so.
 */
data class LaunchRequest(
    val conversation: Conversation? = null,
    val loginRedirect: Uri? = null,
    val screen: Screen? = null,
    val owner: ShortcutOwner? = null,
)

/**
 * A conversation's bubble: its feed, and what opens over it (images, videos, a message's history, moving messages,
 * search in it, drafts and scheduled messages).
 * Everything else, another conversation or the app's other screens, opens in the full app.
 */
class Bubble(val conversation: Conversation, val openInApp: (Screen) -> Unit) {
    fun keeps(screen: NavKey, root: NavKey?) = when (screen) {
        is Screen.Feed -> screen.narrow == (root as? Screen.Feed)?.narrow

        is Screen.ImageViewer, is Screen.VideoPlayer, is Screen.EditHistory, is Screen.MoveMessages, is Screen.Drafts,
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

@Composable
fun ZulixApp(state: SessionState, request: LaunchRequest?, onRequestHandled: () -> Unit) {
    var loginAddress by rememberSaveable { mutableStateOf("") }
    val account = (state as? SessionState.LoggedIn)?.account
    val asked = request?.owner
    if (asked != null && state != SessionState.Loading && (account == null || !asked.isSameAccount(ShortcutOwner(account)))) {
        val context = LocalContext.current
        val owner = remember(asked) { ShortcutOwner.ofShortcuts(context, asked) }
        if (owner == null) return LaunchedEffect(asked) { onRequestHandled() }
        return ZulixTheme {
            SideEffect { CrashRecorder.screens = "ForeignShortcut" }
            ForeignShortcutScreen(owner, isOtherLoggedIn = account != null) {
                loginAddress = owner.serverAddress
                onRequestHandled()
            }
        }
    }
    when (state) {
        // the splash screen covers this
        SessionState.Loading -> Box(Modifier)

        is SessionState.LoggedOut -> ZulixTheme {
            SideEffect { CrashRecorder.screens = "Login" }
            LoginScreen(state.ended != null, request?.loginRedirect, onRequestHandled, loginAddress)
            CrashPrompt()
        }

        // A new login starts with fresh navigation and screens.
        is SessionState.LoggedIn -> key(state.key) { LoggedInApp(state, request, onRequestHandled) }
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
        var bubble by remember { mutableStateOf(realm?.let { Bubble(conversation.withEmptyTopic(it.emptyTopicName), openInApp) }) }
        LaunchedEffect(realm == null) {
            val emptyName = realm?.emptyTopicName ?: return@LaunchedEffect
            if (bubble == null) bubble = Bubble(conversation.withEmptyTopic(emptyName), openInApp)
        }
        val ready = bubble
        if (ready == null) {
            ZulixTheme { Surface(Modifier.fillMaxSize()) {} }
        } else {
            LoggedInApp(state, request = null, onRequestHandled = {}, bubble = ready)
        }
    }
}

@Composable
private fun LoggedInApp(state: SessionState.LoggedIn, request: LaunchRequest?, onRequestHandled: () -> Unit, bubble: Bubble? = null) {
    val debugOptions by hiltViewModel<DebugViewModel>().effective.collectAsStateWithLifecycle()
    val hasChannelSquares by hiltViewModel<ChannelSquaresViewModel>().isOn.collectAsStateWithLifecycle()
    val messageFont by hiltViewModel<MessageFontViewModel>().chosen.collectAsStateWithLifecycle()
    val isBouncy by hiltViewModel<BouncyAnimationsViewModel>().isOn.collectAsStateWithLifecycle()
    val feedLook by hiltViewModel<FeedLookViewModel>().chosen.collectAsStateWithLifecycle()
    val realm by state.session.state.collectAsStateWithLifecycle()
    // Starts with what a notification opens, rather than showing the home screen first.
    val asked = if (bubble == null) request?.let { it.screen ?: it.conversation?.toScreen() } else bubble.conversation.toScreen()
    val backStack = rememberNavBackStack(*listOfNotNull(Screen.Home.takeIf { bubble == null }, asked).toTypedArray<NavKey>())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transforms = remember { ContainerTransform() }
    fun navigate(screen: NavKey) {
        if (bubble != null && !bubble.keeps(screen, backStack.firstOrNull())) return bubble.openInApp(screen as Screen)
        if (backStack.lastOrNull() == screen) return
        transforms.willNavigate(screen, backStack)
        backStack.add(screen)
    }
    fun generalChatOnly(channelId: Int) = realm?.channels?.get(channelId)?.isGeneralChatOnly == true
    val homeStates = remember(context) { HomeStates.get(context) }
    fun back() {
        // The home lists may be a moment old while they aren't shown: going back brings them up to date first.
        scope.launch { homeStates.freshen(state) }
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    /** To the message box of [conversation], which may be under this screen. */
    fun goOnWriting(conversation: Conversation) {
        val below = backStack.getOrNull(backStack.lastIndex - 1) as? Screen.Feed
        if (below?.narrow == Narrow.InConversation(conversation)) back() else navigate(conversation.toScreen())
    }

    if (bubble == null) AskForNotifications()
    TellUnseenFailures(state.session)
    // For crash reports: which screens were open, by name only.
    LaunchedEffect(backStack) {
        snapshotFlow { backStack.joinToString(" > ") { it::class.simpleName ?: "?" } }.collect { CrashRecorder.screens = it }
    }
    LaunchedEffect(request, realm == null) {
        val screen = request?.screen
        val conversation = request?.conversation
        if (screen == null && conversation == null) return@LaunchedEffect
        // Earlier versions' shortcuts spell out the display name of the empty topic, so this needs the server's settings first.
        val emptyName = realm?.emptyTopicName ?: return@LaunchedEffect
        val target = screen ?: conversation!!.withEmptyTopic(emptyName).toScreen()
        if (backStack.lastOrNull() != target) {
            while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            navigate(target)
        }
        onRequestHandled()
    }

    val people = hiltViewModel<PersonCardViewModel>()
    fun openPerson(userId: Int, conversation: Conversation? = null) {
        people.card = OpenCard(state.session, userId, conversation)
    }

    // From a bubble, the browser and other apps open full screen.
    val links = remember(state) {
        LinkOpener(context, scope, state.session.api, state.account.userId, ::navigate, { openPerson(it) }, newTask = bubble != null) {
            state.session.state.value
        }
    }
    val use24Hour = use24HourTime(realm?.settings)
    val emojiset = realm?.settings?.emojiset ?: Emojiset.GOOGLE
    val selfGroupIds = realm?.selfGroupIds ?: emptySet()
    val mediaPreviewSize = realm?.mediaPreviewSize ?: 100
    val animatesImagePreviews = realm?.settings?.animateImagePreviews != "never"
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
            onOpenPerson = ::openPerson,
            onOpenVideo = links::openVideo,
            onPlayVideo = { navigate(Screen.VideoPlayer(it.originalUrl, it.title)) },
            onOpenImage = {
                navigate(
                    Screen.ImageViewer(
                        listOf(
                            ViewerImage(
                                it.originalUrl,
                                it.title,
                                source = it.viewerSource,
                                thumbnail = if (it.isLoading) null else it.thumbnailUrl,
                            ),
                        ),
                    ),
                )
            },
            onOpenInGallery = { navigate(Screen.ImageViewer(listOf(it))) },
        )
    }

    fun here() = ((backStack.lastOrNull() as? Screen.Feed)?.narrow as? Narrow.InConversation)?.conversation

    // For those opened from a sheet, as a step in it.
    val personCards: PersonCards = remember(state) {
        { userId, conversation, onDismiss ->
            val card = remember(userId, conversation) { OpenCard(state.session, userId, conversation) }
            realm?.let { PersonCardSheet(card, it, ::here, people, ::navigate, onDismiss) }
        }
    }

    ZulixTheme(realm?.settings?.colorScheme ?: ColorScheme.AUTOMATIC, feedLook, messageFont, isBouncy) {
        SystemBarIcons(isDarkTheme = ZulixTheme.colors.isDark)
        val startup = remember(state) { StartupInfo(state.session.running, state.account.serverAddress) }
        CompositionLocalProvider(
            LocalContentEnvironment provides environment,
            LocalPersonCards provides personCards,
            LocalContainerTransform provides transforms,
            LocalStartup provides startup,
            LocalDebugOptions provides debugOptions,
            LocalChannelSquares provides hasChannelSquares,
        ) {
            Surface(Modifier.fillMaxSize()) {
                val systemBack = rememberScreenBack(backStack) { homeStates.freshen(state) }
                val gestures = remember(systemBack) { systemBack.decorator<NavKey>() }
                val morphs = remember(transforms, systemBack) { transforms.decorator<NavKey>(systemBack) }
                // The screens, and everything on them, get Android's back through systemBack.
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides systemBack) {
                    NavDisplay(
                        backStack = backStack,
                        onBack = ::back,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                            gestures,
                            morphs,
                        ),
                        // A screen opened from a spot grows out of it and shrinks back into it.
                        transitionSpec = {
                            if (transforms.opens(targetState)) ScreenMotion.containerOpen() else ScreenMotion.forward()
                        },
                        popTransitionSpec = {
                            if (transforms.opens(initialState)) ScreenMotion.containerClose() else ScreenMotion.backward()
                        },
                        predictivePopTransitionSpec = {
                            if (transforms.opens(initialState)) ScreenMotion.containerClose() else ScreenMotion.backwardAfterGesture()
                        },
                        entryProvider = entryProvider {
                            entry<Screen.Home> { HomeScreen(state.account.serverAddress, ::navigate, isCurrent = backStack.size == 1) }
                            entry<Screen.Feed> { screen ->
                                val onReplace = { new: Screen ->
                                    val index = backStack.lastIndexOf(screen)
                                    if (index >= 0) backStack[index] = new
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
                                    )
                                } else {
                                    // A bubble's own conversation has nowhere to go up to: back closes the bubble.
                                    val isBubbleRoot = bubble != null && backStack.firstOrNull() == screen
                                    FeedScreen(screen, if (isBubbleRoot) null else ::back, ::navigate, onReplace)
                                }
                            }
                            entry<Screen.HomeList> { HomeListScreen(it.view, state.account.serverAddress, ::back, ::navigate) }
                            entry<Screen.Drafts> { screen ->
                                DraftsScreen(screen.from, ::back, ::navigate, ::goOnWriting)
                            }
                            entry<Screen.Scheduled> { ScheduledScreen(::back, ::goOnWriting) }
                            entry<Screen.ChannelTopics> {
                                val feed = Screen.Feed(Narrow.InChannel(it.channelId))
                                ChannelScreen(
                                    it.channelId,
                                    feed,
                                    startWithTopics = true,
                                    generalChatOnly(it.channelId),
                                    ::back,
                                    ::navigate,
                                    onReplace = {},
                                )
                            }
                            entry<Screen.NewConversation>(metadata = { ContainerTransform.metadata(it) }) { screen ->
                                NewConversationScreen(screen, ::back, onStart = {
                                    back()
                                    navigate(it.toScreen())
                                })
                            }
                            entry<Screen.ImageViewer>(metadata = { ContainerTransform.metadata(it) }) {
                                ViewerTheme {
                                    ImageViewerScreen(
                                        it,
                                        environment::absolute,
                                        ::back,
                                        onOpenExternally = { image -> links.open(image.url) },
                                    )
                                }
                            }
                            entry<Screen.VideoPlayer> {
                                ViewerTheme {
                                    VideoPlayerScreen(
                                        environment.absolute(it.url),
                                        it.title,
                                        ::back,
                                        onOpenExternally = { links.openVideo(it.url, isFile = true) },
                                        onDownload = { links.open(it.url) },
                                    )
                                }
                            }
                            entry<Screen.EditHistory> { EditHistoryScreen(it, ::back) }
                            entry<Screen.MoveMessages> { screen ->
                                // The move may end just as you go back yourself.
                                MoveMessagesScreen(screen, onClose = { if (backStack.lastOrNull() == screen) back() })
                            }
                            // By a number, as what's searched for never gets into the key, which errors may name.
                            entry<Screen.Search>(clazzContentKey = { "Search ${it.hashCode()}" }) {
                                SearchScreen(it, ::back, ::navigate)
                            }
                            entry<Screen.Settings> { SettingsScreen(::back, ::navigate) }
                            entry<Screen.AccountSettings> { AccountSettingsScreen(::back) }
                            entry<Screen.AppSettings> { AppSettingsScreen(::back, ::navigate) }
                            entry<Screen.About> {
                                AboutScreen(::back, onOpenLink = links::open) { navigate(Screen.Licenses) }
                            }
                            entry<Screen.Debug> { DebugScreen(::back, ::navigate) }
                            entry<Screen.Memory> { MemoryScreen(::back) }
                            entry<Screen.Storage> { StorageScreen(::back, onOpen = { navigate(Screen.StorageDetails(it)) }) }
                            entry<Screen.StorageDetails> { StorageDetailsScreen(it.part, ::back) }
                            entry<Screen.ConnectionLog> { ConnectionLogScreen(::back) }
                            entry<Screen.PushLog> { PushLogScreen(::back) }
                            entry<Screen.StartTimes> { StartTimesScreen(::back) }
                            entry<Screen.CrashReports> { CrashReportsScreen(::back, onOpen = { navigate(Screen.CrashReport(it)) }) }
                            entry<Screen.CrashReport> { CrashReportScreen(it.name, ::back) }
                            entry<Screen.Licenses> { LicensesScreen(::back) { navigate(Screen.LicenseText(it)) } }
                            entry<Screen.LicenseText> { LicenseTextScreen(it.name, ::back) }
                            entry<Screen.CustomizeTabs> { CustomizeTabsScreen(::back) }
                            entry<Screen.ChannelTouchSettings> { ChannelTouchScreen(::back) }
                            entry<Screen.MessageMenuSettings> { MessageMenuScreen(::back) }
                            entry<Screen.FormattingHelp> {
                                FormattingHelpScreen(::back) {
                                    people.card = OpenCard(state.session, it.user.id, conversation = null, madeUp = it)
                                }
                            }
                        },
                    )
                }
                people.card?.takeIf { it.session === state.session }?.let { card ->
                    realm?.let { PersonCardSheet(card, it, ::here, people, ::navigate) { people.card = null } }
                }
                if (bubble == null) CrashPrompt()
            }
        }
    }
}

@Composable
private fun AskForNotifications() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) } // Android stops asking after two refusals
}
