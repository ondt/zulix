package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.store.Change
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

/**
 * A scrollable window onto the messages matching [narrow], kept current by events: a
 * [MessageWindow] on what the store has, or a [SearchWindow] on what the server found.
 */
sealed interface FeedWindow {
    val narrow: Narrow
    val state: StateFlow<FeedState>

    /** Returns the job that pages, which may leave a fetch running, shown by [FeedState.isLoadingOlder]. */
    fun loadOlder(): Job

    /**
     * Returns the job that pages, which may leave a fetch running, shown by [FeedState.isLoadingNewer]. Does nothing once the
     * newest message was found, also where no event tells of newer ones: [loadUpdates] asks for those.
     */
    fun loadNewer(): Job

    /**
     * Asks again about the newest messages shown, and for those after them. For a channel you aren't subscribed to,
     * where no event tells what changed.
     */
    fun loadUpdates(): Job

    /** Tries again what failed. */
    fun retry()

    // The rest is called by the session, on its confined dispatcher.

    /** After the session applied [event], which the store applies in op [seq]. */
    fun onEvent(event: Event, seq: Long)

    /** The store moved these messages, by an event of an earlier run's queue or because a fetch said so. */
    fun followMove(moved: Map<Long, Conversation>)

    /** After the store committed [change]. */
    fun onChange(change: Change)

    /** The session has a new event queue, so what this window has is only known up to then. */
    fun restart()

    /** The messages shown, which the store keeps while it prunes others. */
    fun hold(): List<Long>

    /** The cache read messages shown again. */
    fun republish()
}
