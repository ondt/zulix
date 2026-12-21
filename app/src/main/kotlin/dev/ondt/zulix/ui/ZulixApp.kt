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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.channel.ChannelScreen
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.rememberContentDirectory
import dev.ondt.zulix.ui.content.viewerSource
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.home.CustomizeTabsScreen
import dev.ondt.zulix.ui.home.HomeListScreen
import dev.ondt.zulix.ui.home.HomeScreen
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.LocalStartup
import dev.ondt.zulix.ui.home.StartupInfo
import dev.ondt.zulix.ui.image.ImageViewerScreen
import dev.ondt.zulix.ui.login.LoginScreen
import dev.ondt.zulix.ui.newconversation.NewConversationScreen
import dev.ondt.zulix.ui.search.SearchScreen
import dev.ondt.zulix.ui.settings.AboutScreen
import dev.ondt.zulix.ui.settings.AccountSettingsScreen
import dev.ondt.zulix.ui.settings.AppSettingsScreen
import dev.ondt.zulix.ui.settings.CrashPrompt
import dev.ondt.zulix.ui.settings.CrashReportScreen
import dev.ondt.zulix.ui.settings.CrashReportsScreen
import dev.ondt.zulix.ui.settings.LicenseTextScreen
import dev.ondt.zulix.ui.settings.LicensesScreen
import dev.ondt.zulix.ui.settings.NotificationStatusScreen
import dev.ondt.zulix.ui.settings.SettingsScreen
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.video.VideoPlayerScreen
import kotlinx.coroutines.launch

/** What the activity was asked to show, until it has been shown. */
data class LaunchRequest(val conversation: Conversation? = null, val loginRedirect: Uri? = null)

@Composable
fun ZulixApp(state: SessionState, request: LaunchRequest?, onRequestHandled: () -> Unit) {
    when (state) {
        // the splash screen covers this
        SessionState.Loading -> Box(Modifier)

        is SessionState.LoggedOut -> ZulixTheme {
            SideEffect { CrashRecorder.screens = "Login" }
            LoginScreen(state.wasRevoked, request?.loginRedirect, onRequestHandled)
            CrashPrompt()
        }

        // A new login starts with fresh navigation and screens.
        is SessionState.LoggedIn -> key(state.account.credentials) { LoggedInApp(state, request, onRequestHandled) }
    }
}

@Composable
private fun LoggedInApp(state: SessionState.LoggedIn, request: LaunchRequest?, onRequestHandled: () -> Unit) {
    val realm by state.session.state.collectAsStateWithLifecycle()
    val backStack = rememberNavBackStack(Screen.Home)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transforms = remember { ContainerTransform() }
    fun navigate(screen: NavKey) {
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

    AskForNotifications()
    // For crash reports: which screens were open, by name only.
    LaunchedEffect(backStack) {
        snapshotFlow { backStack.joinToString(" > ") { it::class.simpleName ?: "?" } }.collect { CrashRecorder.screens = it }
    }
    LaunchedEffect(request, realm == null) {
        val conversation = request?.conversation ?: return@LaunchedEffect
        // Pushes spell out the display name of the empty topic, so this needs the server's settings first.
        val emptyName = realm?.emptyTopicName ?: return@LaunchedEffect
        val target = if (conversation is Conversation.Topic && conversation.topic.equals(emptyName, ignoreCase = true)) {
            Conversation.Topic(conversation.channelId, "")
        } else {
            conversation
        }
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        navigate(target.toScreen())
        onRequestHandled()
    }

    val links = remember(state) { LinkOpener(context, scope, state.session.api, state.account.userId, ::navigate) }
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

    ZulixTheme(realm?.settings?.colorScheme ?: ColorScheme.AUTOMATIC) {
        SystemBarIcons(isDarkTheme = ZulixTheme.colors.isDark)
        val startup = remember(state) { StartupInfo(state.session.running, state.account.serverAddress) }
        CompositionLocalProvider(
            LocalContentEnvironment provides environment,
            LocalContainerTransform provides transforms,
            LocalStartup provides startup,
        ) {
            Surface(Modifier.fillMaxSize(), color = ZulixTheme.colors.background) {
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
                                    FeedScreen(screen, ::back, ::navigate, onReplace)
                                }
                            }
                            entry<Screen.HomeList> { HomeListScreen(it.view, state.account.serverAddress, ::back, ::navigate) }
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
                                NewConversationScreen(screen.channelId, ::back, onStart = {
                                    back()
                                    navigate(it.toScreen())
                                })
                            }
                            entry<Screen.ImageViewer>(metadata = { ContainerTransform.metadata(it) }) {
                                ImageViewerScreen(it, environment::absolute, ::back, onOpenExternally = { image -> links.open(image.url) })
                            }
                            entry<Screen.VideoPlayer> {
                                VideoPlayerScreen(
                                    environment.absolute(it.url),
                                    it.title,
                                    ::back,
                                    onOpenExternally = { links.openVideo(it.url, isFile = true) },
                                    onDownload = { links.open(it.url) },
                                )
                            }
                            entry<Screen.Search> { SearchScreen(it.scope, ::back) }
                            entry<Screen.Settings> { SettingsScreen(::back, ::navigate) }
                            entry<Screen.AccountSettings> { AccountSettingsScreen(::back) }
                            entry<Screen.AppSettings> { AppSettingsScreen(::back, ::navigate) }
                            entry<Screen.NotificationStatus> { NotificationStatusScreen(::back) }
                            entry<Screen.About> {
                                AboutScreen(::back, onOpenCrashReports = { navigate(Screen.CrashReports) }) { navigate(Screen.Licenses) }
                            }
                            entry<Screen.CrashReports> { CrashReportsScreen(::back, onOpen = { navigate(Screen.CrashReport(it)) }) }
                            entry<Screen.CrashReport> { CrashReportScreen(it.name, ::back) }
                            entry<Screen.Licenses> { LicensesScreen(::back) { navigate(Screen.LicenseText(it)) } }
                            entry<Screen.LicenseText> { LicenseTextScreen(it.name, ::back) }
                            entry<Screen.CustomizeTabs> { CustomizeTabsScreen(::back) }
                        },
                    )
                }
                CrashPrompt()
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
