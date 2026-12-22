package dev.ondt.zulix.ui.channel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState

/** The channel a screen shows, by [shownChannel]. */
class ShownChannel(
    /** As it is now, or as it last was here if you can't see it any more. Null if it was never known here. */
    val channel: Channel?,
    /** Whether it doesn't exist or you can't see it, for example after you lost access to it with the screen open. */
    val isGone: Boolean,
)

/** The channel [id], which keeps its name and color on a screen that's open when the channel goes. */
@Composable
fun shownChannel(id: Int?, realm: RealmState?, status: ConnectionStatus): ShownChannel {
    // Only written along with what's read, so it needn't be a state.
    val last = remember(id) { arrayOfNulls<Channel>(1) }
    val now = id?.let { realm?.channel(it) }
    if (now != null) last[0] = now
    // A saved state may lack a channel that's new, so one never seen here is only gone if the server says so.
    val isGone = id != null && realm != null && now == null && (last[0] != null || status == ConnectionStatus.LIVE)
    return ShownChannel(last[0], isGone)
}
