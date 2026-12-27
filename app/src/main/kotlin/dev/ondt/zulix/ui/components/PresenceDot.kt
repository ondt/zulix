package dev.ondt.zulix.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.ui.theme.MutedColors
import dev.ondt.zulix.ui.theme.ZulixColors
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlin.math.sqrt

private val DotSize = 11.dp
internal val PresenceRingWidth = 2.dp

/**
 * Puts a presence dot on the bottom right corner of a picture. [background] is what's behind the picture. As in the web app
 * (zulip.css .deactivated), the picture is half as strong for a deactivated account.
 */
@Composable
fun WithPresence(status: () -> PresenceStatus?, background: Color, picture: @Composable () -> Unit) = Box {
    Box(Modifier.graphicsLayer { alpha = if (status() == PresenceStatus.DEACTIVATED) 0.5f else 1f }) { picture() }
    PresenceDot(status, background, Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp))
}

/** The [picture] of [user] where nobody's presence shows, which only says so if their account is deactivated. */
@Composable
fun WithDeactivation(user: User?, background: Color, picture: @Composable () -> Unit) =
    if (user?.isActive == false) WithPresence({ PresenceStatus.DEACTIVATED }, background, picture) else picture()

/**
 * The web app's presence circles, with a ring around them in the [background] color.
 * [status] is read in here, so a change redraws the dot and not the list it's in.
 * Nothing is drawn while it's null. One that [isAlone], without a picture to find it by, stands out more.
 */
@Composable
fun PresenceDot(
    status: () -> PresenceStatus?,
    background: Color,
    modifier: Modifier = Modifier,
    size: Dp = DotSize,
    isAlone: Boolean = false,
) {
    val current by remember(status) { derivedStateOf(status) }
    val shown = current ?: return
    val colors = ZulixTheme.colors
    val muted = if (isInMutedRow) colors.muted else null
    val description = stringResource(
        when (shown) {
            PresenceStatus.ACTIVE -> R.string.presence_active
            PresenceStatus.IDLE -> R.string.presence_idle
            PresenceStatus.OFFLINE -> R.string.presence_offline
            PresenceStatus.DEACTIVATED -> R.string.presence_deactivated
        },
    )
    // Whole pixels, so the dot's edges are the same on all sides.
    val (dot, ring) = with(LocalDensity.current) { size.roundToPx() to PresenceRingWidth.roundToPx() }
    val whole = with(LocalDensity.current) { (dot + ring * 2).toDp() }
    Canvas(modifier.size(whole).semantics { contentDescription = description }) {
        drawCircle(background)
        drawPresence(shown, colors, muted, background, radius = dot / 2f, isAlone)
    }
}

/** Proportions from the web app's user-circle-*.svg. */
private fun DrawScope.drawPresence(
    status: PresenceStatus,
    colors: ZulixColors,
    muted: MutedColors?,
    background: Color,
    radius: Float,
    isAlone: Boolean,
) {
    fun shown(color: Color) = muted?.inPicture(color) ?: color
    val idle = shown(colors.presenceIdle)
    fun ring(color: Color, width: Float) = drawCircle(color, radius - width / 2, style = Stroke(width))
    when (status) {
        PresenceStatus.ACTIVE -> drawCircle(shown(colors.presenceActive), radius)

        // Fades out to the right, so it looks half full.
        PresenceStatus.IDLE -> drawCircle(
            Brush.horizontalGradient(
                0.05f to idle,
                0.25f to idle,
                1f to background,
                startX = center.x - radius,
                endX = center.x + radius,
            ),
            radius,
        )

        PresenceStatus.OFFLINE -> ring(shown(colors.presenceOffline), radius * if (isAlone) 0.227f else 0.15f)

        PresenceStatus.DEACTIVATED -> {
            val width = radius * 0.227f
            val color = shown(colors.presenceDeactivated)
            ring(color, width)
            val reach = (radius - width / 2) / sqrt(2f)
            drawLine(color, center + Offset(-reach, reach), center + Offset(reach, -reach), width)
        }
    }
}
