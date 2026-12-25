package dev.ondt.zulix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy

/** All but what changes with every message that arrives or is read. */
fun RealmState.withoutUnreads(): RealmState = copy(unreads = Unreads(), recentDirect = persistentHashMapOf())

/** For what has much on it and shows no unread counts, so that it isn't composed again with every message. The counts may be old. */
@Composable
fun StateFlow<RealmState?>.collectWithoutUnreads(): State<RealmState?> {
    val (now, changes) = remember(this) { value to distinctUntilChangedBy { it?.withoutUnreads() } }
    return changes.collectAsStateWithLifecycle(initialValue = now)
}
