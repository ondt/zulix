package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Narrow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Something the session is busy with that a screen may be waiting for, such as the first
 * screen after a start, which shows what's under way. Counts are only ever ones that are known:
 * a task whose amount isn't known yet has none.
 */
sealed interface Task {
    /** Tasks with the same key are one task: a newer one takes the older one's place. */
    val key: Any get() = this::class

    /** What [Tasks.since] counts from: another one is another step, even of the same task. */
    val step: Any get() = key

    /**
     * Reading what the last run saved, the first thing at each start. This opens the saved
     * messages, and makes them anew after "Clear cache" or a new version of the app.
     */
    data object OpeningSaved : Task

    /** Asking the server which version it runs: on the first start, and after the saved messages went. */
    data object Connecting : Task

    /**
     * Fetching the account's state with a new event queue, one request, by its [phase]. Without
     * one, between tries. While [Phase.Downloading], [received] bytes have come so far, of
     * [total] where that's known.
     */
    data class LoadingAccount(val phase: Phase? = null, val received: Long = 0, val total: Long? = null) : Task {
        override val step: Any get() = phase ?: key

        enum class Phase {
            /** The request is under way, connecting included, and the server is making the answer. */
            Waiting,

            /** The answer is arriving. */
            Downloading,

            /** It's all here, and being read into the account's state. */
            Reading,
        }
    }

    /**
     * Fetching and applying what changed while the app wasn't running, from the event queues of
     * earlier runs. [changes] is how many events they held, once they're here, and [applied]
     * how many of those the saved messages have taken in so far.
     */
    data class CatchingUp(val changes: Int? = null, val applied: Int = 0) : Task

    /**
     * Fetching the messages that came since the newest saved one, or with [isFirst], the newest
     * messages, since none are saved to go on from. [received] is how many came, once they're
     * here, while they're being saved.
     */
    data class LoadingNewMessages(val isFirst: Boolean, val received: Int? = null) : Task

    /** A feed's first page, which a screen is waiting for because nothing of it was saved. */
    class LoadingFeed(val narrow: Narrow) : Task {
        override val key: Any get() = this
        override fun toString() = "LoadingFeed($narrow)"
    }
}

/** What the session is busy with, in the order the tasks started. Safe to use from any thread. */
class Tasks {
    private val _running = MutableStateFlow<List<Task>>(emptyList())
    val running: StateFlow<List<Task>> = _running.asStateFlow()

    private val began = ConcurrentHashMap<Any, TimeMark>()

    /** When the step that [task] is at began, or null for a feed. */
    fun since(task: Task): TimeMark? = began[task.step]

    private fun note(task: Task) {
        if (task is Task.LoadingFeed) return // each is a key of its own, which would stay here
        if (_running.value.none { it.step == task.step }) began[task.step] = TimeSource.Monotonic.markNow()
    }

    /** Starts [task], or updates the running task with its key, which keeps its place. */
    internal fun show(task: Task) {
        note(task)
        _running.update { list ->
            val index = list.indexOfFirst { it.key == task.key }
            if (index < 0) list + task else list.toMutableList().also { it[index] = task }
        }
    }

    /**
     * Puts [task] in the place of the running task with its key, if there is one and [replaces]
     * it, which is asked atomically: a task that has ended stays ended.
     */
    internal fun update(task: Task, replaces: (Task) -> Boolean = { true }) {
        note(task)
        _running.update { list ->
            val index = list.indexOfFirst { it.key == task.key }
            if (index < 0 || !replaces(list[index])) list else list.toMutableList().also { it[index] = task }
        }
    }

    /** Ends the task with [task]'s key, if it's running. */
    internal fun end(task: Task) = _running.update { list -> list.filter { it.key != task.key } }

    /** Runs [block] as [task], which ends with it however it ends. */
    internal inline fun <T> during(task: Task, block: () -> T): T {
        show(task)
        try {
            return block()
        } finally {
            end(task)
        }
    }
}
