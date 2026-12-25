package dev.ondt.zulix.data

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the app is on screen, for any thread. The library makes this flow when it's first read, in a way that
 * crashes when two threads do that at once. So everything reads it from here, where it's made only once.
 */
object AppLifecycle {
    val state: StateFlow<Lifecycle.State> = ProcessLifecycleOwner.get().lifecycle.currentStateFlow

    /** Makes the flow. Call it on the main thread, the only one that changes the state, before anything reads it. */
    fun create() = Unit
}
