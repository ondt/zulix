package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.MessagesResult
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedState(
    /** Oldest first. */
    val messages: List<Message> = emptyList(),
    val isLoaded: Boolean = false,
    val hasOldest: Boolean = false,
    val hasNewest: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val isLoadingNewer: Boolean = false,
    /** The message to open at, or null for the newest. */
    val initialAnchor: Long? = null,
    /** Set when the whole conversation was renamed or moved, for example by resolving its topic. */
    val movedTo: Conversation? = null,
    val error: Throwable? = null,
)

/**
 * A scrollable window onto the messages matching [narrow], extended by
 * [loadOlder] and [loadNewer] and kept current by the session's events.
 * Lives as long as [scope].
 */
class MessageFeed(
    private val session: ZulipSession,
    val narrow: Narrow,
    private val anchor: Anchor,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(FeedState())
    val state: StateFlow<FeedState> = _state.asStateFlow()

    // Everything below is only touched on session.confined.
    private var ids: List<Long> = emptyList()
    /** Messages that arrived while a fetch was running, which its result may lack. */
    private val arrivedDuringFetch = sortedSetOf<Long>()
    private var fetch: Job? = null

    init {
        scope.launch(session.confined) {
            session.feeds += this@MessageFeed
            try {
                fetchInitial()
                awaitCancellation()
            } finally {
                session.feeds -= this@MessageFeed
            }
        }
    }

    fun retry() {
        scope.launch(session.confined) { if (_state.value.isLoaded) _state.update { it.copy(error = null) } else fetchInitial() }
    }

    fun loadOlder() {
        scope.launch(session.confined) {
            val state = _state.value
            val oldest = ids.firstOrNull() ?: return@launch
            if (!state.isLoaded || state.hasOldest || fetch?.isActive == true) return@launch
            _state.update { it.copy(isLoadingOlder = true, error = null) }
            fetch { self -> session.api.messages(narrow, self, Anchor.At(oldest), PAGE, 0, includeAnchor = false) }
        }
    }

    fun loadNewer() {
        scope.launch(session.confined) {
            val state = _state.value
            val newest = ids.lastOrNull() ?: return@launch
            if (!state.isLoaded || state.hasNewest || fetch?.isActive == true) return@launch
            _state.update { it.copy(isLoadingNewer = true, error = null) }
            fetch { self -> session.api.messages(narrow, self, Anchor.At(newest), 0, PAGE, includeAnchor = false) }
        }
    }

    private fun fetchInitial() {
        fetch?.cancel()
        ids = emptyList()
        _state.update { it.copy(error = null, hasOldest = false, hasNewest = false) }
        fetch(isInitial = true) { self ->
            session.api.messages(narrow, self, anchor, INITIAL_BEFORE, INITIAL_AFTER)
        }
    }

    private fun fetch(isInitial: Boolean = false, request: suspend (selfUserId: Int) -> MessagesResult) {
        fetch = scope.launch(session.confined) {
            try {
                val self = session.state.filterNotNull().first().selfUserId
                arrivedDuringFetch.clear()
                val result = request(self)
                val fetched = result.messages.map { it.toMessage(self) }
                session.addFetched(fetched)
                val hasNewest = result.foundNewest || _state.value.hasNewest
                ids = (ids + fetched.map { it.id } + if (hasNewest) arrivedDuringFetch else emptySet()).distinct().sorted()
                publish {
                    it.copy(
                        isLoaded = true,
                        hasOldest = result.foundOldest || it.hasOldest,
                        hasNewest = hasNewest,
                        isLoadingOlder = false,
                        isLoadingNewer = false,
                        initialAnchor = if (isInitial) openingPosition(fetched) else it.initialAnchor,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e, isLoadingOlder = false, isLoadingNewer = false) }
            }
        }
    }

    private fun openingPosition(messages: List<Message>): Long? = when (anchor) {
        is Anchor.At -> anchor.messageId
        Anchor.FirstUnread -> messages.firstOrNull { !it.isRead }?.id
        Anchor.Newest -> null
    }

    /** The session had to fetch everything again. */
    internal fun restart() {
        _state.value = FeedState()
        fetchInitial()
    }

    /** Called after the session applied [event]. */
    internal fun onEvent(event: Event) {
        when (event) {
            is Event.NewMessage -> {
                val message = session.messages.value[event.message.id] ?: return
                if (session.state.value?.shows(message, narrow) != true) return
                arrivedDuringFetch += message.id
                if (_state.value.isLoaded && _state.value.hasNewest) {
                    ids = (ids + message.id).distinct().sorted()
                    publish()
                }
            }
            is Event.UpdateMessage -> if (event.movedTo() != null) onMoved(event) else publish()
            is Event.DeleteMessages, is Event.UpdateFlags -> publish()
            is Event.Reaction -> if (event.messageId in ids) publish() else onReaction(event.messageId)
            else -> Unit
        }
    }

    /** A first reaction puts one of your messages into that view, at its place in time. */
    private fun onReaction(messageId: Long) {
        val state = _state.value
        val message = session.messages.value[messageId] ?: return
        if (narrow != Narrow.Reactions || !state.isLoaded || session.state.value?.shows(message, narrow) != true) return
        val isInWindow = (state.hasOldest || messageId > (ids.firstOrNull() ?: 0)) &&
            (state.hasNewest || messageId < (ids.lastOrNull() ?: Long.MAX_VALUE))
        if (!isInWindow) return
        ids = (ids + messageId).sorted()
        publish()
    }

    private fun onMoved(event: Event.UpdateMessage) {
        val state = _state.value
        if (!state.isLoaded) return
        val known = session.messages.value
        val inWindow = event.messageIds.filter {
            (state.hasOldest || it >= (ids.firstOrNull() ?: 0)) && (state.hasNewest || it <= (ids.lastOrNull() ?: 0))
        }
        ids = (ids + inWindow.filter { id -> known[id]?.let(narrow::contains) == true }).distinct().sorted()

        val destination = event.movedTo()
        val source = event.channelId?.let { Conversation.Topic(it, event.origTopic.orEmpty()) }
        val conversation = (narrow as? Narrow.InConversation)?.conversation
        publish()
        if (conversation != null && conversation == source && destination != source && ids.isEmpty()) {
            _state.update { it.copy(movedTo = destination) }
        }

        val arrivesHere = when (narrow) {
            is Narrow.InConversation -> conversation == destination
            is Narrow.InChannel -> narrow.channelId == destination?.channelId && event.channelId != narrow.channelId
            else -> false
        }
        if (arrivesHere && inWindow.any { it !in known }) fetchInitial()
    }

    private fun publish(change: (FeedState) -> FeedState = { it }) {
        val known = session.messages.value
        val messages = ids.mapNotNull { known[it] }.filter {
            // Like the web app, keep showing a message you just unstarred until the feed is reopened.
            narrow == Narrow.Starred || narrow == Narrow.Mentions || narrow == Narrow.Reactions || narrow.contains(it)
        }
        ids = messages.map { it.id }
        _state.update { change(it).copy(messages = messages) }
    }

    private companion object {
        const val INITIAL_BEFORE = 50
        const val INITIAL_AFTER = 100
        const val PAGE = 100
    }
}
