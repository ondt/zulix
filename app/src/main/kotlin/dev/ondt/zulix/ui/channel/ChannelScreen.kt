package dev.ondt.zulix.ui.channel

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ChannelBarTitle
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.barTitle
import dev.ondt.zulix.ui.compose.LocalBarsAround
import dev.ondt.zulix.ui.compose.goneBehindBox
import dev.ondt.zulix.ui.compose.overBars
import dev.ondt.zulix.ui.compose.rememberBarsAround
import dev.ondt.zulix.ui.compose.screenAround
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.feed.addToHomeScreenAction
import dev.ondt.zulix.ui.search.searchHereAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * A channel's topics and its feed, two views of one screen, side by side below one top bar. You switch between them
 * with a swipe or with the [ViewSwitch] in the bar. That isn't a step to go back from, so back leaves the channel from
 * either view, and each view keeps its scroll position. The other view isn't there at all until a swipe or a tap brings
 * it in. Once you've been in both, the closed one stays, hidden and stopped: building it again would hold up every
 * swipe. A channel with only the general chat has no topics to list, so it shows only the feed.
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
) {
    if (generalChatOnly) {
        FeedScreen(feed, onBack, onNavigate, onReplace)
        return
    }
    val pager = rememberPagerState(if (startWithTopics) TOPICS else FEED) { 2 }
    val pages = remember(pager) { List(2) { ChannelPage(pager, it) } }
    var hasBoth by remember(pager) { mutableStateOf(false) }
    LaunchedEffect(pager) {
        val start = pager.settledPage
        snapshotFlow { pager.currentPage }.first { it != start }
        hasBoth = true
    }
    val bars = rememberBarsAround()
    Scaffold(
        Modifier.screenAround(bars),
        topBar = { ChannelBar(channelId, pager, pages, onBack, onNavigate, Modifier.goneBehindBox(bars)) },
    ) { padding ->
        // The views keep clear of the other edges themselves.
        val top = PaddingValues(top = padding.calculateTopPadding())
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().overBars(bars),
            beyondViewportPageCount = if (hasBoth) 1 else 0,
            // The page to write on is the whole screen, with nothing beside it.
            userScrollEnabled = !bars.isCovered,
            // There's nothing beside the two.
            overscrollEffect = null,
        ) { index ->
            val page = pages[index]
            val owner = rememberLifecycleOwner(if (page.isShown) Lifecycle.State.RESUMED else Lifecycle.State.CREATED)
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalBarsAround provides bars) {
                // The pager itself goes up to the top, as it cuts off what's outside it.
                Box(Modifier.padding(top).consumeWindowInsets(top).nestedScroll(KeepSideways)) {
                    if (index == TOPICS) {
                        ChannelTopicsScreen(channelId, onNavigate, page)
                    } else {
                        FeedScreen(feed, onBack, onNavigate, onReplace, page)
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
    pager: PagerState,
    pages: List<ChannelPage>,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier,
    viewModel: ChannelBarViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val channel = shownChannel(channelId, realm, status).channel
    // From halfway through a swipe, it's the other one.
    val page = pages[pager.currentPage]
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    realm?.let { if (showsInfo && channel != null) ChannelInfoSheet(channel, it) { showsInfo = false } }
    TopAppBar(
        modifier = modifier,
        title = {
            val info = stringResource(R.string.channel_info)
            ForBar { ChannelBarTitle(channel, Modifier.barTitle(info, { viewModel.link(channelId) }) { showsInfo = true }, page.filters) }
        },
        navigationIcon = { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
        actions = {
            ForBar { ViewSwitch(pager) }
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
                    listOfNotNull(
                        searchHereAction(here) { onNavigate(Screen.Search(here)) },
                        page.onView?.let { MenuAction(stringResource(R.string.recent_view), R.drawable.ic_symbol_tune, onClick = it) },
                        MenuAction(
                            stringResource(R.string.mark_all_read),
                            R.drawable.ic_symbol_mark_chat_read,
                            onClick = { page.onMarkAllRead() },
                        ),
                        channel?.takeIf { canPin }?.let { addToHomeScreenAction { viewModel.addToHomeScreen(it) } },
                        channel?.let { channelInfoAction { showsInfo = true } },
                    ),
                )
            }
        },
    )
}

@HiltViewModel
class ChannelBarViewModel @Inject constructor(
    sessions: SessionManager,
    private val notifications: MessageNotifications,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val login = sessions.requireLogin()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    fun link(channelId: Int): String? = realm.value?.let { Narrow.InChannel(channelId).toLink(login.account.realmUrl, it) }

    fun canPin() = notifications.canPin()

    fun addToHomeScreen(channel: Channel) {
        viewModelScope.launch {
            val isAsked = withContext(Dispatchers.Default) { notifications.requestPin(channel) }
            if (!isAsked) Toast.makeText(context, R.string.add_to_home_screen_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

internal const val TOPICS = 0
internal const val FEED = 1

/** 0 at the topics, 1 at the feed, and between them during a swipe. */
internal val PagerState.position get() = (currentPage + currentPageOffsetFraction).coerceIn(0f, 1f)

/** One of a channel's two views, for the screen that draws it, and what that gives the top bar above both. */
@Stable
class ChannelPage internal constructor(private val pager: PagerState, private val index: Int) {
    /** What the view leaves out or sorts differently, in words, or nothing. */
    var filters: String by mutableStateOf("")

    /** Opens the choice of that, if there is one. */
    var onView: (() -> Unit)? by mutableStateOf(null)

    var onMarkAllRead: () -> Unit by mutableStateOf({})

    /** Whether you're really in this view, not only while it peeks in during a swipe. */
    val isOpen: Boolean get() = pager.settledPage == index

    /** Whether any of this view shows: it's open, or a swipe has brought some of it in. */
    internal val isShown: Boolean by derivedStateOf { pager.currentPage == index || pager.currentPageOffsetFraction != 0f }

    /** For something to tell you that would go unseen in a closed view. */
    suspend fun untilShown() {
        snapshotFlow { isShown }.first { it }
    }
}

/**
 * Something in a view that scrolls sideways itself, such as a wide code block, keeps what's left of a swipe at its
 * end. Otherwise that would go on into the other view.
 */
private object KeepSideways : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = Offset(available.x, 0f)
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}
