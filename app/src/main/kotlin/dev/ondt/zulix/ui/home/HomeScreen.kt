package dev.ondt.zulix.ui.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Places
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Stillness
import dev.ondt.zulix.ui.TabCrossfade
import dev.ondt.zulix.ui.TabSwitch
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BesideButton
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.FloatingButtonVisibility
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSquare
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NewsDot
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.ignoresHold
import dev.ondt.zulix.ui.components.noticeRoom
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.components.rememberMarkedWhile
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.LocalBarsAround
import dev.ondt.zulix.ui.compose.goneBehindBox
import dev.ondt.zulix.ui.compose.overBars
import dev.ondt.zulix.ui.compose.rememberBarsAround
import dev.ondt.zulix.ui.compose.screenAround
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.drafts.DraftsScreen
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.NameWithStatus
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.namesWithStatus
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.newconversation.WithComposeMenu
import dev.ondt.zulix.ui.notices.NoticePart
import dev.ondt.zulix.ui.notices.OpenNotice
import dev.ondt.zulix.ui.notices.rememberNotice
import dev.ondt.zulix.ui.organizations.LocalOrganizations
import dev.ondt.zulix.ui.organizations.OrganizationsUi
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.rememberPlaces
import dev.ondt.zulix.ui.rememberTabSwitch
import dev.ondt.zulix.ui.reminders.RemindersScreen
import dev.ondt.zulix.ui.scheduled.ScheduledScreen
import dev.ondt.zulix.ui.search.SearchTab
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds

/** [isCurrent]: whether the home screen is the one showing, rather than under another. */
@Composable
fun HomeScreen(
    serverAddress: String,
    onNavigate: (Screen) -> Unit,
    isCurrent: Boolean = true,
    /** Whether you're back in the organization, asked once. Then it's not on More, from where you left it. */
    isReturn: () -> Boolean = { false },
    /** The tab to be on, or null for the one Zulix starts on. Only as it opens. */
    firstTab: HomeView? = null,
    /** Whether it's on More, with [firstTab] before that. Only as it opens. */
    isOnMore: Boolean = false,
    viewModel: HomeViewModel = hiltViewModel(),
) = WithLoadingScreen(viewModel, serverAddress, onNavigate) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val draftCount by viewModel.draftCount.collectAsStateWithLifecycle()
    val lists = rememberChannelListState(viewModel) ?: return@WithLoadingScreen
    val opening = viewModel.opening.collectAsStateWithLifecycle().value ?: return@WithLoadingScreen
    HomeContent(
        state, layout ?: return@WithLoadingScreen, status, viewModel.presence, lists, onNavigate,
        backEnabled = isCurrent,
        isReturn = isReturn,
        tabActions = { tab, show -> tabActions(tab, viewModel, show, onNavigate) },
        startTab = (opening.start as? StartOn.Tab)?.view,
        firstTab = firstTab,
        isOnMore = isOnMore,
        onTab = viewModel::onTab,
        awaitLists = viewModel::awaitLists,
        draftCount = draftCount,
        drafts = { DraftsScreen(from = null, onBack = null, onNavigate, onOpen = { onNavigate(it.toScreen()) }) },
        scheduled = { ScheduledScreen(onBack = null, onOpen = { onNavigate(it.toScreen()) }) },
        reminders = { RemindersScreen(onBack = null, onNavigate) },
    ) { narrow ->
        FeedScreen(Screen.Feed(narrow), onBack = null, onNavigate, onReplace = onNavigate)
    }
    TabQuestion(viewModel)
}

/** What a tap on a channel opens in the lists, and what's folded in the Inbox. [onFold] folds or unfolds all it's given. */
@Immutable
data class ChannelListState(val tap: ChannelAction, val folded: Set<String>, val onFold: (Set<String>, Boolean) -> Unit)

/** Null for a moment at startup, so that the Inbox never shows rows and then folds them away. */
@Composable
private fun rememberChannelListState(viewModel: HomeViewModel): ChannelListState? {
    val tap = viewModel.tap.collectAsStateWithLifecycle().value ?: return null
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return null
    return remember(tap, folded) {
        ChannelListState(tap, folded, viewModel::setFolded)
    }
}

/**
 * Only the tabs change what the home screen shows. A view opened from More is a screen of its
 * own: see [HomeListScreen], and [FeedScreen] for the feeds. A feed tab brings its own top bar.
 *
 * The tabs follow Material 3's navigation bar: each tab keeps its own state, such as how far it's
 * scrolled, and tapping the selected tab again scrolls it back to the top ([LocalTabReselected]).
 * Switching tabs is a crossfade ([TabCrossfade]). Back from any other tab goes to the one
 * the app starts on ([rememberTabSwitch]), from where the app is left.
 */
@Composable
fun HomeContent(
    state: HomeUiState?,
    layout: HomeLayout<HomeView>,
    status: ConnectionStatus,
    presence: StateFlow<Presence?>,
    lists: ChannelListState,
    onNavigate: (Screen) -> Unit,
    backEnabled: Boolean = true,
    isReturn: () -> Boolean = { false },
    /** What the menu of a held tab offers, or that of a view's row in More, with a way to show it. */
    tabActions: @Composable (HomeView, show: () -> Unit) -> List<MenuAction> = { _, _ -> emptyList() },
    /** The one chosen to start on, or null for the account's home view. */
    startTab: HomeView? = null,
    firstTab: HomeView? = null,
    isOnMore: Boolean = false,
    /** Told each time it changes. */
    onTab: (LastTab) -> Unit = {},
    /** Until all lists can be built ahead. */
    awaitLists: suspend () -> Unit = {},
    draftCount: Int = 0,
    drafts: @Composable () -> Unit = {},
    scheduled: @Composable () -> Unit = {},
    reminders: @Composable () -> Unit = {},
    feed: @Composable (Narrow) -> Unit,
) {
    val tabs = layout.tabs
    var chosen by rememberSaveable { mutableStateOf(if (isOnMore) HomeView.MORE else firstTab) }
    // The tab before More.
    var before by rememberSaveable { mutableStateOf(firstTab.takeIf { isOnMore }) }
    var hasGoneBack by remember { mutableStateOf(false) }
    // Decided before the first frame, so that More doesn't show first.
    val goesBack = remember { isReturn() && chosen == HomeView.MORE }
    if (goesBack && !hasGoneBack) {
        chosen = before
        hasGoneBack = true
    }
    // The one it opened on stays the start: neither fresh data with another home view nor another choice in the settings
    // takes the tab you're looking at away.
    val homeView = state?.realm?.settings?.homeView
    val openedOn = remember(homeView != null) { homeView }
    val chosenStart by rememberSaveable { mutableStateOf(startTab) }
    val start = HomeView.start(tabs, openedOn, chosenStart)
    // A tab you've just removed in Customize tabs leaves you on the first one.
    val view = chosen?.takeIf { it in tabs || it == HomeView.MORE } ?: start
    val selected by rememberUpdatedState(view)
    val lastTab = if (view == HomeView.MORE) LastTab(before ?: start, isOnMore = true) else LastTab(view, isOnMore = false)
    LaunchedEffect(lastTab) { onTab(lastTab) }
    val viewStates = rememberSaveableStateHolder()
    val open = { other: HomeView -> onNavigate(other.toScreen()) }
    val reselected = remember { MutableSharedFlow<HomeView>(extraBufferCapacity = 1) }
    val tabSwitch = rememberTabSwitch(view, backTo = start, enabled = backEnabled && view != start) { chosen = start }
    val snackbar = remember { SnackbarHostState() }
    val bars = rememberBarsAround()

    val places = rememberPlaces<HomeView>()
    val still = remember { Stillness() }
    BuildAhead(places, tabSwitch, still, tabs.filter { it.narrow == null && it !in WithoutList } + HomeView.MORE, awaitLists)

    if (view in WithoutList) StartContentShown()
    Scaffold(
        Modifier.screenAround(bars).nestedScroll(still),
        bottomBar = {
            HomeNavigation(
                tabs,
                view,
                state,
                Modifier.goneBehindBox(bars),
                actions = { tab -> tabActions(tab) { chosen = tab } },
            ) { tab ->
                if (tab == HomeView.MORE && view != tab) before = view
                if (tab == view) reselected.tryEmit(tab) else chosen = tab
            }
        },
        floatingActionButton = {
            // Only the lists have it: it shrinks away on the others.
            FloatingButtonVisibility(state != null && view.narrow == null && view !in WithoutList) { NewMessageButton(onNavigate) }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // Each tab brings its own top bar, so only the tabs below it are taken care of here.
        val below = PaddingValues(bottom = padding.calculateBottomPadding())
        val direction = LocalLayoutDirection.current
        val sides = PaddingValues(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
        val between = Modifier.overBars(bars).padding(below).consumeWindowInsets(below)
        TabCrossfade(tabSwitch, MaterialTheme.colorScheme.surface, between, keep = tabs + HomeView.MORE, places) { tab ->
            {
                val tabReselected = remember(tab) { reselected.filter { it == tab }.map { } }
                val isLeft = remember(tab) { { selected != tab } }
                Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalTabReselected provides tabReselected,
                        LocalIsTabLeft provides isLeft,
                        LocalBarsAround provides bars,
                    ) {
                        // By name: the hash of an enum's value, which the saved state depends on, is another one in every process.
                        viewStates.SaveableStateProvider(tab.name) {
                            if (tab.narrow != null) {
                                feed(tab.narrow)
                            } else if (tab == HomeView.DRAFTS) {
                                drafts()
                            } else if (tab == HomeView.SCHEDULED) {
                                scheduled()
                            } else if (tab == HomeView.REMINDERS) {
                                reminders()
                            } else if (tab == HomeView.SEARCH) {
                                Box(Modifier.padding(sides).consumeWindowInsets(sides)) { SearchTab(onNavigate) }
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    val moreScroll = if (tab == HomeView.MORE) rememberTabScrollState() else null
                                    val inboxList = if (tab == HomeView.INBOX) rememberTabListState() else null
                                    if (moreScroll != null) {
                                        PageTopBar(stringResource(tab.title), onBack = null)
                                    } else if (inboxList != null) {
                                        InboxTopBar(state, onBack = null)
                                    } else {
                                        HomeTopBar(tab, state, onBack = null, onNavigate)
                                    }
                                    Box(Modifier.padding(sides).consumeWindowInsets(sides).fillMaxSize()) {
                                        if (moreScroll != null) {
                                            val actions = @Composable { view: HomeView -> tabActions(view) { open(view) } }
                                            MoreTab(state, layout, draftCount, moreScroll, actions, onOpen = open, onNavigate)
                                        } else {
                                            HomeList(
                                                tab,
                                                state,
                                                presence,
                                                lists,
                                                PaddingValues(bottom = noticeRoom(hasButton = true)),
                                                snackbar,
                                                onNavigate,
                                                inboxList,
                                                onOpenView = { other -> if (other in tabs) chosen = other else open(other) },
                                            )
                                        }
                                        ConnectionNotice(
                                            status,
                                            Modifier.align(Alignment.BottomStart).padding(
                                                start = NoticeMargin,
                                                end = if (tab == HomeView.MORE) NoticeMargin else BesideButton,
                                                bottom = NoticeMargin,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Builds [tabs] once the home screen has been open for a moment, a little at a time while nothing moves. */
@Composable
private fun BuildAhead(
    places: Places<HomeView>,
    switch: TabSwitch<HomeView>,
    still: Stillness,
    tabs: List<HomeView>,
    awaitLists: suspend () -> Unit,
) {
    if (!places.canBuildAhead) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val awaited by rememberUpdatedState(awaitLists)
    LaunchedEffect(places, tabs, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { switch.coming == null }.collectLatest { isSettled ->
                if (!isSettled) return@collectLatest
                delay(BUILD_AFTER)
                awaited()
                for (tab in tabs) places.build(tab, still)
            }
        }
    }
}

/** From when a tab has opened until the others are built. */
private val BUILD_AFTER = 300.milliseconds

/** The tabs that aren't a list of conversations, nor a feed. */
private val WithoutList = setOf(HomeView.SEARCH, HomeView.DRAFTS, HomeView.SCHEDULED, HomeView.REMINDERS, HomeView.MORE)

/** A list from the home screen that isn't a tab, as its own screen, opened from More. */
@Composable
fun HomeListScreen(
    view: HomeView,
    serverAddress: String,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) = WithLoadingScreen(viewModel, serverAddress, onNavigate) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val lists = rememberChannelListState(viewModel) ?: return@WithLoadingScreen
    HomeListContent(view, state, status, viewModel.presence, lists, onBack, onNavigate)
}

@Composable
fun HomeListContent(
    view: HomeView,
    state: HomeUiState?,
    status: ConnectionStatus,
    presence: StateFlow<Presence?>,
    lists: ChannelListState,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    inboxList: LazyListState? = if (view == HomeView.INBOX) rememberLazyListState() else null,
) = Scaffold(
    topBar = { if (inboxList != null) InboxTopBar(state, onBack) else HomeTopBar(view, state, onBack, onNavigate) },
    floatingActionButton = { if (state != null) NewMessageButton(onNavigate) },
    snackbarHost = { SnackbarHost(snackbar) },
) { padding ->
    val bars = padding.behindGestureBar()
    Box(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize()) {
        HomeList(
            view,
            state,
            presence,
            lists,
            PaddingValues(bottom = padding.bottomBehind(bars) + noticeRoom(hasButton = true)),
            snackbar,
            onNavigate,
            inboxList,
        )
        ConnectionNotice(
            status,
            Modifier.align(Alignment.BottomStart)
                .padding(start = NoticeMargin, end = BesideButton, bottom = padding.bottomBehind(bars) + NoticeMargin),
        )
    }
}

/**
 * In Material's primaryContainer. The new conversation grows out of it (a
 * container transform).
 */
@Composable
private fun NewMessageButton(onNavigate: (Screen) -> Unit) {
    val spot = rememberMorphSpot("new message", fabLook())
    val label = stringResource(R.string.new_message)
    WithComposeMenu(spot, onNavigate) { modifier ->
        FloatingActionButton(onClick = { spot.open { onNavigate(Screen.NewConversation()) } }, modifier) {
            AppIcon(R.drawable.ic_symbol_edit_square, contentDescription = label)
        }
    }
}

/** The same list as a tab or as its own screen, with [listPadding] under its last row. */
@Composable
private fun HomeList(
    view: HomeView,
    state: HomeUiState?,
    presence: StateFlow<Presence?>,
    lists: ChannelListState,
    listPadding: PaddingValues,
    snackbar: SnackbarHostState,
    onNavigate: (Screen) -> Unit,
    /** The Inbox's, which its top bar follows too. */
    inboxList: LazyListState?,
    /** Another list, as a tab if it is one. */
    onOpenView: (HomeView) -> Unit = { onNavigate(it.toScreen()) },
) {
    when {
        state == null -> KeepSplashScreen()
        inboxList != null -> InboxTab(state, presence, lists, inboxList, listPadding, onNavigate, onOpenView)
        view == HomeView.RECENT -> RecentList(listPadding, snackbar, onNavigate)
        view == HomeView.CHANNELS -> ChannelsTab(state, lists.tap, listPadding, onNavigate)
        view == HomeView.DIRECT -> DirectTab(state, presence, listPadding, onNavigate)
        view == HomeView.PEOPLE -> PeopleTab(listPadding, onNavigate)
    }
    if (state != null && view != HomeView.RECENT) StartContentShown() // Recent may come a moment later
}

/** The top bar of a list, as a tab or as its own screen: what the list is and what narrows it down. The Inbox has its own, [InboxTopBar]. */
@Composable
private fun HomeTopBar(view: HomeView, state: HomeUiState?, onBack: (() -> Unit)?, onNavigate: (Screen) -> Unit) = when (view) {
    HomeView.RECENT -> RecentTopBar(onBack)
    HomeView.CHANNELS -> ChannelsTopBar(state, onBack, onNavigate)
    HomeView.DIRECT -> DirectTopBar(onBack, onNavigate)
    HomeView.PEOPLE -> PeopleTopBar(onBack)
    else -> Unit
}

private fun HomeUiState?.unreadIn(view: HomeView): Int = when (view) {
    HomeView.INBOX -> this?.inboxUnread
    HomeView.DIRECT -> this?.directUnread
    HomeView.MENTIONS -> this?.mentions
    else -> null
} ?: 0

/** Direct messages always have their number, as in the web app's left sidebar. */
private fun HomeUiState?.hidesCount(view: HomeView): Boolean =
    view != HomeView.DIRECT && this?.realm?.settings[AccountSettings.VIEW_COUNTS] == false

private const val MAX_BADGE_FONT_SCALE = 1.3f

/** How far out a badge moves when the text is twice as large. */
private val BadgeShift = 16.dp

@Composable
private fun CountBadge(count: Int, isDot: Boolean, modifier: Modifier = Modifier) {
    if (count > 0 && isDot) {
        Badge(modifier, containerColor = ZulixTheme.colors.tabCounter)
    } else if (count > 0) {
        // With large text it grows less than that and moves out, so that its icon can still be seen.
        val density = LocalDensity.current
        val fontScale = density.fontScale.coerceAtMost(MAX_BADGE_FONT_SCALE)
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            // BadgedBox lets it be no wider than the tab, which cuts "999+" off in large text.
            Badge(
                Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset(x = BadgeShift * (fontScale - 1).coerceAtLeast(0f))
                    .then(modifier),
                containerColor = ZulixTheme.colors.tabCounter,
                contentColor = ZulixTheme.colors.tabCounterDigits,
            ) {
                Text(if (count > 999) "999+" else "$count", maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * Material's short navigation bar. Its tabs are equally wide until a large font makes some label too wide
 * for that. Then each gets the room its label needs, as every label has to show in full.
 */
@Composable
private fun HomeNavigation(
    tabs: List<HomeView>,
    selected: HomeView,
    state: HomeUiState?,
    modifier: Modifier,
    /** Of the menu a held tab opens. */
    actions: @Composable (HomeView) -> List<MenuAction>,
    onSelect: (HomeView) -> Unit,
) {
    // The one held last, whose menu may still be closing.
    var held by remember { mutableStateOf<HomeView?>(null) }
    var isMenuOpen by remember { mutableStateOf(false) }
    val labels = (tabs + HomeView.MORE).map { it to stringResource(it.label) }
    BoxWithConstraints(modifier) {
        val insets = ShortNavigationBarDefaults.windowInsets.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val sides = insets.calculateStartPadding(direction) + insets.calculateEndPadding(direction)
        val sizes = tabSizes(labels.map { it.second }, maxWidth - sides)
        // Not Material's surfaceContainer: messages and groups have it, and would run into the bar.
        val organizations = LocalOrganizations.current
        val listLabel =
            stringResource(if (organizations?.list?.hasSeveral == true) R.string.organization_switch else R.string.organizations)
        val menuLabel = stringResource(R.string.more_options)
        ShortNavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            // The bar makes all its items equally wide, so it gets one: this row of all the tabs.
            Row {
                labels.forEachIndexed { index, (tab, label) ->
                    val isMore = tab == HomeView.MORE
                    val hold = when {
                        // Also with a single organization, as that's where another one is added.
                        isMore -> organizations?.let { Hold(listLabel, it.openList) }

                        tab.hasMenu -> Hold(menuLabel) {
                            held = tab
                            isMenuOpen = true
                        }

                        else -> null
                    }
                    Box(Modifier.weight(sizes.widths[index].value).fillMaxHeight(), propagateMinConstraints = true) {
                        ShortNavigationBarItem(
                            selected = tab == selected,
                            onClick = { onSelect(tab) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (!isMore) {
                                            val count = state.unreadIn(tab)
                                            CountBadge(
                                                count,
                                                state.hidesCount(tab),
                                                // The open list of direct messages has the row itself.
                                                Modifier.growsWithNew(
                                                    count.takeIf { state != null && tab.highlightsNew && tab != selected },
                                                ),
                                            )
                                        } else if (organizations?.list?.hasNews == true) {
                                            NewsDot(R.string.organization_news)
                                        }
                                    },
                                ) {
                                    AppIcon(if (tab == selected) tab.selectedIcon else tab.icon)
                                }
                            },
                            label = {
                                CompositionLocalProvider(LocalDensity provides sizes.density) {
                                    Text(label, maxLines = 1, softWrap = false)
                                }
                            },
                            modifier = if (hold == null) {
                                Modifier.ignoresHold()
                            } else {
                                Modifier.onHold(onHold = hold.onHold).semantics {
                                    onLongClick(hold.label) {
                                        hold.onHold()
                                        true
                                    }
                                }
                            },
                            interactionSource = rememberMarkedWhile(isMenuOpen && held == tab),
                        )
                        if (held == tab) TabMenu(tab, isMenuOpen, { isMenuOpen = false }, isAbove = true, actions)
                    }
                }
            }
        }
    }
}

/** Added to a label's own width, so that it stays off its neighbors and the screen's edges. */
private val LabelRoom = 8.dp

/** How wide each tab is, and the density their labels are drawn with. */
private class TabSizes(val widths: List<Dp>, val density: Density)

/** Shares [room] between tabs with [labels]. Only if they can't all fit is their text made smaller. */
@Composable
private fun tabSizes(labels: List<String>, room: Dp): TabSizes {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    return remember(labels, room, measurer, style, density) {
        var fontScale = density.fontScale
        while (true) {
            val scaled = Density(density.density, fontScale)
            val widths = labels.map { label ->
                val width = measurer.measure(label, style, maxLines = 1, density = scaled).size.width
                maxOf(with(density) { width.toDp() } + LabelRoom, 48.dp)
            }
            if (widths.max() <= room / labels.size) return@remember TabSizes(widths.map { 1.dp }, scaled)
            val needed = widths.fold(0.dp) { sum, width -> sum + width }
            if (needed <= room) return@remember TabSizes(widths.map { it + (room - needed) / labels.size }, scaled)
            if (fontScale <= 1f) return@remember TabSizes(widths, scaled)
            fontScale -= 0.05f
        }
        @Suppress("UNREACHABLE_CODE")
        error("never")
    }
}

/** Keeps the rows you had scrolled to where they are as another notice comes above them. */
private class NoticeAbove(private var height: Int = 0) {
    private var notice: OpenNotice? = null

    fun onHeight(notice: OpenNotice?, height: Int, scroll: ScrollState) {
        if (notice !== this.notice && scroll.value > 0) scroll.dispatchRawDelta((height - this.height).toFloat())
        this.notice = notice
        this.height = height
    }

    companion object {
        /** The page's place is kept too, with the notice that was there. */
        val Saver = Saver<NoticeAbove, Int>({ it.height }, { NoticeAbove(it) })
    }
}

/** You, the views that aren't tabs, and the settings. */
@Composable
private fun MoreTab(
    state: HomeUiState?,
    layout: HomeLayout<HomeView>,
    draftCount: Int,
    scroll: ScrollState,
    /** Of the menu a held row opens. */
    actions: @Composable (HomeView) -> List<MenuAction>,
    onOpen: (HomeView) -> Unit,
    onNavigate: (Screen) -> Unit,
) = Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 4.dp)) {
    val notice = rememberNotice(HomeView.MORE)
    val above = rememberSaveable(saver = NoticeAbove.Saver) { NoticeAbove() }
    // Only here does the page know how far it can scroll now.
    Column(Modifier.onGloballyPositioned { above.onHeight(notice, it.size.height, scroll) }) { NoticePart(notice) }
    Group {
        state?.realm?.let { YourRow(it) }
        LocalOrganizations.current?.takeIf { it.list.hasSeveral }?.let { OrganizationRow(it) }
    }
    Group {
        for (view in layout.onlyUnderMore(HomeView.choosable)) {
            ViewRow(
                view,
                actions,
                onClick = { onOpen(view) },
                end = {
                    when (view) {
                        HomeView.DRAFTS -> UnreadCount(draftCount, description = R.plurals.draft_count)

                        HomeView.SCHEDULED ->
                            UnreadCount(state?.realm?.scheduledMessages?.size ?: 0, description = R.plurals.scheduled_count)

                        HomeView.REMINDERS ->
                            UnreadCount(state?.realm?.reminders?.size ?: 0, description = R.plurals.reminders_count)

                        HomeView.STARRED -> state?.realm?.takeIf { it.settings[AccountSettings.STARRED_COUNT] != false }?.let {
                            UnreadCount(it.starred.size, description = R.plurals.starred_count)
                        }

                        else -> {
                            val count = state.unreadIn(view)
                            UnreadCount(
                                count,
                                Modifier.growsWithNew(count.takeIf { state != null && view.highlightsNew }),
                                isDot = state.hidesCount(view),
                            )
                        }
                    }
                },
            )
        }
    }
    Group {
        GroupRow(
            stringResource(R.string.settings),
            icon = R.drawable.ic_symbol_settings,
            onClick = { onNavigate(Screen.Settings) },
        )
    }
    Spacer(Modifier.height(noticeRoom(hasButton = true)))
}

/** A [view] that isn't a tab. Held, it has the same menu as its tab. */
@Composable
private fun ViewRow(view: HomeView, actions: @Composable (HomeView) -> List<MenuAction>, onClick: () -> Unit, end: @Composable () -> Unit) =
    Box {
        var isMenuOpen by remember { mutableStateOf(false) }
        // Nothing of the menu is there before the first hold.
        var wasHeld by remember { mutableStateOf(false) }
        val hold = Hold(stringResource(R.string.more_options)) {
            wasHeld = true
            isMenuOpen = true
        }
        GroupRow(
            if (view.hasMenu) Modifier else Modifier.ignoresHold(),
            onClick = onClick,
            hold = hold.takeIf { view.hasMenu },
            lead = { AppIcon(view.icon) },
            end = end,
            interactionSource = rememberMarkedWhile(isMenuOpen),
        ) { Text(stringResource(view.title)) }
        if (wasHeld) TabMenu(view, isMenuOpen, { isMenuOpen = false }, isAbove = false, actions)
    }

/** The organization, which opens the list of all. */
@Composable
private fun OrganizationRow(organizations: OrganizationsUi) {
    val account = organizations.account ?: return
    GroupRow(
        onClick = organizations.openList,
        onClickLabel = stringResource(R.string.organization_switch),
        lead = { AppIcon(R.drawable.ic_symbol_domain) },
        below = if (account.organizationName == null) {
            null
        } else {
            { Text(account.serverAddress, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        end = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (organizations.list.hasNews) NewsDot(R.string.organization_news)
                AppIcon(R.drawable.ic_symbol_unfold_more)
            }
        },
    ) { Text(account.organization, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Opens your card, as a tap on anyone's picture does. */
@Composable
private fun YourRow(realm: RealmState) {
    val self = realm.users[realm.selfUserId] ?: return
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    // Known without asking the server who is around.
    val presence = Presence(emptyMap(), self.id, realm.settings.isPresenceShared).of(self)
    val statusText = realm.statusText(self.id)
    GroupRow(
        onClick = { openPerson(self.id, null) },
        hold = rememberHold(self.sheet()),
        verticalAlignment = ListItemDefaults.verticalAlignment(),
        lead = {
            WithPresence({ presence }, MaterialTheme.colorScheme.surfaceContainer) {
                UserPicture(self, 40.dp)
            }
        },
        below = if (statusText.isEmpty()) null else ({ Text(statusText, maxLines = 2, overflow = TextOverflow.Ellipsis) }),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(self.name, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
            realm.statusEmojiOf(self.id)?.let { StatusEmojiView(it) }
        }
    }
}

// region Rows and headings

internal fun Conversation.key() = when (this) {
    is Conversation.Topic -> "$channelId:${topic.lowercase()}"
    is Conversation.Direct -> "dm" + otherUserIds.joinToString(",")
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) = SectionTitle(AnnotatedString(text), modifier)

@Composable
internal fun SectionTitle(text: AnnotatedString, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun sectionName(section: ChannelSection) = when (section) {
    ChannelSection.Pinned -> stringResource(R.string.section_pinned)
    is ChannelSection.Folder -> section.name
    is ChannelSection.Rest -> stringResource(if (section.hasOthers) R.string.section_other else R.string.section_channels)
}

/** Holding its heading opens the sheet of a folder. The other sections aren't things of their own. */
internal val ChannelSection.held get() = (this as? ChannelSection.Folder)?.let { HasSheet.Folder(it.id) }

// endregion

// region Direct

/** "Sender: text", without the name in a one-to-one conversation when the other person wrote last. Nothing of someone you muted. */
@Composable
internal fun messagePreview(message: Message, realm: RealmState): List<Inline> {
    if (message.senderId in realm.mutedUserIds) return listOf(Inline.Text(stringResource(R.string.muted_message)))
    val conversation = message.conversation
    if (conversation is Conversation.Direct && conversation.otherUserIds == listOf(message.senderId)) return message.content.preview
    val sender = if (message.senderId == realm.selfUserId) stringResource(R.string.you) else message.senderName
    return listOf(Inline.Text(stringResource(R.string.message_preview, sender, ""))) + message.content.preview
}

/** Italic for the empty topic, whose name is only a stand-in. A topic really named that stays upright. */
internal val Conversation.nameStyle: FontStyle?
    get() = if (this is Conversation.Topic && topic.isEmpty()) FontStyle.Italic else null

/**
 * A conversation's name in a list: the topic, or the people in a direct conversation. The one
 * with yourself is named after you, as in every list of the web app (pm_list_data.ts,
 * inbox_ui.ts format_dm, recent_view_ui.ts).
 */
@Composable
internal fun conversationNameText(conversation: Conversation, realm: RealmState): AnnotatedString = when (conversation) {
    is Conversation.Topic -> topicNameText(conversation.topic, realm)
    is Conversation.Direct -> directNameText(realm.directName(conversation), conversation)
}

/** The [names] of a direct conversation, with "(you)" behind your own. */
@Composable
internal fun directNameText(names: String, conversation: Conversation.Direct): AnnotatedString {
    if (conversation.otherUserIds.isNotEmpty()) return AnnotatedString(names)
    val note = SpanStyle(MaterialTheme.colorScheme.onSurfaceVariant)
    val you = stringResource(R.string.you_marker)
    return remember(names, note, you) {
        buildAnnotatedString {
            append(names)
            withStyle(note) { append(" $you") }
        }
    }
}

/**
 * [conversationNameText] in the Direct tab, as in the web app's left sidebar (pm_list_data.ts,
 * pm_list_item.hbs): with one other person who isn't a bot, their status emoji follows the name, and
 * with yourself, a faded "(you)" comes between your name and your status emoji.
 */
@Composable
internal fun directNameWithStatus(
    conversation: Conversation.Direct,
    realm: RealmState,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val person = conversation.recipientIds(realm.selfUserId).singleOrNull()?.takeIf { realm.users[it]?.isBot != true }
        ?: return conversationNameText(conversation, realm) to emptyMap()
    val you = if (conversation.otherUserIds.isEmpty()) stringResource(R.string.you_marker) else null
    // Not the name's color at half opacity as there, which is under 4.5:1 on every row.
    val noteStyle = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)
    return namesWithStatus(listOf(NameWithStatus(realm.userName(person), realm.statusEmojiOf(person), you)), noteStyle)
}

@Composable
internal fun DirectAvatar(
    conversation: Conversation.Direct,
    realm: RealmState,
    size: Int,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    /** What the picture is on, drawn around the presence dot. A group's square is a step from it. */
    background: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    if (conversation.otherUserIds.size > 1) {
        val colors = ZulixTheme.colors
        val square = if (background == colors.unreadCard) colors.unreadCardHighest else MaterialTheme.colorScheme.surfaceContainerHighest
        GroupSquare(size.dp, color = square)
    } else {
        val user = realm.users[conversation.otherUserIds.firstOrNull() ?: realm.selfUserId]
        val picture = @Composable { UserPicture(user, size.dp) }
        if (user == null || presenceOf == null) {
            picture()
        } else {
            WithPresence(remember(presenceOf, user) { { presenceOf(user) } }, background, picture)
        }
    }
}

// endregion
