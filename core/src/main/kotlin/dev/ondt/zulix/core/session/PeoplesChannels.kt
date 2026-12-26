package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Which channels people are subscribed to. Register doesn't tell, so the server is asked about each person someone looks at, and
 * events keep that right from then on. Everything here runs on [confined].
 */
internal class PeoplesChannels(private val api: ZulipApi, private val confined: CoroutineDispatcher) {
    private val _known = MutableStateFlow<Map<Int, Set<Int>>>(emptyMap())
    val known: StateFlow<Map<Int, Set<Int>>> = _known.asStateFlow()

    /** Whom events have been heard about since the server told. */
    private val current = HashSet<Int>()

    /** What came while the server was asked: its answer may be from before that. */
    private val heard = ArrayList<MutableList<Event.SubscribersChanged>>()
    private var registers = 0

    suspend fun find(userId: Int) = withContext(confined) {
        if (userId in current) return@withContext
        val changes = ArrayList<Event.SubscribersChanged>().also(heard::add)
        val before = registers
        try {
            val ids = api.channelsOf(userId)
            _known.value += userId to changes.fold(ids) { all, event -> all.after(event, userId) }
            if (registers == before) current += userId
        } finally {
            heard.removeAll { it === changes }
        }
    }

    fun hear(event: Event.SubscribersChanged) {
        heard.forEach { it += event }
        if (event.userIds.any { it in _known.value }) {
            _known.value = _known.value.mapValues { (userId, ids) -> ids.after(event, userId) }
        }
    }

    /** There's a new event queue, and what happened before it is unknown. */
    fun onRegister() {
        registers++
        current.clear()
    }

    private fun Set<Int>.after(event: Event.SubscribersChanged, userId: Int) = when {
        userId !in event.userIds -> this
        event.isAdded -> this + event.channelIds
        else -> this - event.channelIds.toSet()
    }
}
