package dev.ondt.zulix.ui.home

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.debug.StartContentShown
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.TabCrossfade
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.BesideButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.channelClickable
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.foldLabel
import dev.ondt.zulix.ui.components.foldState
import dev.ondt.zulix.ui.components.noticeRoom
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.drafts.DraftsScreen
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.directNamesWithStatus
import dev.ondt.zulix.ui.feed.namesWithStatus
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.rememberTabSwitch
import dev.ondt.zulix.ui.search.SearchMessagesButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.time.Instant

/** [isCurrent]: whether the home screen is the one showing, rather than under another. */
@Composable
fun HomeScreen(
    serverAddress: String,
    onNavigate: (Screen) -> Unit,
    isCurrent: Boolean = true,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val error by viewModel.connectionError.collectAsStateWithLifecycle()
    val draftCount by viewModel.draftCount.collectAsStateWithLifecycle()
    val lists = rememberChannelListState(viewModel) ?: return
    HomeContent(
        serverAddress, state, layout ?: return, status, error, viewModel.presence, lists, onNavigate,
        backEnabled = isCurrent,
        draftCount = draftCount,
        drafts = { DraftsScreen(from = null, onBack = null, onNavigate, onOpen = { onNavigate(it.toScreen()) }) },
    ) { narrow ->
        FeedScreen(Screen.Feed(narrow), onBack = null, onNavigate, onReplace = onNavigate)
    }
}

/** What touching a channel does in the lists, and what's folded in the Inbox: nothing unless touching a channel folds there. */
@Immutable
data class ChannelListState(val touches: ChannelTouches, val folded: Set<String>, val onFold: (String) -> Unit)

/** Null for a moment at startup, so that the Inbox never shows rows and then folds them away. */
@Composable
private fun rememberChannelListState(viewModel: HomeViewModel): ChannelListState? {
    val touches = viewModel.touches.collectAsStateWithLifecycle().value ?: return null
    val folded = viewModel.folded.collectAsStateWithLifecycle().value ?: return null
    return remember(touches, folded) {
        ChannelListState(touches, if (touches.inbox.folds) folded else emptySet(), viewModel::toggleFolded)
    }
}

/**
 * Only the tabs change what the home screen shows. A view opened from More is a screen of its
 * own: see [HomeListScreen], and [FeedScreen] for the feeds. A feed tab brings its own top bar.
 *
 * The tabs follow Material 3's navigation bar: each tab keeps its own state, such as how far it's
 * scrolled, and tapping the selected tab again scrolls it back to the top ([LocalTabReselected]).
 * Switching tabs is a short crossfade ([TabCrossfade]). Back from any other tab goes to the one
 * the app starts on ([rememberTabSwitch]), from where the app is left.
 */
@Composable
fun HomeContent(
    serverAddress: String,
    state: HomeUiState?,
    layout: HomeLayout<HomeView>,
    status: ConnectionStatus,
    error: Throwable?,
    presence: Flow<Presence?>,
    lists: ChannelListState,
    onNavigate: (Screen) -> Unit,
    backEnabled: Boolean = true,
    draftCount: Int = 0,
    drafts: @Composable () -> Unit = {},
    feed: @Composable (Narrow) -> Unit,
) {
    val tabs = layout.tabs
    var chosen by rememberSaveable { mutableStateOf<HomeView?>(null) }
    // The one it opened on stays the start: fresh data with another home view doesn't take the tab
    // you're looking at away.
    val homeView = state?.realm?.settings?.homeView
    val openedOn = remember(homeView != null) { homeView }
    val start = HomeView.start(tabs, openedOn)
    // A tab you've just removed in Customize tabs leaves you on the first one.
    val view = chosen?.takeIf { it in tabs || it == HomeView.MORE } ?: start
    val viewStates = rememberSaveableStateHolder()
    val open = { other: HomeView -> onNavigate(other.toScreen()) }
    val reselected = remember { MutableSharedFlow<HomeView>(extraBufferCapacity = 1) }
    val tabSwitch = rememberTabSwitch(view, backTo = start, enabled = backEnabled && view != start) { chosen = start }
    val motion = MaterialTheme.motionScheme
    val snackbar = remember { SnackbarHostState() }

    if (view == HomeView.DRAFTS || view == HomeView.MORE) StartContentShown()
    Scaffold(
        bottomBar = { HomeNavigation(tabs, view, state) { tab -> if (tab == view) reselected.tryEmit(tab) else chosen = tab } },
        floatingActionButton = {
            // Only the lists have it: it shrinks away on the others.
            AnimatedVisibility(
                state != null && view.narrow == null && view != HomeView.DRAFTS && view != HomeView.MORE,
                enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                NewMessageButton(onNavigate)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        // Each tab brings its own top bar, so only the tabs below it are taken care of here.
        val below = PaddingValues(bottom = padding.calculateBottomPadding())
        val direction = LocalLayoutDirection.current
        val sides = PaddingValues(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
        TabCrossfade(tabSwitch, ZulixTheme.colors.background, Modifier.padding(below).consumeWindowInsets(below)) { tab ->
            val tabReselected = remember(tab) { reselected.filter { it == tab }.map { } }
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalTabReselected provides tabReselected) {
                    viewStates.SaveableStateProvider(tab) {
                        if (tab.narrow != null) {
                            feed(tab.narrow)
                        } else if (tab == HomeView.DRAFTS) {
                            drafts()
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                val search = { onNavigate(Screen.Search()) }
                                val moreScroll = if (tab == HomeView.MORE) rememberTabScrollState() else null
                                if (moreScroll != null) {
                                    PageTopBar(stringResource(tab.title), moreScroll.canScrollBackward, onBack = null) {
                                        AppIconButton(
                                            R.drawable.ic_symbol_search,
                                            stringResource(R.string.search_messages),
                                            search,
                                            iconSize = 24.dp,
                                        )
                                    }
                                } else {
                                    HomeTopBar(tab, onBack = null, search, actions = { ViewActions(tab, state, onNavigate) })
                                }
                                Box(Modifier.padding(sides).consumeWindowInsets(sides).fillMaxSize()) {
                                    if (moreScroll != null) {
                                        MoreTab(state, layout, draftCount, moreScroll, onOpen = open, onNavigate)
                                    } else {
                                        HomeList(
                                            tab,
                                            serverAddress,
                                            state,
                                            status,
                                            error,
                                            presence,
                                            lists,
                                            PaddingValues(bottom = noticeRoom()),
                                            snackbar,
                                            onNavigate,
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

/** A list from the home screen that isn't a tab, as its own screen, opened from More. */
@Composable
fun HomeListScreen(
    view: HomeView,
    serverAddress: String,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val error by viewModel.connectionError.collectAsStateWithLifecycle()
    val lists = rememberChannelListState(viewModel) ?: return
    HomeListContent(view, serverAddress, state, status, error, viewModel.presence, lists, onBack, onNavigate)
}

@Composable
fun HomeListContent(
    view: HomeView,
    serverAddress: String,
    state: HomeUiState?,
    status: ConnectionStatus,
    error: Throwable?,
    presence: Flow<Presence?>,
    lists: ChannelListState,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) = Scaffold(
    topBar = { HomeTopBar(view, onBack, onSearch = { onNavigate(Screen.Search()) }, actions = { ViewActions(view, state, onNavigate) }) },
    floatingActionButton = { if (state != null) NewMessageButton(onNavigate) },
    snackbarHost = { SnackbarHost(snackbar) },
    containerColor = ZulixTheme.colors.background,
) { padding ->
    val bars = padding.behindGestureBar()
    Box(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize()) {
        HomeList(
            view,
            serverAddress,
            state,
            status,
            error,
            presence,
            lists,
            PaddingValues(bottom = padding.bottomBehind(bars) + noticeRoom()),
            snackbar,
            onNavigate,
        )
        ConnectionNotice(
            status,
            Modifier.align(Alignment.BottomStart)
                .padding(start = NoticeMargin, end = BesideButton, bottom = padding.bottomBehind(bars) + NoticeMargin),
        )
    }
}

/**
 * In Material's primaryContainer (ZulixColors.fab). The new conversation grows out of it (a
 * container transform).
 */
@Composable
private fun NewMessageButton(onNavigate: (Screen) -> Unit) {
    val spot = rememberMorphSpot("new message", fabLook())
    FloatingActionButton(onClick = { spot.open { onNavigate(Screen.NewConversation()) } }, Modifier.morphSpot(spot)) {
        AppIcon(R.drawable.ic_symbol_edit_square, size = 24.dp, contentDescription = stringResource(R.string.new_message))
    }
}

/** The same list as a tab or as its own screen, with [listPadding] under its last row. */
@Composable
private fun HomeList(
    view: HomeView,
    serverAddress: String,
    state: HomeUiState?,
    status: ConnectionStatus,
    error: Throwable?,
    presence: Flow<Presence?>,
    lists: ChannelListState,
    listPadding: PaddingValues,
    snackbar: SnackbarHostState,
    onNavigate: (Screen) -> Unit,
    /** Another list, as a tab if it is one. */
    onOpenView: (HomeView) -> Unit = { onNavigate(it.toScreen()) },
) {
    when {
        // Past the first connection, or without one, the lists are only being worked out: a moment.
        state == null -> if (status == ConnectionStatus.CONNECTING) FirstConnection(serverAddress, error)

        view == HomeView.INBOX -> InboxTab(state, lists, listPadding, onNavigate, onOpenView)

        view == HomeView.RECENT -> RecentList(listPadding, snackbar, onNavigate)

        view == HomeView.CHANNELS -> ChannelsTab(state.channels, lists.touches.channels, listPadding, onNavigate)

        view == HomeView.DIRECT -> DirectTab(state, presence, listPadding, onNavigate)
    }
    if (state != null && view != HomeView.RECENT) StartContentShown() // Recent may come a moment later
}

/**
 * The top bar of a list, as a tab or as its own screen. Its end has message search first, in the
 * same place on every tab (a feed tab's top bar has it there too), then [actions] of the view's
 * own, as a feed's top bar has its menu. Recent's has a field instead: [RecentTopBar].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopBar(view: HomeView, onBack: (() -> Unit)?, onSearch: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) =
    if (view == HomeView.RECENT) {
        RecentTopBar(onBack, onSearch)
    } else {
        TopAppBar(
            title = { Text(stringResource(view.title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { if (onBack != null) AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
            actions = {
                SearchMessagesButton(onSearch)
                actions()
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
        )
    }

/** A list's own actions at the end of its top bar: the Inbox's filter menu, and every direct message in one feed. */
@Composable
private fun ViewActions(view: HomeView, state: HomeUiState?, onNavigate: (Screen) -> Unit) {
    if (view == HomeView.INBOX && state != null) {
        val viewModel: HomeViewModel = hiltViewModel()
        InboxFilterMenu(state.inboxFilter, viewModel::setInboxFilter)
    }
    if (view == HomeView.DIRECT) {
        AppIconButton(
            R.drawable.ic_all_messages,
            stringResource(R.string.direct_message_feed),
            { onNavigate(Screen.Feed(Narrow.AllDirect)) },
        )
    }
}

private fun HomeUiState?.unreadIn(view: HomeView): Int = when (view) {
    HomeView.INBOX -> this?.inboxUnread
    HomeView.DIRECT -> this?.inbox?.direct?.sumOf { it.unread }
    HomeView.MENTIONS -> this?.mentions
    else -> null
} ?: 0

/**
 * Material 3's own label for a badge with a number (BadgeTokens.LargeLabelTextFont), taken
 * from a default Typography rather than Zulix's: labelSmall in sans serif (Roboto), Medium,
 * 11sp on a 16sp line, 0.5sp letter spacing.
 */
private val MaterialBadgeLabel = Typography().labelSmall

private const val MAX_BADGE_FONT_SCALE = 1.3f

/** How far out a badge moves when the text is twice as large. */
private val BadgeShift = 16.dp

@Composable
private fun CountBadge(count: Int) {
    if (count > 0) {
        // With large text it grows less than that and moves out, so that its icon can still be seen.
        val density = LocalDensity.current
        val fontScale = density.fontScale.coerceAtMost(MAX_BADGE_FONT_SCALE)
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            Badge(
                Modifier.offset(x = BadgeShift * (fontScale - 1).coerceAtLeast(0f)),
                containerColor = ZulixTheme.colors.tabBadge,
                contentColor = ZulixTheme.colors.tabBadgeText,
            ) {
                Text(if (count > 999) "999+" else "$count", maxLines = 1, softWrap = false, style = MaterialBadgeLabel)
            }
        }
    }
}

/**
 * Material's navigation bar. Its tabs are equally wide until a large font makes some label too wide
 * for that. Then each gets the room its label needs, as every label has to show in full.
 */
@Composable
private fun HomeNavigation(tabs: List<HomeView>, selected: HomeView, state: HomeUiState?, onSelect: (HomeView) -> Unit) {
    val colors = ZulixTheme.colors
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.onSelected,
        selectedTextColor = colors.text,
        indicatorColor = colors.selected,
        unselectedIconColor = colors.textMuted,
        unselectedTextColor = colors.textMuted,
    )
    val labels = (tabs + HomeView.MORE).map { it to stringResource(it.label) }
    BoxWithConstraints {
        val insets = NavigationBarDefaults.windowInsets.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val sides = insets.calculateStartPadding(direction) + insets.calculateEndPadding(direction)
        val sizes = tabSizes(labels.map { it.second }, maxWidth - sides - TabGap * (labels.size - 1))
        NavigationBar(containerColor = colors.navigation) {
            labels.forEachIndexed { index, (tab, label) ->
                NavigationBarItem(
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    icon = {
                        BadgedBox(badge = { CountBadge(state.unreadIn(tab)) }) {
                            AppIcon(if (tab == selected) tab.selectedIcon else tab.icon, size = 24.dp)
                        }
                    },
                    modifier = Modifier.weight(sizes.widths[index].value),
                    label = {
                        CompositionLocalProvider(LocalDensity provides sizes.density) { Text(label, maxLines = 1, softWrap = false) }
                    },
                    colors = itemColors,
                )
            }
        }
    }
}

/** Between two tabs, as NavigationBar lays them out. */
private val TabGap = 8.dp

/** Added to a label's own width, so that the first and the last one stay off the screen's edges. */
private val LabelRoom = 4.dp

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

/** You, the views that aren't tabs, in the desktop app's order, and the settings. */
@Composable
private fun MoreTab(
    state: HomeUiState?,
    layout: HomeLayout<HomeView>,
    draftCount: Int,
    scroll: ScrollState,
    onOpen: (HomeView) -> Unit,
    onNavigate: (Screen) -> Unit,
) = Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 4.dp)) {
    state?.realm?.let { YourRow(it) }
    Group {
        for (view in layout.onlyUnderMore(HomeView.choosable)) {
            GroupRow(
                stringResource(view.title),
                icon = view.icon,
                onClick = { onOpen(view) },
                end = {
                    if (view == HomeView.DRAFTS) {
                        UnreadCount(draftCount, ZulixTheme.colors.listBadge, description = R.plurals.draft_count)
                    } else {
                        UnreadCount(state.unreadIn(view), ZulixTheme.colors.listBadge)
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
    Spacer(Modifier.height(noticeRoom()))
}

/** Opens your card, as a tap on anyone's picture does. */
@Composable
private fun YourRow(realm: RealmState) {
    val self = realm.users[realm.selfUserId] ?: return
    val openPerson = LocalContentEnvironment.current.onOpenPerson
    // Known without asking the server who is around.
    val presence = Presence(emptyMap(), self.id, realm.settings.isPresenceShared).of(self)
    val statusText = realm.statusText(self.id)
    Group {
        GroupRow(
            onClick = { openPerson(self.id, null) },
            lead = { WithPresence({ presence }, ZulixTheme.colors.card) { Avatar(self.avatarUrl?.let { absoluteUrl(it) }, 40.dp) } },
            below = if (statusText.isEmpty()) null else ({ Text(statusText, maxLines = 2, overflow = TextOverflow.Ellipsis) }),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(self.name, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
                realm.statusEmojiOf(self.id)?.let { StatusEmojiView(it) }
            }
        }
    }
}

@Composable
private fun FirstConnection(serverAddress: String, error: Throwable?) = Column(
    Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    // TalkBack says "Loading" for it and the lines, which it doesn't read; the error it does.
    CircularProgressIndicator(Modifier.loadingSemantics())
    if (error != null) Text(errorMessage(error), color = ZulixTheme.colors.textMuted, textAlign = TextAlign.Center)
    // The steps, if they're on, stay through an error: the next try is the same step.
    StartupTasks(fallback = if (error == null) stringResource(R.string.connecting, serverAddress) else null)
}

// region Inbox

@Composable
private fun InboxTab(
    state: HomeUiState,
    lists: ChannelListState,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    onOpenView: (HomeView) -> Unit,
) {
    val inbox = state.inbox
    if (inbox.isEmpty) return InboxEmpty(state.inboxFilter, onOpenView)
    LazyColumn(Modifier.fillMaxSize(), rememberTabListState(), listPadding) {
        if (inbox.direct.isNotEmpty()) {
            val isFolded = DIRECT_KEY in lists.folded
            item(key = DIRECT_KEY, contentType = "section") {
                if (lists.touches.inbox.folds) {
                    InboxDirectHeader(inbox.direct, isFolded, Modifier.animateItem()) { lists.onFold(DIRECT_KEY) }
                } else {
                    SectionTitle(stringResource(R.string.section_direct))
                }
            }
            items(if (isFolded) emptyList() else inbox.direct, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                InboxRow(row, state.realm, Modifier.animateItem()) { onNavigate(row.conversation.toScreen()) }
            }
        }
        for ((section, channels) in inbox.sections) {
            if (inbox.direct.isNotEmpty() || inbox.sections.size > 1) {
                item(key = "section$section", contentType = "section") { SectionTitle(sectionName(section), Modifier.animateItem()) }
            }
            for (channel in channels) {
                val key = "channel${channel.channel.id}"
                // One with only the general chat opens it, so there would be no way to unfold it.
                val isFolded = key in lists.folded && !channel.channel.isGeneralChatOnly
                val topics = if (isFolded) emptyList() else channel.topics
                item(key = key, contentType = "channel") {
                    InboxChannelHeader(channel, lists.touches.inbox, isFolded, { lists.onFold(key) }, Modifier.animateItem(), onNavigate)
                }
                items(topics, key = { "c" + it.conversation.key() }, contentType = { "row" }) { row ->
                    InboxRow(row, state.realm, Modifier.animateItem()) { onNavigate(row.conversation.toScreen()) }
                }
            }
        }
    }
}

/**
 * The web app's empty Inbox (inbox_no_unreads.hbs), with its links as buttons. Under "Followed
 * topics" it offers to include the rest, which goes back to the standard view as there.
 */
@Composable
private fun InboxEmpty(filter: InboxFilter, onOpenView: (HomeView) -> Unit) {
    val viewModel: HomeViewModel = hiltViewModel()
    val followed = filter == InboxFilter.FOLLOWED
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        AppIcon(R.drawable.ic_inbox, size = 40.dp, tint = ZulixTheme.colors.icon)
        Text(
            stringResource(R.string.inbox_empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(if (followed) R.string.inbox_empty_followed_text else R.string.inbox_empty_text),
            color = ZulixTheme.colors.textMuted,
            textAlign = TextAlign.Center,
        )
        if (followed) {
            Button(
                { viewModel.setInboxFilter(InboxFilter.DEFAULT) },
                Modifier.padding(top = 8.dp),
                colors = filledButtonColors(),
            ) { Text(stringResource(R.string.inbox_include_unfollowed)) }
        }
        TextButton({ onOpenView(HomeView.RECENT) }) { Text(stringResource(R.string.inbox_view_recent)) }
    }
}

internal fun Conversation.key() = when (this) {
    is Conversation.Topic -> "$channelId:${topic.lowercase()}"
    is Conversation.Direct -> "dm" + otherUserIds.joinToString(",")
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) = SectionTitle(AnnotatedString(text), modifier)

@Composable
internal fun SectionTitle(text: AnnotatedString, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = ZulixTheme.colors.sectionHeading,
)

@Composable
private fun sectionName(section: ChannelSection) = when (section) {
    ChannelSection.Pinned -> stringResource(R.string.section_pinned)
    is ChannelSection.Folder -> section.name
    is ChannelSection.Rest -> stringResource(if (section.hasOthers) R.string.section_other else R.string.section_channels)
}

private const val DIRECT_KEY = "direct"

/**
 * The direct conversations' [SectionTitle] while touching a channel folds its topics: a tap folds
 * these too. As in the web app (inbox.css), it has the count and the @ mark only while folded.
 */
@Composable
private fun InboxDirectHeader(rows: List<ConversationRow>, isFolded: Boolean, modifier: Modifier, onFold: () -> Unit) = Row(
    modifier.fillMaxWidth().foldState(isFolded).clickable(onClickLabel = foldLabel(isFolded), onClick = onFold).padding(end = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    // The title has more room above than below.
    val centered = Modifier.padding(top = 12.dp)
    SectionTitle(stringResource(R.string.section_direct))
    FoldChevron(isFolded, ZulixTheme.colors.sectionHeading, centered.offset(x = -12.dp))
    Spacer(Modifier.weight(1f))
    if (isFolded) {
        if (rows.any { it.hasMention }) Box(centered) { MentionMarker() }
        UnreadCount(rows.sumOf { it.unread }, ZulixTheme.colors.listBadge, centered)
    }
}

/** Points down while folded and up otherwise, and fades while folded, as in the web app (inbox.css). */
@Composable
private fun FoldChevron(isFolded: Boolean, tint: Color, modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    val turn by animateFloatAsState(if (isFolded) 0f else 180f, motion.fastSpatialSpec(), label = "fold")
    val alpha by animateFloatAsState(if (isFolded) 0.5f else 1f, motion.fastEffectsSpec(), label = "fold fade")
    AppIcon(
        R.drawable.ic_chevron_down,
        modifier.graphicsLayer {
            rotationZ = turn
            this.alpha = alpha
        },
        16.dp,
        tint,
    )
}

/** The web app's recipient bar: the channel's color is how you recognize it. */
@Composable
private fun InboxChannelHeader(
    item: InboxChannel,
    touch: ChannelTouch,
    isFolded: Boolean,
    onFold: () -> Unit,
    modifier: Modifier,
    onNavigate: (Screen) -> Unit,
) = Row(
    modifier.fillMaxWidth().background(ZulixTheme.colors.recipientBar(item.channel.color))
        .channelClickable(item.channel.id, onNavigate, touch, item.channel.isGeneralChatOnly, isFolded, onFold)
        .heightIn(min = InboxRowHeight).padding(horizontal = 16.dp, vertical = InboxRowPadding),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(InboxTextStart - 16.dp)) { ChannelIcon(item.channel) }
    // The topics' size and line height, as in the web app's Inbox (inbox.css .inbox-header-name-text),
    // so a bar is exactly as tall as a one-line row at any text size.
    Row(Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            item.channel.name,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (touch.folds && !item.channel.isGeneralChatOnly) {
            val chevron = @Composable { FoldChevron(isFolded, ZulixTheme.colors.foldChevron, Modifier.padding(start = 4.dp)) }
            if (touch.tap == ChannelAction.FOLD) {
                chevron()
            } else {
                // Where a long press folds, so does a tap on the chevron, which shows it by turning. TalkBack has the long press.
                Box(
                    Modifier.size(48.dp, 28.dp).clearAndSetSemantics {}.clickable(null, indication = null, onClick = onFold),
                    contentAlignment = Alignment.CenterStart,
                ) { chevron() }
            }
        }
    }
    if (item.hasMention) MentionMarker()
    // The web app marks a muted channel's bar (inbox_stream_header_row.hbs). Under the standard
    // view only its unmuted and followed topics are listed, under "All topics" every one.
    // TODO: Make the mark tappable, opening the channel's mute setting as on desktop. Parked until
    // muting and following are worked on as a feature.
    if (item.channel.isMuted) {
        AppIcon(
            R.drawable.ic_mute,
            Modifier.padding(horizontal = 4.dp),
            16.dp,
            ZulixTheme.colors.visibilityMarker,
            stringResource(R.string.muted),
        )
    }
    UnreadCount(item.unread, ZulixTheme.colors.inboxBadge(item.channel.color))
}

@Composable
private fun InboxRow(row: ConversationRow, realm: RealmState, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().background(ZulixTheme.colors.row).clickable(onClick = onClick)
        .heightIn(min = InboxRowHeight).padding(horizontal = 16.dp, vertical = InboxRowPadding),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(InboxTextStart - 16.dp)) {
        if (row.conversation is Conversation.Direct) {
            DirectAvatar(
                row.conversation,
                realm,
                28,
                groupIcon = ZulixTheme.colors.text.copy(alpha = 0.7f),
            )
        }
    }
    val (name, statusEmoji) = conversationNameWithStatus(row.conversation, realm)
    Text(
        name,
        Modifier.weight(1f).padding(end = 8.dp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge,
        fontStyle = row.conversation.nameStyle,
        inlineContent = statusEmoji,
    )
    if (row.hasMention) MentionMarker()
    VisibilityMark(row.visibility)
    val colors = ZulixTheme.colors
    UnreadCount(row.unread, row.channelIn(realm)?.let { colors.inboxBadge(it.color) } ?: colors.listBadge)
}

/** Next to a count that includes a mention of you: the row's text, faded as in the web app. */
@Composable
internal fun MentionMarker(onlyMuted: Boolean = false) = AppIcon(
    R.drawable.ic_at_sign,
    Modifier.padding(horizontal = 4.dp),
    16.dp,
    ZulixTheme.colors.mentionMarker(onlyMuted),
    stringResource(R.string.mentioned),
)

/** The channel a topic is in, or null for a direct conversation. */
private fun ConversationRow.channelIn(realm: RealmState) = (conversation as? Conversation.Topic)?.let { realm.channels[it.channelId] }

/**
 * Where the names of channels, topics and people all start: after the 16dp margin,
 * a 28dp column for channel icons and pictures, and an 8dp gap.
 */
private val InboxTextStart = 52.dp

/**
 * Channel bars, topics and people in the Inbox are all this tall, unless a name wraps:
 * as tall as the recipient bars in a channel's feed. The 28dp pictures set it; a one-line
 * name (22.5sp) and the unread count (21sp) fit with room to spare.
 */
private val InboxRowHeight = 38.dp

/** Leaves the 28dp pictures of direct conversations 5dp above and below in a 38dp row. */
private val InboxRowPadding = 5.dp

/**
 * A topic's follow, unmute or mute mark in the Inbox and a channel's topic list, as the web app
 * draws it in its inbox without hover (inbox_row.hbs, inbox.css): black or white at 45%. Its hover-only mark for a topic that follows its channel has no place
 * on a phone.
 *
 * TODO: Make the mark tappable, opening the topic's visibility menu as on desktop. Parked until
 * muting and following are worked on as a feature.
 */
@Composable
internal fun VisibilityMark(visibility: TopicVisibility) {
    if (visibility == TopicVisibility.INHERIT) return
    AppIcon(
        visibility.icon,
        Modifier.padding(horizontal = 4.dp),
        16.dp,
        ZulixTheme.colors.visibilityMarker,
        stringResource(
            when (visibility) {
                TopicVisibility.FOLLOWED -> R.string.topic_followed
                TopicVisibility.UNMUTED -> R.string.topic_unmuted
                else -> R.string.topic_muted
            },
        ),
    )
}

// endregion

// region Direct

/** Presence is only kept up to date while this tab is showing. */
@Composable
private fun DirectTab(state: HomeUiState, presence: Flow<Presence?>, listPadding: PaddingValues, onNavigate: (Screen) -> Unit) {
    val current = presence.collectAsStateWithLifecycle(null)
    ConversationList(
        state.direct,
        state.realm,
        R.string.direct_empty,
        listPadding,
        onNavigate,
        presenceOf = remember(current) { { current.value?.of(it) } },
        groupIcon = ZulixTheme.colors.dmPartnersIcon,
    )
}

@Composable
private fun ConversationList(
    rows: List<ConversationRow>,
    realm: RealmState,
    @StringRes emptyText: Int,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    groupIcon: Color,
) {
    if (rows.isEmpty()) return EmptyState(R.drawable.ic_recent, stringResource(emptyText))
    LazyColumn(Modifier.fillMaxSize(), rememberTabListState(), listPadding) {
        items(rows, key = { it.conversation.key() }) { row ->
            DirectListItem(
                row,
                row.conversation as Conversation.Direct,
                realm,
                Modifier.animateItem(),
                presenceOf = presenceOf,
                groupIcon = groupIcon,
            ) {
                onNavigate(row.conversation.toScreen())
            }
        }
    }
}

@Composable
private fun DirectListItem(
    row: ConversationRow,
    conversation: Conversation.Direct,
    realm: RealmState,
    modifier: Modifier = Modifier,
    presenceOf: ((User) -> PresenceStatus?)?,
    groupIcon: Color,
    onClick: () -> Unit,
) {
    val colors = ZulixTheme.colors
    Column(modifier.background(colors.row).clickable(onClick = onClick)) {
        // Two lines, 44.5dp, next to the 40dp avatar: centered, as Material centers a two-line item's leading content.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DirectAvatar(conversation, realm, 40, presenceOf, groupIcon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (name, statusEmoji) = conversationNameWithStatus(conversation, realm, oneToOneOnly = true)
                    Text(
                        name,
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.rowTitle(row.isMuted),
                        fontWeight = if (row.unread > 0) FontWeight.SemiBold else FontWeight.Normal,
                        inlineContent = statusEmoji,
                    )
                    row.lastMessageAt?.let { ListTime(it, realm) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InlineText(
                        row.lastMessage?.let { messagePreview(it, realm) }.orEmpty(),
                        Modifier.weight(1f).padding(end = if (row.unread > 0) 8.dp else 0.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium.copy(color = colors.textMuted),
                    )
                    if (row.hasMention) MentionMarker()
                    // 18.5sp, inside the preview's 20sp line, so it doesn't make the row taller.
                    UnreadCount(row.unread, if (row.isMuted) colors.mutedBadge else colors.listBadge)
                }
            }
        }
    }
}

/** "Sender: text", without the name in a one-to-one conversation when the other person wrote last. Nothing of someone you muted. */
@Composable
internal fun messagePreview(message: Message, realm: RealmState): List<Inline> {
    if (message.senderId in realm.mutedUserIds) return listOf(Inline.Text(stringResource(R.string.muted_message)))
    val conversation = message.conversation
    if (conversation is Conversation.Direct && conversation.otherUserIds == listOf(message.senderId)) return message.content.preview
    val sender = if (message.senderId == realm.selfUserId) stringResource(R.string.you) else message.senderName
    return listOf(Inline.Text(stringResource(R.string.message_preview, sender, ""))) + message.content.preview
}

/** When a row's last message was sent, at the end of one of its lines. */
@Composable
internal fun ListTime(sentAt: Instant, realm: RealmState) = Text(
    Times.listStamp(sentAt, use24HourTime(realm.settings)),
    Modifier.padding(start = 8.dp),
    maxLines = 1,
    style = MaterialTheme.typography.bodySmall,
    color = ZulixTheme.colors.textMuted,
)

@Composable
internal fun ChannelLabel(channel: Channel?, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ChannelIcon(channel, size = 14.dp)
        Text(
            channel?.name ?: stringResource(R.string.unknown_channel),
            Modifier.weight(1f, fill = false).padding(start = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = ZulixTheme.colors.textMuted,
        )
        if (channel?.isArchived == true) {
            Spacer(Modifier.width(4.dp))
            ArchivedMark(MaterialTheme.typography.bodySmall)
        }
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
    is Conversation.Direct -> AnnotatedString(realm.directName(conversation))
}

/**
 * [conversationNameText] with each person's status emoji after their name, as the web app's inbox
 * shows them (inbox_ui.ts format_dm). With [oneToOneOnly], as its left sidebar's direct messages
 * (pm_list_data.ts, pm_list_item.hbs): only in a conversation with one other person, who isn't a
 * bot, or with yourself, where a faded "(you)" comes between your name and your status emoji.
 */
@Composable
internal fun conversationNameWithStatus(
    conversation: Conversation,
    realm: RealmState,
    oneToOneOnly: Boolean = false,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val direct = conversation as? Conversation.Direct
    val withSelf = direct != null && direct.otherUserIds.isEmpty()
    val you = if (oneToOneOnly && withSelf) stringResource(R.string.you_marker) else null
    val names = direct
        ?.takeIf { you != null || it.recipientIds(realm.selfUserId).any { id -> realm.statusEmoji(id) != null } }
        ?.takeIf { !oneToOneOnly || it.recipientIds(realm.selfUserId).let { ids -> ids.size == 1 && realm.users[ids[0]]?.isBot != true } }
        // In the order of RealmState.directName.
        ?.let { realm.directNamesWithStatus(it, String.CASE_INSENSITIVE_ORDER) }
        ?.map { if (you != null) it.copy(note = you) else it }
    // .my_user_status (right_sidebar.css): the name's color at half opacity.
    val noteStyle = SpanStyle(color = LocalContentColor.current.copy(alpha = 0.5f))
    return if (names != null) namesWithStatus(names, noteStyle) else conversationNameText(conversation, realm) to emptyMap()
}

@Composable
internal fun DirectAvatar(
    conversation: Conversation.Direct,
    realm: RealmState,
    size: Int,
    presenceOf: ((User) -> PresenceStatus?)? = null,
    /**
     * The color of the group icon, as the web app draws it in each list: violet in the left
     * sidebar's direct messages (--color-left-sidebar-dm-partners-icon, left_sidebar.css),
     * the row's text at 0.6 opacity in recent conversations (recent_view.css), and at 0.7
     * in the inbox (inbox.css).
     */
    groupIcon: Color,
) {
    if (conversation.otherUserIds.size > 1) {
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            AppIcon(R.drawable.ic_dm_groups_3, size = (size * 0.6f).dp, tint = groupIcon)
        }
    } else {
        val user = realm.users[conversation.otherUserIds.firstOrNull() ?: realm.selfUserId]
        val picture = @Composable { Avatar(user?.avatarUrl?.let { absoluteUrl(it) }, size.dp) }
        if (user == null || presenceOf == null) {
            picture()
        } else {
            WithPresence(remember(presenceOf, user) { { presenceOf(user) } }, ZulixTheme.colors.row, picture)
        }
    }
}

// endregion

// region Channels

@Composable
private fun ChannelsTab(groups: List<ChannelGroup>, touch: ChannelTouch, listPadding: PaddingValues, onNavigate: (Screen) -> Unit) {
    if (groups.isEmpty()) return EmptyState(R.drawable.ic_hashtag, stringResource(R.string.channels_empty))
    var expanded by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    LazyColumn(Modifier.fillMaxSize(), rememberTabListState(), listPadding) {
        groups.forEachIndexed { index, group ->
            if (groups.size > 1) {
                item(key = "section$index", contentType = "section") { SectionTitle(sectionName(group.section)) }
            }
            val shown = if (index in expanded) group.active + group.inactive else group.active
            items(shown, key = { it.channel.id }, contentType = { "channel" }) { row ->
                ChannelListItem(row, touch, Modifier.animateItem(), onNavigate)
            }
            if (group.inactive.isNotEmpty() && index !in expanded) {
                item(key = "inactive$index", contentType = "more") {
                    Text(
                        pluralStringResource(R.plurals.inactive_channels, group.inactive.size, group.inactive.size),
                        Modifier.fillMaxWidth().clickable { expanded = expanded + index }.padding(
                            start = 50.dp,
                            top = 12.dp,
                            bottom = 12.dp,
                        ),
                        color = ZulixTheme.colors.icon,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelListItem(row: ChannelRow, touch: ChannelTouch, modifier: Modifier, onNavigate: (Screen) -> Unit) = Column(
    modifier.background(ZulixTheme.colors.row)
        .channelClickable(row.channel.id, onNavigate, touch, generalChatOnly = row.channel.isGeneralChatOnly),
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelIcon(row.channel, size = 20.dp)
        Text(
            row.channel.name,
            Modifier.weight(1f).padding(start = 14.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
            color = ZulixTheme.colors.rowTitle(row.channel.isMuted),
            fontWeight = if (row.unread > 0 && !row.channel.isMuted) FontWeight.SemiBold else FontWeight.Normal,
        )
        if (row.hasMention) MentionMarker(onlyMuted = row.mentionsOnlyMuted)
        // The web app's mark for a muted channel in the Inbox.
        if (row.channel.isMuted) {
            AppIcon(
                R.drawable.ic_mute,
                Modifier.padding(horizontal = 4.dp),
                16.dp,
                ZulixTheme.colors.visibilityMarker,
                stringResource(R.string.muted),
            )
        }
        UnreadCount(row.unread, if (row.channel.isMuted) ZulixTheme.colors.mutedBadge else ZulixTheme.colors.listBadge)
    }
}

// endregion
