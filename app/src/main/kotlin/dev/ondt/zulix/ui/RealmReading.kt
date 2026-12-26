package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy

/** All but what changes with every message that arrives or is read. */
fun RealmState.withoutUnreads(): RealmState = copy(unreads = Unreads(), recentDirect = persistentHashMapOf())

/** For what has much on it and shows no unread counts, so that it isn't composed again with every message. The counts may be old. */
@Composable
fun StateFlow<RealmState?>.collectWithoutUnreads(): State<RealmState?> {
    val (now, changes) = remember(this) { value to distinctUntilChangedBy { it?.withoutUnreads() } }
    return changes.collectAsStateWithLifecycle(initialValue = now)
}

/**
 * For what's around all screens, which shows no channel. Without it, each color you try for one would compose the frame of the app and
 * the screens in it again, which alone takes a good part of a frame's time. The colors may be old, too.
 */
@Composable
fun StateFlow<RealmState?>.collectWithoutUnreadsAndColors(): State<RealmState?> {
    val (now, changes) = remember(this) { value to distinctUntilChanged { old, new -> isSameButForColors(old, new) } }
    return changes.collectAsStateWithLifecycle(initialValue = now)
}

private fun isSameButForColors(old: RealmState?, new: RealmState?): Boolean {
    if (old == null || new == null) return old === new
    return old.withoutUnreads().copy(channels = new.channels) == new.withoutUnreads() && isSameButForColors(old.channels, new.channels)
}

/** Those that nothing happened to are the same objects, so that hundreds of them take no time. */
private fun isSameButForColors(old: Map<Int, Channel>, new: Map<Int, Channel>) = old === new ||
    (old.size == new.size && new.all { (id, channel) -> old[id].let { it === channel || it?.copy(color = channel.color) == channel } })
