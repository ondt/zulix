package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.BUILDING_NANOS
import dev.ondt.zulix.ui.BuiltAhead
import dev.ondt.zulix.ui.LocalPage
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Stillness
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ChannelBarTitle
import dev.ondt.zulix.ui.components.ConnectionBannerHost
import dev.ondt.zulix.ui.components.FirstShown
import dev.ondt.zulix.ui.components.LocalFirstShown
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.WithCheckingLine
import dev.ondt.zulix.ui.components.barTitle
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.compose.LocalBarsAround
import dev.ondt.zulix.ui.compose.goneBehindBox
import dev.ondt.zulix.ui.compose.overBars
import dev.ondt.zulix.ui.compose.rememberBarsAround
import dev.ondt.zulix.ui.compose.screenAround
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.NextUnread
import dev.ondt.zulix.ui.feed.addToHomeScreenAction
import dev.ondt.zulix.ui.feed.nextUnreadActions
import dev.ondt.zulix.ui.feed.peopleAction
import dev.ondt.zulix.ui.organizations.AboveWayBack
import dev.ondt.zulix.ui.organizations.LocalWayBack
import dev.ondt.zulix.ui.search.searchHereAction
import dev.ondt.zulix.ui.swipesToSide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/**
 * A channel's topics and its feed, two views of one screen, side by side below one top bar. You switch between them
 * with a swipe or with the [ViewSwitch] in the bar. That isn't a step to go back from, so back leaves the channel from
 * either view, and each view keeps its scroll position. A channel with only the general chat has no topics to list, so
 * it shows only the feed.
 *
 * The other view is built, out of sight, a moment after the open one has settled: a swipe or a tap would have to wait for
 * it otherwise. It asks the server nothing until it first shows. Once closed again, it stays, but stopped.
 */
@Composable
fun ChannelScreen(
    channelId: Int,
    feed: Screen.Feed,
    startWithTopics: Boolean,
    generalChatOnly: Boolean,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onReplace: (Screen) -> Unit,
    /** Told which view is open, the topics or the feed. */
    onView: (isTopics: Boolean) -> Unit,
) {
    val bars = rememberBarsAround()
    if (generalChatOnly) {
        AboveSubscribeBanner(channelId, bars, isFeed = { true }, Modifier.screenAround(bars)) { banner ->
            CompositionLocalProvider(LocalBarsAround provides bars) {
                Box(Modifier.overBars(bars).windowInsetsPadding(banner.insets)) { FeedScreen(feed, onBack, onNavigate, onReplace) }
            }
        }
        return
    }
    val pager = rememberPagerState(if (startWithTopics) TOPICS else FEED) { 2 }
    val still = remember { PagerStillness() }
    val switching = remember(pager) { ViewSwitching(pager) }
    val pages = rememberPages(switching, still)
    var hasBoth by remember(pager) { mutableStateOf(false) }
    val tellView by rememberUpdatedState(onView)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { tellView(it == TOPICS) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pager, lifecycle) {
        // Not before the channel has opened and shows something.
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        delay(BUILD_AFTER)
        still.await()
        hasBoth = true
    }
    LaunchedEffect(switching) { switching.watch() }
    pages.forEach { page ->
        LaunchedEffect(page) { page.watch() }
        page.button.Remember()
    }
    Scaffold(
        Modifier.screenAround(bars),
        topBar = {
            WithCheckingLine(Modifier.goneBehindBox(bars)) { ChannelBar(channelId, switching, pages, onBack, onNavigate) }
        },
    ) { padding ->
        // The views keep clear of the other edges themselves.
        val top = PaddingValues(top = padding.calculateTopPadding())
        AboveSubscribeBanner(channelId, bars, isFeed = { pager.currentPage == FEED }) { banner ->
            // It stays in place while the views change.
            val systemBar = WindowInsets.navigationBars.asPaddingValues()
            val isBehind = systemBar.bottomBehind(systemBar.behindGestureBar()) > 0.dp
            val density = LocalDensity.current
            ConnectionBannerHost(
                Modifier.fillMaxSize().overBars(bars),
                bottom = {
                    when {
                        banner.isUp -> with(density) { banner.taken.toDp() }
                        isBehind -> 0.dp
                        else -> systemBar.calculateBottomPadding()
                    }
                },
                behind = { if (isBehind && !banner.isUp) systemBar.calculateBottomPadding() else 0.dp },
            ) {
                HorizontalPager(
                    pager,
                    Modifier.fillMaxSize().drawButtons(switching, pages.map { it.button }),
                    beyondViewportPageCount = if (hasBoth) 1 else 0,
                    // The page to write on is the whole screen, with nothing beside it. And a change in place is over in a moment.
                    userScrollEnabled = !bars.isCovered && !switching.isFading && pages[pager.currentPage].selectionBar.value == null,
                    // There's nothing beside the two.
                    overscrollEffect = null,
                ) { index ->
                    val page = pages[index]
                    val owner = rememberLifecycleOwner(page.lifecycle)
                    CompositionLocalProvider(
                        LocalLifecycleOwner provides owner,
                        LocalBarsAround provides bars,
                        LocalFirstShown provides page.firstShown,
                        LocalPage provides page,
                    ) {
                        // The pager itself goes up to the top, as it cuts off what's outside it.
                        val side = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
                        val view = with(page.button) { with(switching) { Modifier.changing(index, side) }.view() }
                        Box(view.padding(top).consumeWindowInsets(top).windowInsetsPadding(banner.insets).nestedScroll(still)) {
                            if (index == TOPICS) {
                                val bar = WindowInsets.navigationBars.asPaddingValues()
                                AboveWayBack(below = { if (banner.isUp) 0.dp else bar.calculateBottomPadding() }) {
                                    // The note is above the navigation bar already.
                                    val free = if (LocalWayBack.current == null) Modifier else Modifier.consumeWindowInsets(bar)
                                    Box(free) { ChannelTopicsScreen(channelId, onNavigate, page) }
                                }
                            } else {
                                FeedScreen(feed, onBack, onNavigate, onReplace, page)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The top bar of both views, drawn once, so that the switch in it stays pressed and focused while it changes them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelBar(
    channelId: Int,
    switching: ViewSwitching,
    pages: List<ChannelPage>,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ChannelBarViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectWithoutUnreads()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val channel = shownChannel(channelId, realm, status).channel
    // From halfway through a swipe, it's the other one.
    val page = pages[switching.pager.currentPage]
    val isTopics = switching.pager.currentPage == TOPICS
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    realm?.let { if (showsInfo && channel != null) ChannelSheet(channelId, it, onNavigate, { showsInfo = false }, views = emptySet()) }
    page.selectionBar.value?.let { bar -> return bar() }
    TopAppBar(
        // The list of topics isn't read one after another.
        modifier = if (isTopics) Modifier else Modifier.swipesToSide(),
        title = {
            val info = stringResource(R.string.channel_info)
            ForBar { ChannelBarTitle(channel, Modifier.barTitle(info, { viewModel.link(channelId) }) { showsInfo = true }, page.filters) }
        },
        navigationIcon = { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
        actions = {
            ForBar { ViewSwitch(switching) }
            var isOpen by remember { mutableStateOf(false) }
            var canPin by remember { mutableStateOf(false) }
            val open = {
                canPin = viewModel.canPin() // each time, as the launcher can be another one by then
                isOpen = true
            }
            Box {
                AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), open)
                val here = Narrow.InChannel(channelId)
                AppMenu(
                    isOpen,
                    { isOpen = false },
                    nextUnreadActions(here, isOpen, onNavigate, if (isTopics) NextUnread.TOPIC else NextUnread.CHANNEL) + listOfNotNull(
                        searchHereAction(here) { onNavigate(Screen.Search(here)) },
                        page.onView?.let { MenuAction(stringResource(R.string.recent_view), R.drawable.ic_symbol_tune, onClick = it) },
                        MenuAction(
                            stringResource(R.string.mark_all_read),
                            R.drawable.ic_symbol_mark_chat_read,
                            onClick = { page.onMarkAllRead() },
                        ),
                    ).map { it.inGroup(1) } + listOfNotNull(
                        peopleAction(here, onNavigate),
                        channel?.takeIf { canPin }?.let { addToHomeScreenAction { viewModel.addToHomeScreen(it) } },
                        channel?.let { channelInfoAction { showsInfo = true } },
                    ).map { it.inGroup(2) },
                )
            }
        },
    )
}

@HiltViewModel
class ChannelBarViewModel @Inject constructor(shown: ShownLogin, private val homeShortcuts: HomeShortcuts) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    fun link(channelId: Int): String? = realm.value?.let { Narrow.InChannel(channelId).toLink(login.account.realmUrl, it) }

    fun canPin() = homeShortcuts.canAdd()

    fun addToHomeScreen(channel: Channel) {
        viewModelScope.launch { homeShortcuts.add(channel) }
    }
}

internal const val TOPICS = 0
internal const val FEED = 1

/** One of a channel's two views, for the screen that draws it, and what that gives the top bar above both. */
@Stable
class ChannelPage internal constructor(
    private val switching: ViewSwitching,
    private val index: Int,
    private val still: Stillness,
    hasShown: Boolean = false,
) : BuiltAhead {
    internal val button = CornerButton(switching, index)

    /** What the view leaves out or sorts differently, in words, or nothing. */
    var filters: String by mutableStateOf("")

    /** Opens the choice of that, if there is one. */
    var onView: (() -> Unit)? by mutableStateOf(null)

    var onMarkAllRead: () -> Unit by mutableStateOf({})

    /** In place of the top bar while messages of the view are selected. */
    val selectionBar = mutableStateOf<(@Composable () -> Unit)?>(null)

    /** Whether you're really in this view, not only while it peeks in during a swipe or comes in. */
    val isOpen: Boolean get() = switching.pager.settledPage == index && !switching.isFading

    /** Whether any of this view shows: it's open, or a swipe has brought some of it in. */
    override val isShown: Boolean by derivedStateOf {
        val pager = switching.pager
        pager.currentPage == index || pager.currentPageOffsetFraction != 0f || switching.isFading
    }

    /** Whether any of this view has shown since the channel was opened, also before you went on from there and came back. */
    var hasShown by mutableStateOf(hasShown || isShown)
        private set

    /** Whether any of it has shown since it was built. */
    internal val firstShown = FirstShown().apply { if (isShown) come() }

    private var isBuilt by mutableStateOf(false)

    /** All of the view that would show is laid out. */
    override fun onBuilt() {
        isBuilt = true
    }

    /** A view that hasn't shown yet is kept current, so that it comes in as if it had only opened then. */
    internal val lifecycle: Lifecycle.State
        get() = when {
            isShown -> Lifecycle.State.RESUMED
            firstShown.hasCome || (hasShown && isBuilt) -> Lifecycle.State.CREATED
            else -> Lifecycle.State.STARTED
        }

    internal suspend fun watch() {
        untilShown()
        firstShown.come()
        hasShown = true
    }

    /** Building goes on only while nothing moves, or it would take the time of frames you see. */
    override suspend fun untilFree(): Long {
        still.await()
        return BUILDING_NANOS
    }

    /** For something to tell you that would go unseen in a closed view. */
    suspend fun untilShown() {
        snapshotFlow { isShown }.first { it }
    }
}

/** Which of the views have shown is kept while you're elsewhere, like where they were scrolled to. */
@Composable
private fun rememberPages(switching: ViewSwitching, still: Stillness): List<ChannelPage> {
    val saver = remember(switching, still) {
        listSaver<List<ChannelPage>, Boolean>(
            save = { pages -> pages.map { it.hasShown } },
            restore = { shown -> shown.mapIndexed { index, hasShown -> ChannelPage(switching, index, still, hasShown) } },
        )
    }
    return rememberSaveable(switching, still, saver = saver) { List(2) { ChannelPage(switching, it, still) } }
}

/**
 * Something in a view that scrolls sideways itself, such as a wide code block, keeps what's left of a swipe at its
 * end. Otherwise that would go on into the other view.
 */
private class PagerStillness : Stillness() {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = Offset(available.x, 0f)
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}

/** From when the channel has opened until its other view is built. */
private val BUILD_AFTER = 300.milliseconds
