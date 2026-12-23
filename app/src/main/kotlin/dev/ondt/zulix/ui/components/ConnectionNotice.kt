package dev.ondt.zulix.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the notice says, or null while there's nothing to say: what shows is current, or nothing shows yet. */
@get:StringRes
private val ConnectionStatus.notice: Int?
    get() = when (this) {
        ConnectionStatus.UPDATING -> R.string.updating
        ConnectionStatus.RECONNECTING -> R.string.reconnecting
        ConnectionStatus.WAITING_FOR_NETWORK -> R.string.waiting_for_network
        ConnectionStatus.CONNECTING, ConnectionStatus.LIVE -> null
    }

/** Whether [ConnectionNotice] shows, but for the moment it takes to go. */
val ConnectionStatus.hasNotice: Boolean get() = notice != null

/**
 * Says that what shows may be out of date, for as long as it may be: while the server is asked
 * what changed, and while it's out of reach. It lies over the screen's content, so nothing moves
 * as it comes and goes; [noticeRoom] lets a list's last row scroll out from behind it. Once
 * there, it stays for [SHORTEST_NOTICE], since a flash would only make you wonder what it said.
 */
@Composable
fun ConnectionNotice(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val wanted = status.notice
    // Kept while it fades out.
    var text by remember { mutableStateOf(wanted ?: R.string.updating) }
    var isShown by remember { mutableStateOf(wanted != null) }
    var since by remember { mutableStateOf<TimeMark>(TimeSource.Monotonic.markNow()) }
    LaunchedEffect(wanted) {
        if (wanted != null) {
            if (!isShown) since = TimeSource.Monotonic.markNow()
            text = wanted
            isShown = true
        } else if (isShown) {
            delay(SHORTEST_NOTICE - since.elapsedNow())
            isShown = false
        }
    }
    AnimatedVisibility(isShown, modifier, enter = fadeIn(), exit = fadeOut()) {
        Surface(
            // One thing to TalkBack. It says by itself when the connection is lost, but not at each start.
            Modifier.semantics(mergeDescendants = true) { if (text != R.string.updating) liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 4.dp,
            border = BorderStroke(1.dp, ZulixTheme.colors.floatingBorder),
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = NoticePadding),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (text == R.string.waiting_for_network) {
                    // Nothing is under way, and it may stay for hours: no spinner to keep the screen drawing.
                    AppIcon(R.drawable.ic_symbol_error, size = 16.dp)
                } else {
                    CircularProgressIndicator(Modifier.size(14.dp).clearAndSetSemantics {}, strokeWidth = 2.dp)
                }
                Text(stringResource(text), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/**
 * The room to leave under a list's last row for the notice, or the button beside it: as high as
 * the notice gets with its text on [NOTICE_LINES] lines, in the font size you chose.
 */
@Composable
fun noticeRoom(): Dp {
    val line = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
    return maxOf(ButtonRoom, line * NOTICE_LINES + NoticePadding * 2 + NoticeMargin * 2)
}

/** [noticeRoom] for a list that has no use for it otherwise: none until the notice first shows, then for good. */
@Composable
fun noticeRoomOnceShown(status: ConnectionStatus): Dp {
    val shown = remember { OnceShown() }
    if (status.notice != null) shown.value = true
    return if (shown.value) noticeRoom() else 0.dp
}

@Stable
private class OnceShown {
    var value by mutableStateOf(false)
}

/** Between the notice and the edges of the screen. */
val NoticeMargin = 12.dp

/** At the end of a notice in the bottom corner, for the floating button in the other. */
val BesideButton = 88.dp

/** The floating button with its margins. */
private val ButtonRoom = 88.dp
private val NoticePadding = 9.dp
private const val NOTICE_LINES = 3
private val SHORTEST_NOTICE = 800.milliseconds
