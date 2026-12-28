package dev.ondt.zulix.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.NextTry
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.home.networkDetail
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Why the server is out of reach, when it's tried again, and a way not to wait for that. It stays open once it's reached. */
@Composable
internal fun ConnectionSheet(session: ZulipSession, onDismiss: () -> Unit) {
    val status by session.status.collectAsStateWithLifecycle()
    val error by session.connectionError.collectAsStateWithLifecycle()
    val next = rememberNextTry(session)
    val isDown = status == ConnectionStatus.RECONNECTING || status == ConnectionStatus.WAITING_FOR_NETWORK
    val title = when (status) {
        ConnectionStatus.RECONNECTING -> R.string.loading_unreachable
        ConnectionStatus.WAITING_FOR_NETWORK -> R.string.waiting_for_network
        ConnectionStatus.CONNECTING, ConnectionStatus.UPDATING -> R.string.connection_trying
        ConnectionStatus.LIVE -> R.string.connection_live
    }
    // While there's no network, the error only says the same in other words.
    val reason = error?.takeIf {
        status == ConnectionStatus.RECONNECTING
    }?.let { if (it is IOException) LocalContext.current.networkDetail(it) else errorMessage(it) }
    NoteSheet(
        stringResource(title),
        {
            Text(
                when {
                    !isDown -> stringResource(R.string.connection_live_about)
                    next.isFixed -> stringResource(R.string.connection_limited)
                    reason != null -> reason
                    else -> stringResource(R.string.connection_offline_about)
                },
            )
        },
        onDismiss,
    ) { _, _ ->
        GroupRow(
            stringResource(R.string.connection_try_now),
            icon = R.drawable.ic_symbol_refresh,
            summary = when {
                !isDown -> null
                next.seconds == null -> stringResource(R.string.connection_trying)
                else -> stringResource(R.string.connection_next, next.seconds)
            },
            isEnabled = isDown && next.seconds != null && !next.isFixed,
            onClick = session::tryNow,
        )
    }
}

/** What the sheet says of a [NextTry]: in how many [seconds] it is, or null while one is under way. */
private class ShownTry(val seconds: Int?, val isFixed: Boolean)

/** Counts down by the second. A try that fails at once still shows for [SHORTEST_TRY], so that the text doesn't flicker. */
@Composable
private fun rememberNextTry(session: ZulipSession): ShownTry {
    var seconds by remember { mutableIntStateOf(0) }
    var isFixed by remember { mutableStateOf(false) }
    LaunchedEffect(session) {
        var triedAt = TimeSource.Monotonic.markNow() - SHORTEST_TRY
        session.nextTry.collectLatest { next ->
            if (next == null) {
                if (seconds != 0) triedAt = TimeSource.Monotonic.markNow()
                seconds = 0
                awaitCancellation()
            }
            delay(SHORTEST_TRY - triedAt.elapsedNow())
            isFixed = next.isFixed
            while (true) {
                val left = -next.at.elapsedNow()
                if (left <= 0.seconds) break
                val whole = ((left.inWholeMilliseconds + 999) / 1000).toInt()
                seconds = whole
                delay(left - (whole - 1).seconds)
            }
            // The last second stays until the try starts, which is any moment now.
        }
    }
    return ShownTry(seconds.takeIf { it > 0 }, isFixed)
}

private val SHORTEST_TRY = 600.milliseconds
