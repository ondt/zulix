package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.core.session.Presence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest

/**
 * Who is around, for a screen or tab. Collecting it asks the server, so one that's only kept ready doesn't do it until it shows.
 * It keeps what it knew meanwhile.
 */
@Composable
internal fun Flow<Presence?>.collectWhileShown(): State<Presence?> {
    val place = LocalPlace.current
    return remember(this, place) {
        if (place == null) {
            this
        } else {
            channelFlow { snapshotFlow { place.isShown }.collectLatest { if (it) collect(::send) } }
        }
    }.collectAsStateWithLifecycle(null)
}
