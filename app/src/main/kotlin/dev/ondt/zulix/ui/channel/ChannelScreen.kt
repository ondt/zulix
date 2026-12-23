package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.feed.FeedScreen
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A channel's topics and its feed, two views of one screen, side by side. You switch between them with a swipe or
 * with the floating [ViewSwitch]. That isn't a step to go back from, so back leaves the channel from either view, and
 * each view keeps its scroll position. The other view isn't there at all until a swipe or a tap brings it in. Once
 * you've been in both, the closed one stays, hidden and stopped: building it again would hold up every swipe. A
 * channel with only the general chat has no topics to list, so it shows only the feed.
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
    looks: SwitchLookViewModel = hiltViewModel(),
) {
    if (generalChatOnly) {
        FeedScreen(feed, onBack, onNavigate, onReplace)
        return
    }
    val pager = rememberPagerState(if (startWithTopics) TOPICS else FEED) { 2 }
    val look by looks.look.collectAsStateWithLifecycle()
    val views = remember(pager) { ChannelViews(pager) }
    // Not isScrollInProgress, which is also true for a moment after each fling of a list.
    LaunchedEffect(views) { snapshotFlow { pager.currentPageOffsetFraction != 0f }.collect { if (it) views.isWhole = true } }
    var hasBoth by remember(pager) { mutableStateOf(false) }
    LaunchedEffect(pager) {
        val start = pager.settledPage
        snapshotFlow { pager.currentPage }.first { it != start }
        hasBoth = true
    }
    Box(Modifier.fillMaxSize().background(ZulixTheme.colors.background)) {
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().floatingToolbarVerticalNestedScroll(
                views.isWhole,
                onExpand = views.expand,
                onCollapse = views.collapse,
            ),
            beyondViewportPageCount = if (hasBoth) 1 else 0,
            // There's nothing beside the two.
            overscrollEffect = null,
        ) { index ->
            val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            val page = remember(views, look, isMirrored) { ChannelPage(views, index, look, isMirrored) }
            val owner = rememberLifecycleOwner(if (page.isShown) Lifecycle.State.RESUMED else Lifecycle.State.CREATED)
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(page.placedWhileShown.then(page.still).nestedScroll(KeepSideways)) {
                    if (index == TOPICS) {
                        ChannelTopicsScreen(channelId, onBack, onNavigate, page)
                    } else {
                        FeedScreen(feed, onBack, onNavigate, onReplace, page)
                    }
                }
            }
        }
        val scope = rememberCoroutineScope()
        val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
        ViewSwitch(
            look,
            position = { pager.position },
            selected = pager.targetPage,
            isWhole = views.isWhole,
            onSelect = { index -> scope.launch { pager.animateScrollToPage(index, animationSpec = motion) } },
        )
    }
}

private const val TOPICS = 0
private const val FEED = 1

/** 0 at the topics, 1 at the feed, and between them during a swipe. */
private val PagerState.position get() = (currentPage + currentPageOffsetFraction).coerceIn(0f, 1f)

/** What a channel's two views share: where the swipe between them is, and whether the [ViewSwitch] is all there. */
@Stable
internal class ChannelViews(val pager: PagerState) {
    var isWhole by mutableStateOf(true)
    val expand = { isWhole = true }
    val collapse = { isWhole = false }
}

/**
 * One of a channel's two views, for the screen that draws it. The screen itself stands still during a swipe, and so
 * does its top bar. What's below the bar moves.
 */
@Stable
class ChannelPage internal constructor(
    private val views: ChannelViews,
    private val index: Int,
    private val look: SwitchLook,
    isMirrored: Boolean,
) {
    /** Whether you're really in this view, not only while it peeks in during a swipe. */
    val isOpen: Boolean get() = views.pager.settledPage == index

    /** Whether any of this view shows: it's open, or a swipe has brought some of it in. */
    internal val isShown: Boolean by derivedStateOf { views.pager.currentPage == index || views.pager.currentPageOffsetFraction != 0f }

    /** For something to tell you that would go unseen in a closed view. */
    suspend fun untilShown() {
        snapshotFlow { isShown }.first { it }
    }

    /** Its top bar stands still, so a closed view would take the taps meant for the open one's. */
    internal val placedWhileShown: Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { if (isShown) placeable.place(0, 0) }
    }

    /** How far the swipe has moved this view, in whole pixels. */
    private val shift: () -> Float = {
        val offset = views.pager.layoutInfo.visiblePagesInfo.find { it.index == index }?.offset ?: 0
        (if (isMirrored) -offset else offset).toFloat()
    }

    /** Undoes the pager's movement. */
    internal val still: Modifier = Modifier.graphicsLayer { translationX = -shift() }

    /** For everything but the top bar. */
    val slide: Modifier = Modifier.graphicsLayer { translationX = shift() }

    /** For the top bar. The feed's lies over the one of the topics, and shows from halfway. */
    val topBar: Modifier = Modifier.graphicsLayer { alpha = if (index == TOPICS || views.pager.position >= 0.5f) 1f else 0f }

    /** The room under the last row, for it to scroll clear of the switch. */
    val room: Dp = FloatingToolbarDefaults.ScreenOffset * 2 + look.height

    /** From the bottom of the screen to the top of the switch: a snackbar goes above that. */
    val switchTop: Dp = FloatingToolbarDefaults.ScreenOffset + look.height

    /** Under a button that's [height] tall, for it to have its middle where the switch has it. */
    fun below(height: Dp): Dp = FloatingToolbarDefaults.ScreenOffset + (look.height - height) / 2

    /** How much of the screen's bottom the switch covers now. */
    val covered: Dp get() = if (views.isWhole || look == SwitchLook.ICONS) switchTop else 0.dp

    /** Brings all of the switch back at the end of the view's list, and when there's no list to scroll any more. */
    @Composable
    internal fun WholeAtEnd(isAtEnd: () -> Boolean) {
        val latest by rememberUpdatedState(isAtEnd)
        LaunchedEffect(views) { snapshotFlow { isOpen && latest() }.collect { if (it) views.isWhole = true } }
        DisposableEffect(views) { onDispose { views.isWhole = true } }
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
