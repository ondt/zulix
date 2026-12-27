package dev.ondt.zulix.ui.content

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.longMessageHeight
import dev.ondt.zulix.ui.EdgeFade
import dev.ondt.zulix.ui.LocalEdgeFade
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageFont
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The height of the feed's visible area in pixels, read when a message is measured, or null where
 * there's no feed; then the window's height stands in for it.
 */
val LocalFeedViewportHeight = staticCompositionLocalOf<(() -> Int)?> { null }

/** The message whose content is being drawn, as a row of the feed: see [LocalMessageInFeed]. */
interface MessageInFeed {
    /**
     * Keeps the top of the message at the same place on the screen while it changes size, so it
     * grows and shrinks downwards: while [isChanging], and then until its height has settled. Call
     * it right before the change. If you drag the feed meanwhile, your scroll wins: it lets go at
     * once. It calls [onScrolled] in the frame it lets go, before that frame's layout, and holds
     * the edge where your drag has put it for that one layout, so a change [onScrolled] makes at
     * once still grows or shrinks from that edge.
     */
    fun keepTop(isChanging: () -> Boolean = { false }, onScrolled: () -> Unit = {})

    /** As [keepTop], keeping the bottom of the message in place instead, so it grows and shrinks upwards. */
    fun keepBottom(isChanging: () -> Boolean = { false }, onScrolled: () -> Unit = {})

    /**
     * For a message that shrinks to a line or two: as [keepBottom] if its bottom is on the screen,
     * or as [keepTop] if only its top is. With neither, its bottom goes to the bottom of the feed.
     */
    fun shrinkInView(isChanging: () -> Boolean = { false }, onScrolled: () -> Unit = {})

    /** For a part that comes or goes at once: as [keepTop], or as [keepBottom] if only its bottom is on the screen. */
    fun keepInView()

    /**
     * As [keepTop], but its top goes to the top of the feed meanwhile, right below what covers it,
     * as far along as [progress] is from its value now to 1. A message that will be [growth] pixels
     * taller and still too short for that, with too little below it, goes as far as the feed can.
     * It calls [onArrived] once it's there, unless you dragged the feed.
     */
    fun bringTopUp(growth: Int, progress: () -> Float, isChanging: () -> Boolean, onScrolled: () -> Unit, onArrived: () -> Unit)

    /** For TalkBack to go to the message's row. */
    val rowFocus: RowFocus
}

/** Moves the focus to a message's row, which takes none by itself. */
class RowFocus {
    internal val requester = FocusRequester()

    // Not a state: it's read as the focus is asked for.
    internal var isWanted = false

    fun take() {
        isWanted = true
        requester.requestFocus()
    }
}

/** The row [focus] moves the focus to. Goes right before what makes the row one thing to TalkBack. */
internal fun Modifier.rowFocus(focus: RowFocus?): Modifier =
    if (focus == null) this else focusRequester(focus.requester).focusProperties { canFocus = focus.isWanted }.focusable()

/** The message being drawn, where it's in a feed, or null. */
val LocalMessageInFeed = staticCompositionLocalOf<MessageInFeed?> { null }

/**
 * The picture the image viewer goes back to, in the message being drawn: [spotKey] is its
 * [dev.ondt.zulix.ui.ViewerImage.spotKey]. The message opens as far as needed for it
 * ([LongMessage]), and then [onPlaced] gets its place once, for the feed to scroll it into view,
 * all before the first frame is drawn. In a closed spoiler, the spoiler stands in for it: what's
 * hidden on purpose stays hidden.
 */
class PictureToShow(val spotKey: String, private val onPlaced: (LayoutCoordinates) -> Unit) {
    /** Until it's placed, or [giveUp]. */
    var isPending = true
        private set

    internal fun place(coordinates: LayoutCoordinates) {
        if (!isPending) return
        isPending = false
        onPlaced(coordinates)
    }

    /** It isn't there: no change to the message later on counts as it showing up. */
    fun giveUp() {
        isPending = false
    }
}

/** What [PictureToShow] is about, or null for the other messages. */
val LocalPictureToShow = staticCompositionLocalOf<PictureToShow?> { null }

/** The middle of the picture to show, for [LongMessage] to know its place while measuring. */
private val PictureMiddle = HorizontalAlignmentLine(::min)

/** Marks what [picture] is about; null leaves this as it is. */
internal fun Modifier.pictureToShow(picture: PictureToShow?): Modifier = if (picture == null) {
    this
} else {
    onGloballyPositioned(picture::place).layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height, mapOf(PictureMiddle to placeable.height / 2)) { placeable.place(0, 0) }
    }
}

/**
 * How much of a long message its row in a feed shows. The choice is kept per message while the
 * feed is open ([FeedChanges]), as in the web app.
 */
@Stable
class MessageLength internal constructor(isCondensed: Boolean, internal val wasUnread: Boolean) {
    internal var isCondensed by mutableStateOf(isCondensed)

    /** Whether it's long enough for the button, from the last measuring. */
    internal var isLong by mutableStateOf(false)

    /**
     * Whether it could be long enough on a screen turned the other way, or with larger text, from the
     * last measuring. Not a state: it only decides whether [wasUnread] is worth saving.
     */
    internal var isTall = false

    /** Whether it opens from a tap on "Show more", which brings its top to the top of the feed. */
    internal var isOpenedByTap = false

    /** Whether some of it is behind "Show more" now. */
    val isCutShort get() = isLong && isCondensed

    /** As a tap on "Show more". */
    internal fun showMore() {
        isOpenedByTap = isCondensed
        isCondensed = false
    }

    /** As a tap on "Show more", but its top stays where it is. */
    fun showAll() {
        isCondensed = false
    }
}

/**
 * A message's content opening from a smaller height and closing to it, over 300ms with Material's
 * emphasized easing: for "Show more", "Show less" and collapsing alike.
 */
@Stable
private class Fold(isOpen: Boolean, private val scope: CoroutineScope) {
    /** Where it is, or is going. */
    var isOpen by mutableStateOf(isOpen)
        private set
    private val end get() = if (isOpen) 1f else 0f
    private val opened = Animatable(end)

    // Set when a drag cut the change short: it shows finished in the very next layout, before
    // [opened] has stopped and snapped there.
    private var isFinishedEarly by mutableStateOf(false)

    // The value of [fraction] the last layout measured with, not a state: the hold in the feed
    // reads it to wait for the layout that adds or drops the part outside the screen.
    private var measuredAt = end

    /** How much taller it gets by opening from the height of the last layout that asked for the [height]. */
    var growth = 0
        private set

    /** 0 closed, 1 open, and between on the way. */
    val fraction get() = if (isFinishedEarly) end else opened.value

    /** How much of the background covers the content at the edge where it's cut off. */
    val fade get() = 1f - fraction.coerceIn(0f, 1f)

    /** Whether it's fully closed or open, without following it on the way. */
    val isClosed by derivedStateOf { fraction == 0f }
    val isWhole by derivedStateOf { fraction == 1f }

    /** Whether it's where it was going. */
    val isSettled by derivedStateOf { fraction == end }

    /** For a layout that shows it settled without asking for the [height]. */
    fun onSettled() {
        measuredAt = end
    }

    /** The height to show now. See [longMessageHeight]. */
    fun height(closed: Int, open: Int, span: Int): Int {
        measuredAt = fraction
        return longMessageHeight(closed, open, measuredAt, span).also { growth = open - it }
    }

    /** Opens or closes it at once. */
    fun jump(isOpen: Boolean) {
        this.isOpen = isOpen
        isFinishedEarly = true
        scope.launch { opened.snapTo(end) }
    }

    /**
     * Opens or closes it, starting from the height it has. [hold] keeps an edge in place in the
     * feed meanwhile. With [startsNow], the very next layout already has the first step of it.
     */
    fun move(isOpen: Boolean, startsNow: Boolean = false, hold: (isChanging: () -> Boolean, onScrolled: () -> Unit) -> Unit) {
        val start = fraction
        this.isOpen = isOpen
        isFinishedEarly = false
        hold({ opened.isRunning || measuredAt != end }, { jump(isOpen) })
        // Started here, so it's running from the first frame the hold looks at.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (startsNow) opened.snapTo(start.coerceIn(FIRST_STEP, 1f - FIRST_STEP))
            opened.animateTo(end, tween(LENGTH_MILLIS, easing = EmphasizedEasing))
        }
    }

    private companion object {
        const val FIRST_STEP = 0.001f
    }
}

/**
 * Clips content laid out shorter than it is, while [isCut], and fades it out at the edge.
 *
 * It's laid out only as tall as it shows, so what's cut off takes no touches meant for what's
 * below, and TalkBack doesn't reach it either. The fade is [background], the row's own, over the
 * content, so the content fades into exactly what's behind it: full when closed, gone when open.
 * [edge] tells pictures in it about the fade, to open from it as they look.
 */
private fun Modifier.cutEdge(fold: Fold, background: Color, edge: EdgeFade? = null, isCut: () -> Boolean) = this
    .then(if (edge == null) Modifier else Modifier.onPlaced { edge.coordinates = it })
    .graphicsLayer { clip = isCut() }
    .drawWithContent {
        drawContent()
        if (!isCut()) return@drawWithContent
        val end = background.copy(alpha = fold.fade)
        drawRect(
            Brush.verticalGradient(
                0f to background.copy(alpha = 0f),
                1f to end,
                startY = size.height - FadeHeight.toPx(),
                endY = size.height,
            ),
        )
    }

/**
 * A message's [content], or only a "Show more" bar while it's collapsed, as in the web app
 * (condense.ts update_collapsed_view, message_row.css .message_content.collapsed). Unlike the
 * length of a long message ([LongMessage], which goes inside), this is kept on the server, so
 * [isCollapsed] may change at any time, from another device too.
 *
 * It opens and closes with the motion of "Show more" and "Show less", but opening keeps the
 * message's start in place, as it may come from elsewhere. Closing keeps its end in place. A message closed from its menu may have
 * its end below the screen, though. Then its start stays in place, or if that isn't on the screen
 * either, the bar ends up at the bottom of the feed, so it never closes out of sight.
 *
 * While it's collapsed, its content isn't there at all. A picture the image viewer comes back to
 * ([LocalPictureToShow]) stays hidden, with the bar in its place, as in a closed spoiler.
 */
@Composable
fun CollapsibleMessage(
    isCollapsed: Boolean,
    onExpand: () -> Unit,
    background: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val fold = remember { Fold(isOpen = !isCollapsed, scope) }
    val inFeed = LocalMessageInFeed.current
    if (fold.isOpen == isCollapsed) {
        // Before the layout that follows, so the row still has its old size.
        SideEffect {
            if (fold.isOpen != isCollapsed) return@SideEffect
            if (isCollapsed) {
                fold.move(isOpen = false, startsNow = true) { isChanging, onScrolled -> inFeed?.shrinkInView(isChanging, onScrolled) }
            } else {
                fold.move(isOpen = true) { isChanging, onScrolled -> inFeed?.keepTop(isChanging, onScrolled) }
            }
        }
    }
    // The content goes, or the bar does, so nothing measures the last step.
    if (fold.isSettled) SideEffect { fold.onSettled() }
    val hasBar = isCollapsed || !fold.isWhole
    val bar = lengthToggleHeight()
    val feedHeight = feedHeight()
    val toShow = LocalPictureToShow.current?.takeIf { isCollapsed && it.isPending }
    Column(modifier) {
        if (!isCollapsed || !fold.isClosed) {
            Box(
                Modifier.cutEdge(fold, background) { hasBar }.layout { measurable, constraints ->
                    val body = measurable.measure(constraints)
                    if (!hasBar) return@layout layout(body.width, body.height) { body.place(0, 0) }
                    // The bar covers the end of it on the way, so the height is right at both ends.
                    val span = if (inFeed != null) feedHeight() else Int.MAX_VALUE
                    val shown = fold.height(bar.roundToPx(), body.height, span) - bar.roundToPx()
                    layout(body.width, shown.coerceAtLeast(0)) { body.place(0, 0) }
                },
            ) { content() }
        }
        if (hasBar) LengthToggle(isCondensed = true, Modifier.pictureToShow(toShow), onExpand)
    }
}

/** The height of the feed, or of the window outside one, to read while measuring. */
@Composable
private fun feedHeight(): () -> Int {
    val viewport = LocalFeedViewportHeight.current
    val window = LocalWindowInfo.current
    return { viewport?.invoke()?.takeIf { it > 0 } ?: window.containerSize.height }
}

/**
 * A message's [content], condensed behind "Show more" when it's long, as the web app does
 * (condense.ts condense_and_collapse, message_row.css .message_content.condensed):
 * - Long is taller than 35em of the text, or than 0.65 of the feed's height where that's more. A
 *   message that was unread when it was first shown may be as tall as the feed less 12em, so a
 *   new message isn't cut short while it's being read.
 * - Condensed, it shows its first 8.5em, fading out over the last 60dp into [background], the
 *   opaque color of the row behind it, with "Show more" below. Shown whole, it has "Show less"
 *   below. [length] keeps which.
 * - "Show more" and "Show less" open and close it over 300ms with Material's emphasized easing,
 *   with the button at the edge of what shows; the fade at the edge goes as it opens and comes
 *   back as it closes. The web app does it at once; with animations off in the system's settings,
 *   so does this.
 * - Only about a feed's height of it moves, the part you can see, so both directions look equally
 *   quick however long it is. "Show more" grows it by the feed's height, then adds the rest below
 *   the screen at the end. "Show less" first drops all but a feed's height above the screen, then
 *   shrinks what's left. Outside a feed nothing holds an edge in place, so there it moves the whole
 *   way.
 * - "Show more" brings the message's start to the top of the feed in the same movement, so you can
 *   read on from there: the rest shows downwards, pushing what's below down (the newest message
 *   grows past the bottom of the feed). Opened from its menu, it keeps its start in place. "Show
 *   less" keeps its end in place, so "Show more" comes back under your finger and the message's
 *   start moves down to it. Nothing scrolls afterwards. Drag the feed meanwhile and your scroll
 *   wins: the change finishes at once, still from the same edge, so "Show more" adds the rest
 *   below the start where your drag has put it.
 * - Coming back from the image viewer to a picture in the part cut off ([LocalPictureToShow]), it's
 *   whole from its first layout on, as if "Show more" had been tapped. The picture counts as cut
 *   off when its middle is.
 */
@Composable
fun LongMessage(length: MessageLength, background: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val fold = remember { Fold(isOpen = !length.isCondensed, scope) }
    // Whether some of it is cut off now, from the last measuring.
    val isCut = remember { mutableStateOf(false) }
    val fadeHeight = with(LocalDensity.current) { FadeHeight.toPx() }
    val edge = remember(fold, fadeHeight) { EdgeFade(fadeHeight) { if (isCut.value) fold.fade else 0f } }
    val feedHeight = feedHeight()
    val textSize = em()
    val em = with(LocalDensity.current) { textSize.toPx() }
    val inFeed = LocalMessageInFeed.current
    val pictureToShow = LocalPictureToShow.current
    val lastMargin = with(LocalDensity.current) { InterelementSpace.roundToPx() }
    val context = LocalContext.current
    val isCondensed = length.isCondensed
    if (fold.isOpen == isCondensed) {
        // Before the layout that follows, so the row still has its old size.
        SideEffect {
            if (fold.isOpen != isCondensed) return@SideEffect
            val isTapped = length.isOpenedByTap
            length.isOpenedByTap = false
            fold.move(isOpen = !isCondensed) { isChanging, onScrolled ->
                when {
                    isCondensed -> inFeed?.keepBottom(isChanging, onScrolled)

                    isTapped -> inFeed?.bringTopUp(fold.growth, { fold.fraction }, isChanging, onScrolled) {
                        // The button TalkBack was on is far below by now.
                        val accessibility = context.getSystemService(AccessibilityManager::class.java)
                        if (accessibility.isTouchExplorationEnabled) inFeed.rowFocus.take()
                    }

                    else -> inFeed?.keepTop(isChanging, onScrolled)
                }
            }
        }
    }
    Layout({
        Box(
            Modifier
                .cutEdge(fold, background, edge) { isCut.value }
                .layout { measurable, constraints ->
                    val body = measurable.measure(constraints)
                    val feed = feedHeight()
                    val cutoff = if (length.wasUnread) max(35 * em, feed - 12 * em) else max(35 * em, 0.65f * feed)
                    length.isLong = body.height > cutoff
                    length.isTall = body.height > 35 * em / TALL
                    if (body.height <= cutoff) {
                        isCut.value = false
                        return@layout layout(body.width, body.height) { body.place(0, 0) }
                    }
                    // Shown whole, the content's last margin, s, comes before the button
                    // (MessageContentView leaves it to the feed).
                    val condensed = min(body.height, (8.5f * em).roundToInt())
                    val whole = body.height + lastMargin
                    if (length.isCondensed && pictureToShow?.isPending == true) {
                        val middle = body[PictureMiddle]
                        if (middle != AlignmentLine.Unspecified && middle > condensed) {
                            length.isCondensed = false
                            fold.jump(isOpen = true)
                        }
                    }
                    // In a feed, only the part on the screen moves; the rest is beyond its edges,
                    // where the pinned edge keeps it. The button was on the screen when tapped, so
                    // a feed's height past the condensed height reaches past the screen's other
                    // edge in both directions.
                    val visible = fold.height(condensed, whole, span = if (inFeed != null) feed else Int.MAX_VALUE)
                    isCut.value = visible < body.height
                    layout(body.width, visible) { body.place(0, 0) }
                },
        ) {
            CompositionLocalProvider(LocalEdgeFade provides edge, content = content)
        }
        LengthToggle(isCondensed) {
            if (length.isCondensed) length.showMore() else length.isCondensed = true
        }
    }, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val body = measurables[0].measure(loose)
        if (!length.isLong) return@Layout layout(body.width, body.height) { body.place(0, 0) }
        val toggle = measurables[1].measure(loose)
        layout(max(body.width, toggle.width), body.height + toggle.height) {
            body.place(0, 0)
            toggle.place(0, body.height)
        }
    }
}

/** How much of the end of what shows fades out where it's cut off. */
private val FadeHeight = 60.dp

/** A message this many times shorter than a long one doesn't get long by turning the screen or enlarging the text. */
private const val TALL = 4

/**
 * Material's medium 2 duration (MotionTokens.DurationMedium2), for opening and closing alike. It
 * covers about a feed's height of movement, however long the message is.
 */
private const val LENGTH_MILLIS = 300

/** Material's emphasized easing as a cubic Bézier (MotionTokens.EasingEmphasizedCubicBezier). */
private val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * Roboto has no small caps, so its capitals stand in for them, as tall and as wide as Source Sans 3's: 0.518em
 * of the web app's text, against 0.711em.
 */
private const val SMALL_CAPS_SIZE = 0.777f
private const val SMALL_CAPS_SPACING = 0.075f

@Composable
private fun lengthToggleHeight(): Dp = em() * 1.714f

/**
 * The web app's "Show more" and "Show less" (message_row.css .message_length_toggle): the width of
 * the message, 1.714em tall, 4px rounding, in all small caps of the text's size.
 */
@Composable
private fun LengthToggle(isCondensed: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val style = LocalTextStyle.current
    val hasSmallCaps = style.messageFont.hasSmallCaps
    val text = stringResource(if (isCondensed) R.string.show_more else R.string.show_less)
    val shape = RoundedCornerShape(4.dp)
    val presses = remember { MutableInteractionSource() }
    Box(
        modifier
            .fillMaxWidth()
            .height(lengthToggleHeight())
            .clip(shape)
            .background(ZulixTheme.colors.messageButton)
            .tapArea(onClick, presses)
            .leavesLongPress()
            .clickable(role = Role.Button, interactionSource = presses, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (hasSmallCaps) text else text.uppercase(),
            style = if (hasSmallCaps) {
                style.copy(fontFeatureSettings = "c2sc, smcp", textAlign = TextAlign.Center)
            } else {
                style.copy(
                    fontSize = style.fontSize * SMALL_CAPS_SIZE,
                    letterSpacing = SMALL_CAPS_SPACING.em,
                    textAlign = TextAlign.Center,
                )
            },
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
