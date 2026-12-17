package dev.ondt.zulip.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulip.core.api.Anchor
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.content.messageLink
import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.core.model.Emoji
import dev.ondt.zulip.core.model.EmojiSection
import dev.ondt.zulip.core.model.MarkReadOnScroll
import dev.ondt.zulip.core.model.Message
import dev.ondt.zulip.core.model.Narrow
import dev.ondt.zulip.core.session.ConnectionStatus
import dev.ondt.zulip.core.session.FeedState
import dev.ondt.zulip.core.session.MessageFeed
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.data.DraftStore
import dev.ondt.zulip.data.SessionManager
import dev.ondt.zulip.push.MessageNotifications
import dev.ondt.zulip.push.OpenConversation
import dev.ondt.zulip.ui.Screen
import dev.ondt.zulip.ui.compose.quote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import java.io.IOException

data class FeedUiState(
    val realm: RealmState,
    val feed: FeedState,
    /** Newest first. */
    val items: List<FeedItem>,
    val typing: Set<Int>,
)

sealed interface FeedEffect {
    data class InsertText(val text: String) : FeedEffect
    data class Failed(val error: Throwable) : FeedEffect
}

@HiltViewModel(assistedFactory = FeedViewModel.Factory::class)
class FeedViewModel @AssistedInject constructor(
    @Assisted private val screen: Screen.Feed,
    sessions: SessionManager,
    private val drafts: DraftStore,
    private val openConversation: OpenConversation,
    private val notifications: MessageNotifications,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.Feed): FeedViewModel
    }

    private val account = sessions.requireLogin().account
    private val session = sessions.requireLogin().session
    val narrow: Narrow = screen.narrow
    val conversation: Conversation? = (narrow as? Narrow.InConversation)?.conversation
    val status: StateFlow<ConnectionStatus> = session.status

    private class OpenFeed(val feed: MessageFeed, val scope: CoroutineScope)

    private val openFeed = MutableStateFlow(
        open(screen.messageId?.let(Anchor::At) ?: Anchor.FirstUnread))

    private fun open(anchor: Anchor): OpenFeed {
        val scope = viewModelScope + Job(viewModelScope.coroutineContext[Job])
        return OpenFeed(MessageFeed(session, narrow, anchor, scope), scope)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<FeedUiState?> = combine(
        session.state.filterNotNull(),
        openFeed.flatMapLatest { it.feed.state },
        session.outgoing.map { outgoing -> outgoing.filter { it.conversation == conversation } },
        session.typing.map { typing -> conversation?.let(typing::get).orEmpty() },
    ) { realm, feed, outgoing, typing ->
        FeedUiState(realm, feed, feedItems(
            messages = feed.messages,
            outgoing = if (feed.isLoaded && feed.hasNewest) outgoing else emptyList(),
            showRecipients = conversation == null,
            realm = realm), typing)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _effects = Channel<FeedEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val draft: String get() = conversation?.let(drafts::get).orEmpty()
    fun saveDraft(text: String) { conversation?.let { drafts[it] = text } }

    fun loadOlder() = openFeed.value.feed.loadOlder()
    fun loadNewer() = openFeed.value.feed.loadNewer()
    fun retry() = openFeed.value.feed.retry()

    /** Opens the feed again at its end, when the newest messages aren't loaded. */
    fun jumpToNewest() = openFeed.update { old -> old.scope.cancel(); open(Anchor.Newest) }

    fun setOnScreen(isOnScreen: Boolean) {
        if (isOnScreen) {
            openConversation.current.value = conversation
            conversation?.let(notifications::clear)
        } else {
            openConversation.current.update { if (it == conversation) null else it }
        }
    }

    /** After "mark as unread", looking at the messages must not mark them read again. */
    private var isReadingPaused = false

    /** Respects your "mark messages as read on scroll" setting. */
    fun onSeen(messageIds: List<Long>) {
        if (isReadingPaused) return
        val marks = when (session.state.value?.settings?.markReadOnScroll) {
            MarkReadOnScroll.ALWAYS -> true
            MarkReadOnScroll.CONVERSATIONS_ONLY -> narrow.isConversation
            MarkReadOnScroll.NEVER, null -> false
        }
        if (marks) session.markRead(messageIds)
    }

    fun send(text: String) {
        val to = conversation ?: return
        drafts[to] = ""
        session.send(text, to)
    }

    fun retrySend(localId: String) = session.retrySend(localId)
    fun discard(localId: String) = session.discardOutgoing(localId)

    fun markAllRead() = attempt { session.markAllRead(narrow) }

    fun setStarred(message: Message, starred: Boolean) = attempt { session.setStarred(message.id, starred) }

    fun toggleReaction(message: Message, emoji: Emoji) = attempt { session.toggleReaction(message.id, emoji) }

    suspend fun emojiSections(): List<EmojiSection> = session.emojiSections()

    fun markUnreadFrom(message: Message) = attempt {
        isReadingPaused = true
        val feed = openFeed.value.feed.state.value
        session.markUnread(feed.messages.filter { it.id >= message.id && it.conversation == message.conversation }.map { it.id })
    }

    fun quote(message: Message) = attempt {
        val self = session.state.value?.selfUserId ?: return@attempt
        val source = session.api.messageSource(message.id)
        _effects.send(FeedEffect.InsertText(quote(message, source, link(message, self))))
    }

    fun link(message: Message): String = link(message, account.userId)

    private fun link(message: Message, selfUserId: Int) =
        messageLink(account.realmUrl, message.conversation, message.id, selfUserId)

    private fun attempt(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: IOException) {
                _effects.send(FeedEffect.Failed(e))
            } catch (e: ZulipException) {
                _effects.send(FeedEffect.Failed(e))
            }
        }
    }

    override fun onCleared() = setOnScreen(false)
}
