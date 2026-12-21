package dev.ondt.zulix.ui.content

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.longMessageHeight
import dev.ondt.zulix.ui.theme.ZulixTheme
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
}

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
 * A message's [content], condensed behind "Show more" when it's long, as the web app does
 * (condense.ts condense_and_collapse, message_row.css .message_content.condensed):
 * - Long is taller than 35em of the text, or than 0.65 of the feed's height where that's more. A
 *   message that was unread when it was first shown may be as tall as the feed less 12em, so a
 *   new message isn't cut short while it's being read.
 * - Condensed, it shows its first 8.5em, fading out over the last 60dp into [background], the
 *   opaque color of the row behind it, with "Show more" below. Shown whole, it has "Show less"
 *   below. The choice is kept per message while the feed is open, and not saved, as in the web
 *   app.
 * - "Show more" and "Show less" open and close it over 300ms with Material's emphasized easing,
 *   with the button at the edge of what shows; the fade at the edge goes as it opens and comes
 *   back as it closes. The web app does it at once; with animations off in the system's settings,
 *   so does this.
 * - Only about a feed's height of it moves, the part you can see, so both directions look equally
 *   quick however long it is. "Show more" grows it by the feed's height, then adds the rest below
 *   the screen at the end. "Show less" first drops all but a feed's height above the screen, then
 *   shrinks what's left. Outside a feed nothing holds an edge in place, so there it moves the whole
 *   way.
 * - "Show more" keeps the message's start at its place on the screen: the rest shows downwards,
 *   pushing what's below down (the newest message grows past the bottom of the feed). "Show less"
 *   keeps its end there instead, so "Show more" comes back under your finger and the message's
 *   start moves down to it. Nothing scrolls afterwards. Drag the feed meanwhile and your scroll
 *   wins: the change finishes at once, still from the same edge, so "Show more" adds the rest
 *   below the start where your drag has put it.
 * - Coming back from the image viewer to a picture in the part cut off ([LocalPictureToShow]), it's
 *   whole from its first layout on, as if "Show more" had been tapped. The picture counts as cut
 *   off when its middle is.
 */
@Composable
fun LongMessage(isUnread: Boolean, background: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var isCondensed by rememberSaveable { mutableStateOf(true) }
    val wasUnread = rememberSaveable { isUnread }
    // 0 condensed, 1 whole, and between while it opens or closes.
    val opened = remember { Animatable(if (isCondensed) 0f else 1f) }
    // Whether it's long enough for the button, and whether some of it is cut off now, both from
    // the last measuring.
    val isLong = remember { mutableStateOf(false) }
    val isCut = remember { mutableStateOf(false) }
    // The value of [opened] the last layout measured with, not a state: the hold in the feed reads
    // it to wait for the layout that adds or drops the part outside the screen.
    val measuredAt = remember { floatArrayOf(opened.value) }
    // Set when a drag cut the change short: it shows finished in the very next layout, before
    // [opened] has stopped and snapped there.
    val cutShort = remember { mutableStateOf(false) }
    val fraction = { if (cutShort.value) (if (isCondensed) 0f else 1f) else opened.value }
    val viewport = LocalFeedViewportHeight.current
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val em = with(density) { (LocalTextStyle.current.fontSize.takeIf { it.isSp } ?: 16.sp).toPx() }
    val fade = with(density) { 60.dp.toPx() }
    val inFeed = LocalMessageInFeed.current
    val pictureToShow = LocalPictureToShow.current
    val scope = rememberCoroutineScope()
    Layout({
        Box(
            Modifier
                // It's laid out only as tall as it shows and clipped there, so what's cut off
                // takes no touches meant for what's below, and TalkBack doesn't reach it either.
                .graphicsLayer { clip = isCut.value }
                .drawWithContent {
                    drawContent()
                    if (!isCut.value) return@drawWithContent
                    // The row's own background over the content, so the content fades into exactly
                    // what's behind it: full when condensed, gone when whole.
                    val edge = background.copy(alpha = 1f - fraction().coerceIn(0f, 1f))
                    drawRect(
                        Brush.verticalGradient(
                            0f to background.copy(alpha = 0f),
                            1f to edge,
                            startY = size.height - fade,
                            endY = size.height,
                        ),
                    )
                }
                .layout { measurable, constraints ->
                    val body = measurable.measure(constraints)
                    val feed = viewport?.invoke()?.takeIf { it > 0 } ?: window.containerSize.height
                    val cutoff = if (wasUnread) max(35 * em, feed - 12 * em) else max(35 * em, 0.65f * feed)
                    isLong.value = body.height > cutoff
                    if (body.height <= cutoff) {
                        isCut.value = false
                        return@layout layout(body.width, body.height) { body.place(0, 0) }
                    }
                    // Shown whole, the content's last margin, s, comes before the button
                    // (MessageContentView leaves it to the feed).
                    val condensed = min(body.height, (8.5f * em).roundToInt())
                    val whole = body.height + InterelementSpace.roundToPx()
                    if (isCondensed && pictureToShow?.isPending == true) {
                        val middle = body[PictureMiddle]
                        if (middle != AlignmentLine.Unspecified && middle > condensed) {
                            isCondensed = false
                            cutShort.value = true
                            scope.launch { opened.snapTo(1f) }
                        }
                    }
                    // In a feed, only the part on the screen moves; the rest is beyond its edges,
                    // where the pinned edge keeps it. The button was on the screen when tapped, so
                    // a feed's height past the condensed height reaches past the screen's other
                    // edge in both directions.
                    val span = if (inFeed != null) feed else Int.MAX_VALUE
                    val at = fraction()
                    measuredAt[0] = at
                    val visible = longMessageHeight(condensed, whole, at, span)
                    isCut.value = visible < body.height
                    layout(body.width, visible) { body.place(0, 0) }
                },
        ) {
            content()
        }
        LengthToggle(isCondensed) {
            val condensing = !isCondensed
            isCondensed = condensing
            val target = if (condensing) 0f else 1f
            val isChanging = { opened.isRunning || measuredAt[0] != target }
            cutShort.value = false
            val onScrolled = {
                cutShort.value = true
                scope.launch { opened.snapTo(target) }
                Unit
            }
            if (condensing) inFeed?.keepBottom(isChanging, onScrolled) else inFeed?.keepTop(isChanging, onScrolled)
            // Started here, so it's running from the first frame the hold looks at.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                opened.animateTo(target, tween(LENGTH_MILLIS, easing = EmphasizedEasing))
            }
        }
    }, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val body = measurables[0].measure(loose)
        if (!isLong.value) return@Layout layout(body.width, body.height) { body.place(0, 0) }
        val toggle = measurables[1].measure(loose)
        layout(max(body.width, toggle.width), body.height + toggle.height) {
            body.place(0, 0)
            toggle.place(0, body.height)
        }
    }
}

/**
 * Material's medium 2 duration (MotionTokens.DurationMedium2), for opening and closing alike. It
 * covers about a feed's height of movement, however long the message is.
 */
private const val LENGTH_MILLIS = 300

/** Material's emphasized easing as a cubic Bézier (MotionTokens.EasingEmphasizedCubicBezier). */
private val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * The web app's "Show more" and "Show less" (message_row.css .message_length_toggle): the width of
 * the message, 1.714em tall, 4px rounding, in all small caps of the text's size, in its colors.
 */
@Composable
private fun LengthToggle(isCondensed: Boolean, onClick: () -> Unit) {
    val dark = ZulixTheme.colors.isDark
    val style = LocalTextStyle.current
    val height = with(LocalDensity.current) { (style.fontSize.takeIf { it.isSp } ?: 16.sp).toDp() } * 1.714f
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(Color.hsl(240f, 0.44f, 0.56f, if (dark) 0.15f else 0.08f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (isCondensed) R.string.show_more else R.string.show_less),
            style = style.copy(fontFeatureSettings = "c2sc, smcp", textAlign = TextAlign.Center),
            color = if (dark) Color.hsl(240f, 0.30f, 0.65f) else Color.hsl(240f, 0.52f, 0.53f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
