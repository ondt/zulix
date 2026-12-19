package dev.ondt.zulix.ui.content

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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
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
import dev.ondt.zulix.ui.theme.ZulixTheme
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
     * Keeps the top of the message where it is on the screen while it changes size, for
     * [durationMillis] or the next few frames, so it grows and shrinks downwards as in the web app.
     * Call it right before the change.
     */
    fun keepTop(durationMillis: Int = 0)

    /** Brings the message back into view once it has changed size, as the web app's recenter_view does. */
    suspend fun recenter()
}

/** The message being drawn, where it's in a feed, or null. */
val LocalMessageInFeed = staticCompositionLocalOf<MessageInFeed?> { null }

/**
 * A message's [content], condensed behind "Show more" when it's long, as the web app does
 * (condense.ts condense_and_collapse, message_row.css .message_content.condensed):
 * - Long is taller than 35em of the text, or than 0.65 of the feed's height where that's more. A
 *   message that was unread when it was first shown may be as tall as the feed less 12em, so a
 *   new message isn't cut short while it's being read.
 * - Condensed, it shows its first 8.5em, fading out over the last 60dp, with "Show more" below.
 *   Shown whole, it has "Show less" below. The choice is kept per message while the feed is open,
 *   and not saved, as in the web app.
 * - Either button keeps the message's top in place, so it grows and shrinks downwards as in the
 *   web app, and then brings the message into view, as the web app selects it and scrolls to it
 *   (condense.ts): after "Show less" one whose top is above the feed comes down to half way, and
 *   after "Show more" one taller than the feed moves its top to the feed's.
 */
@Composable
fun LongMessage(isUnread: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var isCondensed by rememberSaveable { mutableStateOf(true) }
    val wasUnread = rememberSaveable { isUnread }
    // The visible height when condensed, or -1 when it shows whole.
    val shown = remember { mutableIntStateOf(-1) }
    val viewport = LocalFeedViewportHeight.current
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    val em = with(density) { (LocalTextStyle.current.fontSize.takeIf { it.isSp } ?: 16.sp).toPx() }
    val fade = with(density) { 60.dp.toPx() }
    val inFeed = LocalMessageInFeed.current
    val scope = rememberCoroutineScope()
    Layout({
        Box(Modifier
            .graphicsLayer {
                compositingStrategy = if (shown.intValue >= 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithContent {
                val visible = shown.intValue
                if (visible < 0) drawContent()
                else clipRect(bottom = visible.toFloat()) {
                    this@drawWithContent.drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent,
                        startY = visible - fade, endY = visible.toFloat()), blendMode = BlendMode.DstIn)
                }
            }) {
            content()
        }
        LengthToggle(isCondensed) {
            inFeed?.keepTop()
            isCondensed = !isCondensed
            if (inFeed != null) scope.launch { inFeed.recenter() }
        }
    }, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val body = measurables[0].measure(loose)
        val feed = viewport?.invoke()?.takeIf { it > 0 } ?: window.containerSize.height
        val cutoff = if (wasUnread) max(35 * em, feed - 12 * em) else max(35 * em, 0.65f * feed)
        if (body.height <= cutoff) {
            shown.intValue = -1
            return@Layout layout(body.width, body.height) { body.place(0, 0) }
        }
        val toggle = measurables[1].measure(loose)
        // Shown whole, the content's last margin, s, comes before the button (MessageContentView
        // leaves it to the feed).
        val visible = if (isCondensed) min(body.height, (8.5f * em).roundToInt()) else body.height + InterelementSpace.roundToPx()
        shown.intValue = if (isCondensed && visible < body.height) visible else -1
        layout(max(body.width, toggle.width), visible + toggle.height) {
            body.place(0, 0)
            toggle.place(0, visible)
        }
    }
}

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
        Text(stringResource(if (isCondensed) R.string.show_more else R.string.show_less),
            style = style.copy(fontFeatureSettings = "c2sc, smcp", textAlign = TextAlign.Center),
            color = if (dark) Color.hsl(240f, 0.30f, 0.65f) else Color.hsl(240f, 0.52f, 0.53f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
