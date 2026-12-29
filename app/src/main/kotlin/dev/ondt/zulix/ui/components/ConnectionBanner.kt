package dev.ondt.zulix.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.DebugOption
import dev.ondt.zulix.data.LocalDebugOptions
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.compose.rememberKeyboardInsets
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What the banner tells. */
enum class ConnectionTrouble { OFFLINE, UNREACHABLE }

private val ConnectionStatus.trouble
    get() = when (this) {
        ConnectionStatus.WAITING_FOR_NETWORK -> ConnectionTrouble.OFFLINE
        ConnectionStatus.RECONNECTING -> ConnectionTrouble.UNREACHABLE
        ConnectionStatus.CONNECTING, ConnectionStatus.UPDATING, ConnectionStatus.LIVE -> null
    }

/**
 * What the screens show of the connection of a [session]: the line in the top bar while the server is asked what's new, and the
 * banner at the bottom while it's out of reach. There's one for all screens, so that nothing starts over on the way to another.
 * What was shown stays for [SHORTEST], as a flash would only make you wonder what it said.
 */
@Stable
class ConnectionView(val session: ZulipSession) {
    /** Whether the line shows. */
    var isChecking by mutableStateOf(false)
        private set

    /** What the banner says, also while it goes. */
    var trouble by mutableStateOf(session.status.value.trouble)
        private set

    /** Whether the banner is there to stay, and not on its way out. */
    var isUp by mutableStateOf(trouble != null)
        private set

    var isSheetOpen by mutableStateOf(false)

    // Within the bounds, or the spring would swing past the end.
    private val shown = Animatable(if (isUp) 1f else 0f).apply { updateBounds(0f, 1f) }

    /** How much of the banner shows, from 0 to 1. What makes room for it moves along. */
    val part: Float get() = shown.value

    internal suspend fun watch(spec: AnimationSpec<Float>): Unit = coroutineScope {
        launch {
            snapshotFlow { isUp }.collectLatest { isUp ->
                shown.animateTo(if (isUp) 1f else 0f, spec)
                if (!isUp) trouble = null
            }
        }
        var upSince = TimeSource.Monotonic.markNow()
        var checkingSince = upSince
        session.status.collectLatest { status ->
            val now = status.trouble
            if (now != null) {
                isChecking = false
                if (!isUp) upSince = TimeSource.Monotonic.markNow()
                trouble = now
                isUp = true
                return@collectLatest
            }
            val since = TimeSource.Monotonic.markNow()
            if (isUp) {
                delay(SHORTEST - upSince.elapsedNow())
                isUp = false
            }
            if (status == ConnectionStatus.UPDATING) {
                if (isChecking) return@collectLatest
                delay(CHECKING_AFTER - since.elapsedNow())
                checkingSince = TimeSource.Monotonic.markNow()
                isChecking = true
            } else if (isChecking) {
                delay(SHORTEST - checkingSince.elapsedNow())
                isChecking = false
            }
        }
    }

    private companion object {
        val SHORTEST = 800.milliseconds
        val CHECKING_AFTER = 1.seconds
    }
}

/** That of the account on screen. Null in previews. */
val LocalConnection = staticCompositionLocalOf<ConnectionView?> { null }

@Composable
fun rememberConnectionView(session: ZulipSession): ConnectionView {
    val view = remember(session) { ConnectionView(session) }
    // It touches the edge it comes from.
    val spec = SteadyMotion.defaultSpatialSpec<Float>()
    LaunchedEffect(view) { view.watch(spec) }
    return view
}

/** What the banner opens, once for all screens. */
@Composable
fun OpenedConnectionSheet(view: ConnectionView) {
    if (view.isSheetOpen) ConnectionSheet(view.session) { view.isSheetOpen = false }
}

/** Whether [WithCheckingLine] shows its line now: as [ConnectionView] says, or with [DebugOption.EXACT_SYNC] on as the session does. */
@Composable
fun showsCheckingLine(): Boolean {
    val view = LocalConnection.current ?: return false
    return if (DebugOption.EXACT_SYNC in LocalDebugOptions.current) view.session.isSyncing.collectAsState().value else view.isChecking
}

/** A top [bar], at whose bottom edge a line runs while the server is asked what's new. It lies in the bar's own margin. */
@Composable
fun WithCheckingLine(modifier: Modifier = Modifier, bar: @Composable () -> Unit) = Box(modifier) {
    bar()
    if (LocalConnection.current == null) return@Box
    val isShown = showsCheckingLine()
    val place = Modifier.align(Alignment.BottomCenter)
    if (DebugOption.EXACT_SYNC in LocalDebugOptions.current) {
        if (isShown) CheckingLine(place)
    } else {
        FadeVisibility(isShown, place) { CheckingLine() }
    }
}

@Composable
private fun CheckingLine(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.updating)
    WhileAwake { LinearProgressIndicator(modifier.fillMaxWidth().semantics { contentDescription = label }) }
}

/** The banner's height: a line of text with 4 dp around it. The newest message of a conversation has that much room below it anyway. */
@Composable
fun connectionBannerHeight(): Dp = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() } + 8.dp

/** How high the banner is now, to read while something is laid out or drawn. */
@Composable
fun rememberBannerRise(): () -> Dp {
    val view = LocalConnection.current
    val height = connectionBannerHeight()
    return remember(view, height) { { height * (view?.part ?: 0f) } }
}

/** For what floats at the bottom of a screen with the banner: it goes up and down with it. */
@Composable
fun Modifier.aboveConnectionBanner(): Modifier {
    val rise = rememberBannerRise()
    return offset { IntOffset(0, -rise().roundToPx()) }
}

/** What the banner of a [BannerHost] has to know of a tab or page in it. */
@Stable
class BannerPage(
    val isShown: () -> Boolean,
    /** Whether it shows the banner itself, over an open message box. */
    val hasOwn: () -> Boolean = { false },
    /** Whether there's something to press right above the banner. */
    val isTight: () -> Boolean = { false },
    /** From the end of the screen to where the round button begins. */
    val beside: () -> Dp = { BesideButton },
)

/** Holds the one banner for several tabs or pages, which would each move or fade their own as they change. */
@Stable
class BannerHost internal constructor() {
    internal val pages = mutableStateListOf<BannerPage>()

    /** Whether the page that shows has a banner of its own now. */
    val isLeftToPage get() = pages.any { it.isShown() && it.hasOwn() }
}

/** For what's in a [BannerHost], which has no banner of its own then. */
val LocalBannerHost = staticCompositionLocalOf<BannerHost?> { null }

/** Tells the [LocalBannerHost], if there is one, about the page this is on. */
@Composable
fun TellBannerHost(page: BannerPage) {
    val host = LocalBannerHost.current ?: return
    DisposableEffect(host, page) {
        host.pages += page
        onDispose { host.pages -= page }
    }
}

/** One banner over all of [content], [bottom] above its end. It also fills what's [behind] the system's bar there. */
@Composable
fun ConnectionBannerHost(
    modifier: Modifier = Modifier,
    bottom: () -> Dp = { 0.dp },
    behind: () -> Dp = { 0.dp },
    content: @Composable BoxScope.() -> Unit,
) = Box(modifier) {
    val host = remember { BannerHost() }
    CompositionLocalProvider(LocalBannerHost provides host) { content() }
    val isLeftToPage by remember { derivedStateOf { host.isLeftToPage } }
    if (isLeftToPage) return@Box
    ConnectionBannerStrip(
        Modifier.align(Alignment.BottomCenter).layout { measurable, constraints ->
            val banner = measurable.measure(constraints)
            layout(banner.width, banner.height + bottom().roundToPx()) { banner.place(0, 0) }
        },
        behind,
        isTight = { host.pages.any { it.isShown() && it.isTight() } },
        beside = { host.pages.filter { it.isShown() }.maxOfOrNull { it.beside() } ?: 0.dp },
    )
}

/** The banner at the bottom of a screen, unless the screen is in a [BannerHost]. */
@Composable
fun BoxScope.ConnectionBanner(behind: Dp = 0.dp) {
    if (LocalBannerHost.current == null) ConnectionBannerStrip(Modifier.align(Alignment.BottomCenter), { behind })
}

/**
 * Says that the phone is offline or the server unreachable, for as long as it is. It lies over the end of the screen's content,
 * above the keyboard, so nothing moves as it comes and goes but what floats there, by [aboveConnectionBanner]. The area to tap
 * goes on above it, up to 48 dp, but not where a round button is. If there's something else to press right above it, that
 * [isTight], and the area ends below it.
 */
@Composable
internal fun ConnectionBannerStrip(
    modifier: Modifier,
    /** How much of the end the system's bar is over. */
    behind: () -> Dp,
    isTight: () -> Boolean = { false },
    beside: () -> Dp = { 0.dp },
    /** Whether what it's in ends above the keyboard already. */
    isAboveKeyboard: Boolean = false,
) {
    val view = LocalConnection.current ?: return
    val trouble = view.trouble ?: return
    val presses = remember { MutableInteractionSource() }
    val label = stringResource(R.string.note_explain)
    val height = connectionBannerHeight()
    val keyboard = rememberKeyboardInsets()
    val isUnreachable = trouble == ConnectionTrouble.UNREACHABLE
    val color = if (isUnreachable) ZulixTheme.colors.warningContainer else MaterialTheme.colorScheme.surfaceContainerHighest
    val open = { view.isSheetOpen = true }
    Layout(
        {
            Box(Modifier.clickable(presses, indication = null, onClick = open).clearAndSetSemantics {})
            Box(
                // One thing to TalkBack, which says by itself when the connection is lost.
                Modifier.background(color).clickable(presses, ripple(), onClickLabel = label, role = Role.Button, onClick = open)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                Row(
                    Modifier.fillMaxWidth().height(height),
                    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    Alignment.CenterVertically,
                ) {
                    AppIcon(
                        if (isUnreachable) R.drawable.ic_symbol_cloud_alert else R.drawable.ic_symbol_cloud_off,
                        // As large as the text, also where that is larger.
                        size = with(LocalDensity.current) { 16.sp.toDp() },
                        tint = if (isUnreachable) ZulixTheme.colors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(if (isUnreachable) R.string.loading_unreachable else R.string.waiting_for_network),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        (if (isAboveKeyboard) modifier else modifier.windowInsetsPadding(keyboard)).clipToBounds(),
    ) { (area, banner), constraints ->
        val width = constraints.maxWidth
        val all = height.roundToPx() + (behind().roundToPx() - keyboard.getBottom(this)).coerceAtLeast(0)
        val above = if (isTight()) TightReach.roundToPx() else (TapHeight - height).roundToPx().coerceAtLeast(0)
        val shownArea = area.measure(Constraints.fixed((width - beside().roundToPx()).coerceAtLeast(0), above))
        val shownBanner = banner.measure(Constraints.fixed(width, all))
        layout(width, above + all) {
            shownArea.placeRelative(0, 0)
            shownBanner.placeWithLayer(0, above) { translationY = ((1 - view.part) * all).roundToInt().toFloat() }
        }
    }
}

private val TapHeight = 48.dp

/** What a note's card leaves free above the banner. */
val TightReach = 8.dp

/**
 * The padding of a list with the banner over its end, for the last row to scroll out from behind it. The room is there while the
 * banner is, and goes only where that doesn't show, so no row moves.
 */
@Composable
fun PaddingValues.withBannerRoom(list: LazyListState): PaddingValues {
    val view = LocalConnection.current ?: return this
    val height = connectionBannerHeight()
    var hasRoom by remember(list) { mutableStateOf(view.isUp) }
    val room = with(LocalDensity.current) { height.roundToPx() }
    LaunchedEffect(view, list, room) {
        snapshotFlow { view.isUp }.collectLatest { isUp ->
            if (!isUp && hasRoom) snapshotFlow { list.hasBelow(room) }.first { it }
            hasRoom = isUp
        }
    }
    return remember(this, height) { PaddingWithRoom(this) { if (hasRoom) height else 0.dp } }
}

/** Whether the end is at least [room] pixels out of view, or the list is at its top, where less room below changes nothing. */
private fun LazyListState.hasBelow(room: Int): Boolean {
    if (!canScrollBackward) return true
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index < info.totalItemsCount - 1 || last.offset + last.size + info.afterContentPadding - info.viewportEndOffset >= room
}

private class PaddingWithRoom(private val padding: PaddingValues, private val room: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = padding.calculateLeftPadding(layoutDirection)
    override fun calculateTopPadding() = padding.calculateTopPadding()
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = padding.calculateRightPadding(layoutDirection)
    override fun calculateBottomPadding() = padding.calculateBottomPadding() + room()
}
