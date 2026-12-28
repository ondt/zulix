package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Who is subscribed to channels, the counterpart of [PeoplesChannels]: the server is asked about each channel whose subscribers someone
 * looks at, and events keep that right from then on. They don't cover yourself, for whom there's [RealmState.channels]. Everything here
 * runs on [confined].
 */
internal class ChannelsSubscribers(private val api: ZulipApi, private val confined: CoroutineDispatcher) {
    private val _known = MutableStateFlow<Map<Int, Set<Int>>>(emptyMap())
    val known: StateFlow<Map<Int, Set<Int>>> = _known.asStateFlow()

    /** The channels that events have been heard about since the server told. */
    private val current = HashSet<Int>()

    /** What came while the server was asked: its answer may be from before that. */
    private val heard = ArrayList<MutableList<Event.SubscribersChanged>>()
    private var registers = 0

    suspend fun find(channelId: Int) = withContext(confined) {
        if (channelId in current) return@withContext
        val changes = ArrayList<Event.SubscribersChanged>().also(heard::add)
        try {
            do {
                val before = registers
                changes.clear()
                val ids: Set<Int> = api.subscribers(channelId).toHashSet()
                _known.value += channelId to changes.fold(ids) { all, event -> all.after(event, channelId) }
                // With a new event queue meanwhile, the answer may be from before it, and what happened in between is unknown.
            } while (registers != before)
            current += channelId
        } finally {
            heard.removeAll { it === changes }
        }
    }

    fun hear(event: Event.SubscribersChanged) {
        heard.forEach { it += event }
        if (event.channelIds.any { it in _known.value }) {
            _known.value = _known.value.mapValues { (channelId, ids) -> ids.after(event, channelId) }
        }
    }

    /** They were deleted, or you may no longer see them: from then on, no events come about them. */
    fun forget(channelIds: Collection<Int>) {
        current -= channelIds.toSet()
        _known.value -= channelIds.toSet()
    }

    /** There's a new event queue, and what happened before it is unknown. */
    fun onRegister() {
        registers++
        current.clear()
    }

    private fun Set<Int>.after(event: Event.SubscribersChanged, channelId: Int) = when {
        channelId !in event.channelIds -> this
        event.isAdded -> this + event.userIds
        else -> this - event.userIds.toSet()
    }
}
