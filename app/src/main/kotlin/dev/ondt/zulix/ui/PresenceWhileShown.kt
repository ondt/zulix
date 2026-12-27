package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.core.session.Presence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest

/** For where nobody's presence shows. */
internal val NoPresence: StateFlow<Presence?> = MutableStateFlow(null)

/**
 * Who is around, for a screen or tab. One that's only kept ready doesn't collect it. It keeps what it knew,
 * and gets what's known by now just before it shows, so that its first frame has it.
 */
@Composable
internal fun StateFlow<Presence?>.collectWhileShown(): State<Presence?> {
    val place = LocalPlace.current
    val whileShown = remember(this, place) {
        if (place == null) {
            this
        } else {
            channelFlow {
                snapshotFlow { place.isShown to place.isAwake }.collectLatest { (isShown, isAwake) ->
                    if (isShown) {
                        collect(::send)
                    } else if (isAwake) {
                        send(value)
                    }
                }
            }
        }
    }
    val known = remember(this) { value }
    return whileShown.collectAsStateWithLifecycle(known)
}
