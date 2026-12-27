package dev.ondt.zulix.ui.channel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.compose.BarsAround
import dev.ondt.zulix.ui.compose.overBars
import dev.ondt.zulix.ui.feed.UnsubscribedNoteSheet
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** How much of the bottom of a channel's screen the [SubscribeBanner] takes, which its views end above. */
@Stable
class BannerBelow internal constructor(isShown: Boolean) {
    // Within the bounds, or the spring would swing past the end.
    private val shown = Animatable(if (isShown) 1f else 0f).apply { updateBounds(0f, 1f) }

    /** Whether it's there to stay, and not on its way out. */
    private var stays by mutableStateOf(isShown)

    /** Whether there's any of it, also while it goes. */
    internal var isThere by mutableStateOf(isShown)
        private set

    /** Whether the views end above it. It covers the system's bar for them. */
    internal val isUp by derivedStateOf { shown.value > 0f }

    /** Its height with the system's [bar], which its background is behind. */
    private var own by mutableIntStateOf(0)
    var bar by mutableIntStateOf(0)
        private set

    /** What of it shows now, in pixels. */
    internal val visible get() = (own * shown.value).roundToInt()

    /** What's taken of the bottom now, by it or at least by the system's bar, in pixels. */
    val taken get() = maxOf(bar, visible)

    /** The same once nothing moves. */
    val takenAtRest get() = if (stays) maxOf(bar, own) else bar

    /** The part of [taken] above the system's bar. */
    internal val aboveBar get() = taken - bar

    val isMoving get() = shown.isRunning

    /** What the views keep free. Without the banner, they see to the system's bar themselves. */
    internal val insets = object : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getTop(density: Density) = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getBottom(density: Density) = if (isUp) taken else 0
    }

    /** Told right before it begins to come or go, once [takenAtRest] is what it goes to. */
    internal val watchers = mutableListOf<() -> Unit>()

    /** Asks for what's new in the feed, once there is one. */
    internal var onLoadUpdates: () -> Unit by mutableStateOf({})
    internal var isLoadingUpdates by mutableStateOf(false)

    internal fun onMeasured(own: Int, bar: Int) {
        this.own = own
        this.bar = bar
    }

    internal suspend fun follow(isShown: Boolean, spec: AnimationSpec<Float>) {
        if (isShown == stays && shown.value == (if (isShown) 1f else 0f)) return
        if (isShown) {
            isThere = true
            // It's laid out below the screen first.
            snapshotFlow { own }.first { it > 0 }
        }
        stays = isShown
        watchers.toList().forEach { it() }
        shown.animateTo(if (isShown) 1f else 0f, spec)
        if (!isShown) isThere = false
    }
}

/** For the views above it. Null where there can't be one. */
val LocalBannerBelow = staticCompositionLocalOf<BannerBelow?> { null }

/**
 * A channel's views in [content], and below them the banner while you aren't subscribed to it. It's outside of the views, so
 * that it stays in place as they change. [content] is as high as the screen, for a message box that takes all of it, and keeps
 * the banner's insets free itself.
 */
@Composable
internal fun AboveSubscribeBanner(
    channelId: Int,
    bars: BarsAround,
    /** Whether the feed is open, and not the list of topics. */
    isFeed: () -> Boolean,
    modifier: Modifier = Modifier,
    viewModel: ChannelBarViewModel = hiltViewModel(),
    actions: ChannelSheetViewModel = hiltViewModel(),
    content: @Composable (BannerBelow) -> Unit,
) {
    val realm by viewModel.realm.collectWithoutUnreads()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val now = realm
    val shown = shownChannel(channelId, now, status)
    val channel = shown.channel
    val isShown = !shown.isGone && now?.otherChannels?.get(channelId)?.let { !it.isArchived && now.canRead(it) } == true
    // There from the first frame that knows the channel.
    val banner = remember(now != null) { BannerBelow(isShown) }
    val spec = SteadyMotion.defaultSpatialSpec<Float>()
    LaunchedEffect(banner, isShown) { banner.follow(isShown, spec) }
    var explains by rememberSaveable { mutableStateOf(false) }
    val navigationBar = WindowInsets.navigationBars
    Layout(
        listOf(
            { CompositionLocalProvider(LocalBannerBelow provides banner) { content(banner) } },
            { if (banner.isThere) SubscribeBanner({ explains = true }) { channel?.let(actions::subscribe) } },
        ),
        modifier.overBars(bars),
    ) { (views, banners), constraints ->
        // First, as the views need its height.
        val below = banners.fastMap { it.measure(Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)) }
        banner.onMeasured(below.sumOf { it.height }, navigationBar.getBottom(this))
        val above = views.fastMap { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            above.fastForEach { it.place(0, 0) }
            // Behind a message box that takes the whole screen, it can't be pressed, nor found by TalkBack.
            if (!bars.isHidden) below.fastForEach { it.place(0, constraints.maxHeight - banner.visible) }
        }
    }
    if (explains && channel != null) {
        UnsubscribedNoteSheet(
            channel,
            banner.isLoadingUpdates,
            { actions.subscribe(channel) },
            onLoadUpdates = remember { banner.onLoadUpdates.takeIf { isFeed() } },
        ) { explains = false }
    }
}

/** Says that you aren't subscribed to the channel, whose topics or feed end above it. Its background is behind the system's bar too. */
@Composable
private fun SubscribeBanner(onExplain: () -> Unit, onSubscribe: () -> Unit) {
    val label = stringResource(R.string.note_explain)
    Surface(
        Modifier.fillMaxWidth().holdable(label, onExplain, onClickLabel = label, onClick = onExplain),
        color = ZulixTheme.colors.bottomBanner,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // With the 48 dp that a button takes, the same space is on all sides of it.
        val padding = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 12.dp)
        if (isLargeFont()) {
            // Here the button is higher than those 48 dp.
            Column(padding.padding(vertical = 4.dp), Arrangement.spacedBy(12.dp)) {
                Label()
                SubscribeButton(onSubscribe, Modifier.align(Alignment.End))
            }
        } else {
            Row(padding.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Label(Modifier.weight(1f))
                SubscribeButton(onSubscribe)
            }
        }
    }
}

@Composable
private fun Label(modifier: Modifier = Modifier) = Column(modifier) {
    Text(stringResource(R.string.feed_not_subscribed_short), style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(R.string.feed_not_subscribed_effect),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun SubscribeButton(onSubscribe: () -> Unit, modifier: Modifier = Modifier) =
    MainButton(stringResource(R.string.channels_subscribe), onSubscribe, modifier)
