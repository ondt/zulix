package dev.ondt.zulix.ui.feed

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.LocusIdCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiAttachment
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.api.SkippedChannelsException
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.messageLink
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.MarkReadOnScroll
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.suggestedDays
import dev.ondt.zulix.core.search.toLink
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.FeedState
import dev.ondt.zulix.core.session.FeedWindow
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.MessageMove
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.UnreadPart
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.data.MarkReadStore
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.OpenConversation
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.push.TestNotification
import dev.ondt.zulix.push.TestNotificationNote
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.FirstShown
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.compose.MessageText
import dev.ondt.zulix.ui.compose.RemovedFiles
import dev.ondt.zulix.ui.compose.SendToForms
import dev.ondt.zulix.ui.compose.emojiNames
import dev.ondt.zulix.ui.content.FeedChanges
import dev.ondt.zulix.ui.content.hasViewerMedia
import dev.ondt.zulix.ui.home.mayHaveUnread
import dev.ondt.zulix.ui.reminders.shown
import dev.ondt.zulix.ui.theme.ThemeAnswer
import dev.ondt.zulix.ui.theme.ThemeChoices
import dev.ondt.zulix.ui.widget.WidgetHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds

data class FeedUiState(
    val realm: RealmState,
    val feed: FeedState,
    /** Newest first. */
    val items: List<FeedItem>,
    val typing: Set<Int>,
    /** How often the feed was opened again. Its scroll position goes with it. */
    val opening: Int = 0,
    /** Whether it opened at a day you chose, or the like, and not where it opens by itself. */
    val isElsewhere: Boolean = false,
    /** Why messages stay unread here, once there are any. Null too while Settings hide the note about it. */
    val unreadReason: UnreadReason? = null,
    /** The messages someone is typing an edit of. */
    val beingEdited: Set<Long> = emptySet(),
)

/** Why messages seen in a feed aren't marked read by themselves (unread_ui.ts update_unread_banner). */
enum class UnreadReason {
    /** Settings say never. */
    NEVER,

    /** Settings say only in conversation views. */
    NO_CONVERSATION,

    /** Some of them were just marked unread. */
    PAUSED,

    /** A link led past the first unread message. */
    OLDER_UNREAD,
}

/** What holding the button over the messages does with the unread ones it goes past. */
enum class HoldToNewest {
    /** Marks them read, as tapping through them would. */
    READS,

    /** They count as gone through, but stay unread, as tapping doesn't mark them here either. */
    PASSES,

    /** They stay unread and are still to be gone through. */
    LEAVES,
}

/** The question before [count] messages from [messageId] on are marked unread. The count is null if it's not known to be many. */
data class UnreadToAsk(val messageId: Long, val count: String?)

/** An image the media viewer showed: its message, and its [ViewerMedia.spotKey][dev.ondt.zulix.ui.ViewerMedia.spotKey] there. */
data class ViewedMedia(val messageId: Long, val spotKey: String?)

sealed interface FeedEffect {
    /** Opens the keyboard in the compose box, with [mention] added at the cursor. */
    data class Write(val mention: String) : FeedEffect
    data class Failed(val error: Throwable, val retry: (() -> Unit)? = null) : FeedEffect

    /** The message you just discarded is still a draft. */
    data object KeptAsDraft : FeedEffect

    /** What was written for [conversation] was put away. Null if that wasn't chosen yet. */
    data class SavedAsDraft(val conversation: Conversation?) : FeedEffect

    /** The message [localId] is on its way to [conversation]. */
    data class Sent(val conversation: Conversation, val localId: String) : FeedEffect

    /** There's no quoting where you may not post. */
    data object CannotReply : FeedEffect

    /** Files left [text], which can take a photo back. */
    class FilesRemoved(val text: MessageText, val removed: RemovedFiles) : FeedEffect

    /** The compose box shows a draft chosen to go on with. */
    data object OpenedDraft : FeedEffect
    data class Scheduled(val at: Instant) : FeedEffect
    data class ReminderScheduled(val at: Instant) : FeedEffect

    /** What came of a command for a theme. */
    class ThemeAnswered(val answer: ThemeAnswer) : FeedEffect

    /** The server answered a command that only asks for that, after [milliseconds]. */
    data class Pinged(val milliseconds: Long) : FeedEffect

    /** The note about messages staying unread was turned off. */
    data object UnreadNoteOff : FeedEffect

    /** The launcher couldn't be asked to put a shortcut on the home screen. */
    data object CannotPin : FeedEffect
    data class TestedNotification(val note: TestNotificationNote) : FeedEffect
}

@HiltViewModel(assistedFactory = FeedViewModel.Factory::class)
class FeedViewModel @AssistedInject constructor(
    @Assisted private val screen: Screen.Feed,
    /** Whether the feed is built ahead, out of sight, so that it can come in at once. */
    @Assisted isAhead: Boolean,
    shown: ShownLogin,
    private val openFeeds: OpenFeeds,
    private val openConversation: OpenConversation,
    private val notifications: MessageNotifications,
    val menu: MessageMenu,
    private val composeSettings: ComposeSettings,
    private val sendToForms: SendToForms,
    private val gifs: GifApi,
    private val themes: ThemeChoices,
    private val testNotification: TestNotification,
    private val unreadNote: UnreadNoteSetting,
    private val unseenFailures: UnseenFailures,
    private val markReads: MarkReadStore,
    unfinished: UnfinishedForms,
    saved: SavedStateHandle,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.Feed, isAhead: Boolean): FeedViewModel
    }

    private val login = shown.get()
    private val account = login.account
    private val session = login.session
    private val drafts = login.drafts
    val sentNotes = login.sentNotes
    val reactions = login.reactions

    /** For what's typed in the sheets here. */
    val forms = unfinished.of(account)
    val narrow: Narrow = screen.narrow

    /** For Android: see [MessageNotifications.locusId]. */
    val locus: LocusIdCompat? get() = conversation?.let { MessageNotifications.locusId(account.key, it) }
    val status: StateFlow<ConnectionStatus> = session.status
    val presence: StateFlow<Presence?> = session.presence

    private val shown = FirstShown().apply { if (!isAhead) come() }

    /** Once the feed shows, it asks the server for what it lacks. */
    fun onShown() = shown.come()

    private class OpenFeed(val feed: FeedWindow, val scope: CoroutineScope, val opening: Int, val isElsewhere: Boolean)

    private val openFeed = MutableStateFlow(
        // What a person sent opens at the newest, as in the web app (allow_use_first_unread_when_narrowing).
        open(
            screen.messageId?.let(Anchor::At) ?: if (narrow is Narrow.SentBy || screen.opensAtNewest) Anchor.Newest else Anchor.FirstUnread,
        ),
    )

    private val openedConversation = (narrow as? Narrow.InConversation)?.conversation?.takeIf { !screen.isFound }

    /** Where the whole conversation went, also while the new place still loads. */
    private var wentTo by mutableStateOf<Conversation?>(null)

    /**
     * With the topic's name as its messages have it, since a change of case only keeps you here. Once all of it was moved,
     * it's the new place, so that nothing more is written to the old one. None for what a search found.
     */
    val conversation: Conversation?
        get() {
            val opened = openedConversation ?: return null
            val feed = openFeed.value.feed.state.value
            return wentTo ?: feed.movedTo ?: feed.messages.lastOrNull()?.conversation?.takeIf { it == opened } ?: opened
        }

    /** Also what was begun under the old name, before the conversation was moved. */
    private fun isOwn(other: Conversation) = other == conversation || other == openedConversation

    /** A feed you have as a tab comes from the session already loaded. */
    private fun open(anchor: Anchor.Opening, opening: Int = 0, isElsewhere: Boolean = false): OpenFeed {
        val scope = viewModelScope + Job(viewModelScope.coroutineContext[Job])
        return OpenFeed(session.openFeed(narrow, anchor, scope, if (shown.hasCome) null else shown::await), scope, opening, isElsewhere)
    }

    /** The items last built, whose unchanged ones the next build reuses. Only one build runs at a time. */
    @Volatile
    private var lastItems: List<FeedItem> = emptyList()

    private fun buildState(
        realm: RealmState,
        opened: Pair<OpenFeed, FeedState>,
        outgoing: List<OutgoingMessage>,
        typing: Set<Int>,
        saving: List<MessageEdit>,
        reason: UnreadReason?,
        beingEdited: Set<Long>,
    ): FeedUiState {
        val (open, feed) = opened
        val channelId = narrow.channelId
        val items = feedItems(
            messages = feed.messages.map { message ->
                val edit = saving.find { it.message.id == message.id }
                realm.withSender(edit?.shownIn(message) ?: message)
            },
            outgoing = if (feed.isLoaded &&
                feed.hasNewest
            ) {
                outgoing.filter { isOwn(it.conversation) || realm.showsHere(it.conversation) }
            } else {
                emptyList()
            },
            showRecipients = conversation == null,
            realm = realm,
            saving = saving.mapTo(HashSet()) { it.message.id },
            separate = screen.isFound && narrow.isPartial,
            isOneChannel = channelId != null && !screen.isFound,
            endsSubscribed = feed.hasNewest && realm.channels[channelId]?.isArchived == false,
        )
        lastItems = reuseUnchanged(lastItems, items)
        val showsTyping = realm.settings[AccountSettings.SHOWS_TYPING] != false
        val read = timesRead.value
        if (read != lastTimesRead) hadUnread = false
        lastTimesRead = read
        if (feed.messages.any { !it.isRead }) hadUnread = true
        return FeedUiState(
            realm,
            feed,
            lastItems,
            if (showsTyping) typing else emptySet(),
            open.opening,
            open.isElsewhere,
            reason.takeIf { hadUnread },
            if (showsTyping) beingEdited else emptySet(),
        )
    }

    /** Whether what's written to [to] shows here, however the feed is narrowed. */
    private fun RealmState.showsHere(to: Conversation): Boolean =
        conversation.let { if (it == null) !screen.isFound && showsAllOf(to, narrow) else it == to }

    /**
     * Whether the feed showed anything unread since it was last marked read here. The note about that stays until then,
     * also when all is read elsewhere, so that nothing moves for it. Both only as of the last build, as [lastItems].
     */
    @Volatile
    private var hadUnread = false

    @Volatile
    private var lastTimesRead = 0

    /** Counts how often all of the feed was marked read here. */
    private val timesRead = MutableStateFlow(0)

    /** After "mark as unread", looking at the messages must not mark them read again, until you come back from another screen. */
    private val isReadingPaused = MutableStateFlow(false)

    /**
     * The first unread message of a conversation that a link opened at one of its messages. Until it's reached, what's on
     * screen stays unread, as you'd lose where you left off. Unknown is [Long.MIN_VALUE], and null once nothing is held back
     * (unread_ops.ts, message_view.ts: reading is prevented in a view with "near").
     */
    var firstToReach: Long? by mutableStateOf(
        // From a feed, whose place is kept, you go on reading.
        Long.MIN_VALUE.takeIf { screen.pulses && screen.messageId != null && screen.place == null && openedConversation != null },
    )
        private set

    /** Whether an unread message above the link's has to be reached first. With one below it, what's on screen is read anyway. */
    private fun isHeldBack() = firstToReach.let { it != null && it != Long.MIN_VALUE && it < (screen.messageId ?: 0) }

    /** Whether [firstToReach] is on the screen from the start, as in a short conversation. Null until the messages are laid out. */
    var isFirstInView: Boolean? by mutableStateOf(null)
        private set

    fun onFirstLaidOut(isInView: Boolean) {
        isFirstInView = isInView
    }

    /** The first unread message is on the screen, or was passed by. */
    fun onFirstReached() {
        firstToReach = null
    }

    init {
        if (firstToReach != null) {
            viewModelScope.launch {
                session.state.filterNotNull().map { it.unreads.ids(conversation ?: return@map emptySet()) }.distinctUntilChanged()
                    .takeWhile { firstToReach != null }.collect { firstToReach = it.minOrNull() }
            }
        }
    }

    /** What paused it, if that was asked for outside the messages, such as in the topic's sheet. */
    private var pausedFor: ZulipSession.MadeUnread? = null

    private var isOnScreen = false

    private fun unreadReason(
        chosen: MarkReadOnScroll,
        realm: RealmState?,
        isPaused: Boolean,
        isShown: Boolean,
        isHeld: Boolean,
    ): UnreadReason? {
        if (screen.isFound || !isShown) return null
        val desktop = realm?.settings?.desktopMarkReadOnScroll ?: MarkReadOnScroll.ofDesktop(null)
        val policy = if (chosen == MarkReadOnScroll.SAME_AS_DESKTOP) desktop else chosen
        return when {
            policy == MarkReadOnScroll.NEVER -> UnreadReason.NEVER
            !policy.marksSeen(narrow, desktop) -> UnreadReason.NO_CONVERSATION
            isPaused -> UnreadReason.PAUSED
            isHeld -> UnreadReason.OLDER_UNREAD
            else -> null
        }
    }

    /** Of the feed of all direct messages, in any of them (typing_events.ts get_users_typing_for_narrow). */
    private fun typingHere(typing: Map<Conversation, Set<Int>>): Set<Int> = if (narrow == Narrow.AllDirect) {
        typing.filterKeys { it is Conversation.Direct }.values.flatMapTo(HashSet()) { it }
    } else {
        conversation?.let(typing::get).orEmpty()
    }

    private fun savingOf(edits: List<MessageEdit>) = edits.filter { it.isSaving }

    /** A feed that's loaded already shows from the first frame, without a moment of the spinner. */
    private fun loadedState(): FeedUiState? {
        val realm = session.state.value ?: return null
        val feed = openFeed.value.feed.state.value.takeIf { it.isLoaded } ?: return null
        return buildState(
            realm,
            openFeed.value to feed,
            session.outgoing.value,
            typingHere(session.typing.value),
            savingOf(session.edits.all.value),
            unreadReason(session.markReadOnScroll.value, realm, isReadingPaused.value, unreadNote.isOn.value, isHeldBack()),
            session.beingEdited.value,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<FeedUiState?> = combine(
        session.state.filterNotNull(),
        openFeed.flatMapLatest { open -> open.feed.state.map { open to it } },
        session.outgoing,
        session.typing.map(::typingHere),
        combine(
            session.edits.all.map(::savingOf).distinctUntilChanged(),
            combine(
                session.markReadOnScroll,
                session.state,
                isReadingPaused,
                unreadNote.isOn,
                snapshotFlow(::isHeldBack),
                ::unreadReason,
            ).distinctUntilChanged(),
            timesRead,
            session.beingEdited,
        ) { saving, reason, _, beingEdited -> Triple(saving, reason, beingEdited) },
    ) { realm, opened, outgoing, typing, (saving, reason, beingEdited) ->
        buildState(realm, opened, outgoing, typing, saving, reason, beingEdited)
    }.flowOn(
        Dispatchers.Default,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), loadedState())

    /** The open window's state, whichever window that is, for the media viewer to follow. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val window: StateFlow<FeedState> = openFeed.flatMapLatest { it.feed.state }
        .stateIn(viewModelScope, SharingStarted.Eagerly, openFeed.value.feed.state.value)

    private val _follows = MutableStateFlow<Conversation?>(null)

    /** Where the whole conversation went, once it can show there at once. */
    val follows: StateFlow<Conversation?> = _follows.asStateFlow()

    init {
        openFeeds.add(account.key, screen, this)
        viewModelScope.launch {
            val to = window.mapNotNull { it.movedTo }.first()
            wentTo = to
            session.prepareFeed(Narrow.InConversation(to), viewModelScope)
            _follows.value = to
        }
        // The server's answer to your own move can come before its event.
        viewModelScope.launch {
            session.moves.whole.collect { move -> if (move.from == conversation) wentTo = move.to }
        }
        viewModelScope.launch {
            // Counting the emoji used most reads the store, which first is to open this feed.
            window.first { it.isLoaded || it.error != null }
            reactions.refresh()
        }
    }

    /** What the open window shows now: [window] follows it a moment later. */
    val windowNow: FeedState get() = openFeed.value.feed.state.value

    /** [message] with its sender as they are now. */
    fun withSender(message: Message): Message = session.state.value?.withSender(message) ?: message

    /** Whether the feed hides [message], as it's from someone you muted and you didn't reveal it. */
    fun hides(message: Message): Boolean =
        message.senderId in session.state.value?.mutedUserIds.orEmpty() && !changes.of(message).isRevealed

    /** Counts the times the feed was opened again ([reopenAt]). The state may still be of an earlier one. */
    val openingNow: Int get() = openFeed.value.opening

    /** Waits for the open window, whichever it is by then, to show what [predicate] wants. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun awaitWindow(predicate: (FeedState) -> Boolean): FeedState = openFeed.flatMapLatest { it.feed.state }.first(predicate)

    /**
     * Opens the feed again at [messageId], as a link to it would: a fresh window there, which
     * the store fills where it vouches for the messages and the server elsewhere. Only where you
     * asked to go elsewhere, or under the media viewer, so nothing shown is replaced while you look.
     */
    fun reopenAt(messageId: Long) = openFeed.update { old ->
        old.scope.cancel()
        open(Anchor.At(messageId), old.opening + 1, isElsewhere = true)
    }

    /** The feed's messages with images or videos. */
    val media by lazy { session.mediaMessages(viewModelScope, ::hasViewerMedia) }

    /** A picture of the message is touched, so the media viewer may open there. With null, it was no tap after all. */
    fun onMediaTouched(messageId: Long?) {
        if (messageId == null) return media.cancelPrepare()
        if (session.status.value == ConnectionStatus.LIVE) media.prepare(currentNarrow, messageId)
    }

    /** [narrow], or the place its whole conversation was moved to. */
    val currentNarrow: Narrow get() = wentTo?.let(Narrow::InConversation) ?: narrow

    /** The image the media viewer showed last, for the list to show when it comes back, until the list has its message. */
    @Volatile var focus: ViewedMedia? = null

    /** [focus] for the list of an [opening]: only the newest, as one that's about to be replaced would take it in vain. */
    fun focusIn(opening: Int): ViewedMedia? = focus.takeIf { openingNow == opening }

    /** Whether the media viewer closes onto a newer opening than this one, whose messages would only flash up. */
    fun isPassedOver(opening: Int): Boolean = focus != null && openingNow != opening

    fun takeFocus(): ViewedMedia? = focus.also { focus = null }

    private val _effects = Channel<FeedEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /** What's being written here. */
    val writing = FeedWriting(
        login,
        composeSettings,
        sendToForms,
        forms,
        gifs,
        themes,
        viewModelScope,
        home = { conversation },
        messages = { openFeed.value.feed.state.value.messages },
        isKnownEmpty = { windowNow.isKnownEmpty },
        showsSent = { to -> windowNow.let { it.isLoaded && it.hasNewest } && session.state.value?.showsHere(to) == true },
        edit = { editHere(session.edits.all.value) },
        edited = { editHere(session.edits.all.value)?.takeIf { it.isWritable }?.let(::editText) },
        saved = saved.get<Bundle>(WRITING)?.getString(WRITING),
        ::dialogRequest,
        tell = { _effects.trySend(it) },
    )

    init {
        saved.setSavedStateProvider(WRITING) { Bundle().apply { putString(WRITING, writing.save()) } }
    }

    private fun editHere(edits: List<MessageEdit>) = edits.lastOrNull { isOwn(it.message.conversation) && !it.isSaved }

    /** The edit this conversation's compose box shows, until it's saved or cancelled. Then the one before it, if that's still open. */
    val edit: StateFlow<MessageEdit?> = session.edits.all.map(::editHere)
        .stateIn(viewModelScope, SharingStarted.Eagerly, editHere(session.edits.all.value))

    init {
        viewModelScope.launch { session.edits.all.collect(drafts::keepEdits) }
        // An edit and what's being written share the box. What was open in it belongs to the text that leaves.
        viewModelScope.launch {
            edit.map { it?.id to it?.turn }.distinctUntilChanged().drop(1).collect {
                writing.stopTyping()
                writing.box.state.collapse()
            }
        }
    }

    /** Opens [message] for editing in its conversation's compose box. */
    fun edit(message: Message) {
        // Another one open there stays only if there's something to lose.
        session.edits.all.value
            .filter { it.message.conversation == message.conversation && it.message.id != message.id }
            .filter { !it.isSaving && drafts.isUnchanged(it) }
            .forEach { session.edits.cancel(it.id) }
        drafts.focusOnEdit(message)
        session.edits.start(message)
    }

    fun editText(edit: MessageEdit): MessageText = drafts.editText(edit) { session.emojiNames() }
    fun takeEditFocus(edit: MessageEdit): Boolean = drafts.takeEditFocus(edit)
    fun saveEdit(edit: MessageEdit, text: String) {
        writing.stopTyping()
        session.edits.save(edit.id, text)
    }

    fun cancelEdit(edit: MessageEdit) = session.edits.cancel(edit.id)
    fun retryEdit(edit: MessageEdit) = session.edits.retry(edit.id)

    /** Files that an edit left in no message, to ask whether to delete them. */
    val detachedFiles: StateFlow<List<ApiAttachment>> = session.edits.detached
    val detachedFilesRequest = dialogRequest(R.string.unseen_delete_files)

    fun deleteDetachedFiles() {
        detachedFilesRequest.reset()
        detachedFilesRequest.start(session.edits::deleteDetached)
    }

    fun keepDetachedFiles() {
        detachedFilesRequest.reset()
        session.edits.keepDetached()
    }

    fun loadOlder() = openFeed.value.feed.loadOlder()
    fun loadNewer() = openFeed.value.feed.loadNewer()
    fun loadUpdates() = openFeed.value.feed.loadUpdates()
    fun retry() = openFeed.value.feed.retry()

    /** The feed shows it once the server says so in an event. */
    fun subscribe() {
        val channel = narrow.channelId?.let { session.state.value?.channel(it) } ?: return
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_subscribe)
        request.close()
        request.start { session.api.subscribe(channel.name) }
    }

    /** Whether you unsubscribed from this feed's channel here, and not in another app. */
    fun hasLeftHere() = narrow.channelId != null && session.channelLeftHere == narrow.channelId

    /** Opens the feed again at its end, when the newest messages aren't loaded. */
    fun jumpToNewest() = openFeed.update { old ->
        old.scope.cancel()
        open(Anchor.Newest, old.opening + 1, isElsewhere = true)
    }

    /** The same once the newest messages are loaded, if it's still wanted then. Until then, and if that fails, what shows stays. */
    fun jumpToNewestOnceLoaded(isWanted: () -> Boolean) {
        val old = openFeed.value
        val new = open(Anchor.Newest, old.opening + 1, isElsewhere = true)
        viewModelScope.launch {
            val feed = new.feed.state.first { it.isLoaded || it.error != null }
            if (feed.isLoaded && isWanted() && openFeed.compareAndSet(old, new)) old.scope.cancel() else new.scope.cancel()
        }
    }

    /**
     * For a channel's feed that's built but hasn't shown: opens it again where another message is the first unread one
     * by now, so that it's never at another place than if it opened only as it shows.
     */
    suspend fun followFirstUnread() {
        val channel = narrow as? Narrow.InChannel ?: return
        if (screen.messageId != null || screen.opensAtNewest) return
        session.state.filterNotNull().map { it.firstUnreadIn(channel) to it.oldUnreadsMissing }.distinctUntilChanged()
            .collectLatest { (first, isIncomplete) ->
                // Messages are often read or sent several at a time.
                delay(UNTIL_SETTLED)
                val feed = windowNow
                // Without an unread message in an incomplete list, only the server knows.
                if (!feed.isLoaded || feed.initialAnchor == first || (first == null && isIncomplete)) return@collectLatest
                openFeed.update { old ->
                    old.scope.cancel()
                    open(Anchor.FirstUnread, old.opening + 1)
                }
            }
    }

    fun setOnScreen(isOnScreen: Boolean) {
        this.isOnScreen = isOnScreen
        openConversation.set(this, account.key, conversation.takeIf { isOnScreen })
        if (isOnScreen) conversation?.let { notifications.clear(account, it) }
        writing.setOnScreen(isOnScreen)
    }

    init {
        viewModelScope.launch {
            session.madeUnread.collect { made ->
                when {
                    made.hasFailed -> if (made === pausedFor) resumeReading()

                    // Elsewhere, what's marked shows only once you come back, which would end the pause anyway.
                    isOnScreen && overlaps(made.narrow) && isReadingPaused.compareAndSet(expect = false, update = true) -> pausedFor = made
                }
            }
        }
    }

    /** Messages seen here are marked read again where Settings say so, as when you come back to a feed in the web app (message_view.ts). */
    fun resumeReading() {
        pausedFor = null
        isReadingPaused.value = false
    }

    /** Whether this feed may show messages of [other], a topic or a channel. */
    private fun overlaps(other: Narrow): Boolean = when (val own = conversation) {
        null -> narrow !is Narrow.InChannel || narrow.channelId == other.channelId
        is Conversation.Topic -> other == Narrow.InConversation(own) || other == Narrow.InChannel(own.channelId)
        is Conversation.Direct -> false
    }

    /** Marks them read if Settings' "Automatically mark messages as read" allows it in this feed. */
    fun onSeen(messageIds: List<Long>) {
        if (!isReadingPaused.value) session.markSeen(narrow, messageIds)
    }

    /** What to ask before all of this feed is marked read, where that's many conversations. A channel's is marked at once. */
    val markAllReadQuestion = when (narrow) {
        Narrow.CombinedFeed -> Question.MARK_COMBINED_FEED_READ
        Narrow.AllDirect -> Question.MARK_DIRECT_MESSAGES_READ
        else -> null
    }

    /** What holding the button over the messages does with the unread ones, besides going to the newest message. */
    val hold: StateFlow<HoldToNewest> = combine(session.markReadOnScroll, session.state, isReadingPaused, ::holdOf)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            holdOf(session.markReadOnScroll.value, session.state.value, isReadingPaused.value),
        )

    private fun holdOf(policy: MarkReadOnScroll, realm: RealmState?, isPaused: Boolean) = when {
        isPaused || !session.marksSeen(narrow, policy, realm) -> HoldToNewest.PASSES

        // Of these feeds, there's a question to ask before all of it is marked, or it's a single conversation.
        !screen.isFound && (conversation != null || narrow is Narrow.InChannel || markAllReadQuestion != null) -> HoldToNewest.READS

        else -> HoldToNewest.LEAVES
    }

    /** Whether a hold on that button has the open question, which then also leads to the newest message. */
    private var isHoldAsking = false

    /** Whether the feed is to go to its newest message, and mark all of it read with [readToNewest]. */
    var goesToNewest by mutableStateOf(false)
        private set

    /** Whether a hold on that button asks before it marks this conversation read. */
    var asksToReadConversation by mutableStateOf(false)

    /** Marks all of this feed read and goes to its newest message, after a question. */
    fun askToReadToNewest() {
        isHoldAsking = true
        val conversation = conversation ?: return markAllReadBelow()
        val realm = session.state.value
        // What the button counts may be read already, only not all of it seen.
        val hasUnread = realm != null && (realm.oldUnreadsMissing || realm.unreads.count(conversation) > 0)
        if (hasUnread) asksToReadConversation = true else confirmRead()
    }

    /** All of this feed is to be marked read. */
    fun confirmRead() {
        if (isHoldAsking) goesToNewest = true else markRead()
        isHoldAsking = false
    }

    fun dismissRead() {
        isHoldAsking = false
    }

    fun readToNewest() {
        goesToNewest = false
        markRead()
    }

    /** Whether a message counts as seen only once all of it was on the screen. */
    fun needsWhole() = markReads.needsWhole.value

    /** What sending a message leads to, as far as this feed goes. */
    enum class After {
        /** Its conversation opens. */
        OPENS,

        /** It shows, at the end. */
        SHOWN,

        /** It belongs here, but only older messages are loaded. */
        BELOW,

        /** This feed is about something else. */
        ELSEWHERE,
    }

    /** What to do after a message went [to] somewhere (compose_notifications.ts notify_local_mixes). */
    fun after(to: Conversation): After {
        val realm = session.state.value
        return when {
            to != conversation && realm?.settings?.goesToSentMessage != false -> {
                if (realm != null && STEP_OPENED in realm.onboardingSteps) sentNotes.add(SentNote.Opened(to))
                After.OPENS
            }

            realm?.showsHere(to) != true -> After.ELSEWHERE

            windowNow.hasNewest -> After.SHOWN

            else -> After.BELOW
        }
    }

    /** Why the message [localId] couldn't be sent, or null once it was. */
    suspend fun failure(localId: String): Throwable? =
        session.outgoing.map { all -> all.find { it.localId == localId } }.first { it == null || it.error != null }?.error

    fun unmute(topic: Conversation.Topic) = attempt { writing.unmute(topic) }

    fun retrySend(localId: String) = session.retrySend(localId)

    fun discard(localId: String) {
        if (drafts.drafts.value.keeps(localId)) _effects.trySend(FeedEffect.KeptAsDraft)
        session.discardOutgoing(localId)
    }

    /** After a refusal the icon goes back to what it was. */
    fun setVisibility(topic: Conversation.Topic, visibility: TopicVisibility) = attempt { session.setTopicVisibility(topic, visibility) }

    /** Whether marking all read was asked for and [markAllReadQuestion] waits for a yes. */
    var asksToMarkAllRead by mutableStateOf(false)

    fun markAllRead() = if (markAllReadQuestion != null && mayHaveUnread()) asksToMarkAllRead = true else confirmRead()

    /** What of everything unread was asked to be marked read, from the menu of the combined feed, while that waits for a yes. */
    var partToRead by mutableStateOf<UnreadPart?>(null)

    fun markPartRead(part: UnreadPart) = attempt { session.markEverythingRead(part) }

    /** How many unread messages a channel had when marking all of it read was asked for below its feed, while that waits for a yes. */
    var channelUnreadToRead by mutableStateOf<Int?>(null)

    /** The same from below the messages, where it's easily hit while scrolling. So a channel asks too, as its unread count does in lists. */
    fun markAllReadBelow() {
        val channelId = narrow.channelId.takeIf { conversation == null } ?: return markAllRead()
        val unreads = session.state.value?.unreads?.byConversation.orEmpty()
        val count = unreads.entries.sumOf { (it, ids) -> if ((it as? Conversation.Topic)?.channelId == channelId) ids.size else 0 }
        if (count > 0) channelUnreadToRead = count else confirmRead()
    }

    fun turnOffUnreadNote() {
        unreadNote.set(false)
        _effects.trySend(FeedEffect.UnreadNoteOff)
    }

    /** From then on, messages seen here are marked read again where Settings say so. */
    fun markRead() = attempt {
        session.markAllRead(currentNarrow)
        resumeReading()
        onFirstReached()
        timesRead.update { it + 1 }
    }

    /** Whether the question before every message is unstarred is open. */
    var asksToUnstarAll by mutableStateOf(false)

    fun unstarAll() = attempt { session.unstarAll() }

    private fun mayHaveUnread() = session.state.value?.mayHaveUnread(narrow) == true

    /** Asks to put this conversation or channel on the home screen. Null where the launcher can't, or for another kind of feed. */
    fun homeScreenRequest(): (() -> Unit)? {
        val channelId = (narrow as? Narrow.InChannel)?.channelId
        if ((conversation == null && channelId == null) || !notifications.canPin()) return null
        return {
            viewModelScope.launch(Dispatchers.Default) {
                val realm = session.state.filterNotNull().first()
                val conversation = conversation
                val isAsked = if (conversation != null) {
                    notifications.requestPin(account, conversation, realm)
                } else {
                    channelId?.let(realm::channel)?.let { notifications.requestPin(ShortcutOwner(account.key, realm.realmName), it) } ==
                        true
                }
                if (!isAsked) _effects.send(FeedEffect.CannotPin)
            }
        }
    }

    fun setStarred(message: Message, starred: Boolean) = attempt { session.setStarred(message.id, starred) }

    fun setStarred(messages: List<Message>, starred: Boolean) =
        attempt { session.setStarred(messages.filter { it.isStarred != starred }.map { it.id }, starred) }

    fun setCollapsed(message: Message, collapsed: Boolean) = attempt { session.setCollapsed(message.id, collapsed) }

    fun setLinkPreviewsHidden(message: Message, hidden: Boolean) = attempt { session.setLinkPreviewsHidden(message.id, hidden) }

    fun toggleReaction(message: Message, emoji: Emoji) = attempt { session.toggleReaction(message.id, emoji) }

    /** For polls and to-do lists: a vote, an option, a task and so on, shown at once and taken back if refused. */
    val widgets = WidgetHost(
        session.state,
        session.localSubmessages,
        send = { messageId, event, onFailed ->
            attempt {
                try {
                    session.sendWidgetEvent(messageId, event)
                } catch (e: Exception) {
                    onFailed()
                    throw e
                }
            }
        },
        reply = { to, content -> session.send(content, to) },
    )

    /** What the question before many messages are marked unread is about, while it's open. */
    var unreadToAsk by mutableStateOf<UnreadToAsk?>(null)

    /**
     * Marks the message and all below it in this feed unread, once you agreed if that may be many in several
     * conversations (unread_ops.ts mark_as_unread_from_here).
     */
    fun markUnreadFrom(message: Message) {
        val feed = windowNow
        val count = feed.messages.count { it.id >= message.id && it.isRead }
        if (conversation != null || (feed.hasNewest && count < MANY_UNREAD)) return markUnread(message.id)
        unreadToAsk = UnreadToAsk(
            message.id,
            when {
                feed.hasNewest -> "$count"
                count < FEW_UNREAD -> null
                count < UNREAD_STEP -> "$count+"
                else -> "${count / UNREAD_STEP * UNREAD_STEP}+"
            },
        )
    }

    fun markUnread(from: Long) = attempt {
        val isPause = isReadingPaused.compareAndSet(expect = false, update = true)
        val feed = windowNow
        val loaded = feed.messages.filter { it.id >= from }.map { it.id }
        // Those loaded are what's marked without a connection, too.
        val isAll = feed.hasNewest && loaded.size < UNREAD_BY_ID
        try {
            if (isAll || status.value != ConnectionStatus.LIVE) session.markUnread(loaded) else session.markAllUnread(narrow, from)
        } catch (e: Exception) {
            // Unless some were marked, which reading on would undo.
            val isPartly = e is SkippedChannelsException &&
                feed.messages.any { it.id >= from && (it.conversation as? Conversation.Topic)?.channelId !in e.channelIds }
            if (isPause && !isPartly) resumeReading()
            throw e
        }
    }

    /** Marks only these messages unread. */
    fun markUnread(messages: List<Message>) = attempt {
        val isPause = isReadingPaused.compareAndSet(expect = false, update = true)
        try {
            session.markUnread(messages.map { it.id })
        } catch (e: Exception) {
            // Unless some were marked, which reading on would undo.
            if (isPause && e !is SkippedChannelsException) resumeReading()
            throw e
        }
    }

    /** What to tell of a move of messages, once a feed shows again. */
    val moveNews: StateFlow<MessageMove?> = session.moves.news
    fun take(news: MessageMove): Boolean = session.moves.take(news)

    /** What you changed on the screen in the messages. */
    val changes = FeedChanges(startsWhole = narrow.isForImages)

    // What's open over the feed, kept here so it stays as the screen turns.

    /** The messages selected, in place of taps on them doing what they otherwise do. */
    val selected = SelectedMessages()

    /** The message whose menu is open. */
    var pressed by mutableStateOf<PressedMessage?>(null)

    /** The emoji picker for [message], the step after its menu. */
    fun emojiPicker(message: Message, realm: RealmState): @Composable (dismiss: () -> Unit) -> Unit {
        val picker = reactionPicker(message, realm)
        return { dismiss ->
            EmojiPickerSheet(realm, picker.yours, picker.choices, { toggleReaction(message, it) }, dismiss, startsInField = true)
        }
    }

    private fun reactionPicker(message: Message, realm: RealmState): ReactionPicker {
        val yours = message.reactions.filter { it.userId == realm.selfUserId }.mapTo(HashSet()) { it.emoji }
        return ReactionPicker(yours, EmojiChoices(session, viewModelScope))
    }

    /** Opens the emoji picker for [message] without its menu. */
    fun pickReaction(message: Message) {
        val realm = uiState.value?.realm ?: return
        if (pressed == null) pressed = PressedMessage(message, changes.of(message), reactionPicker(message, realm))
    }

    /** The message, and the reaction held, whose people show. */
    var reactorsOf by mutableStateOf<Pair<Long, Emoji>?>(null)

    /** Where to scroll to, while the sheet that asks is open. */
    var scrollForm by mutableStateOf<ScrollForm?>(null)

    /** Opens the sheet that asks for a day to scroll to, from the day [tapped]. */
    fun askWhereToScroll(tapped: LocalDate) {
        viewModelScope.launch {
            // Closed, the sheet has nothing more to tell: it changes nothing.
            val request = ServerRequest(viewModelScope) {}
            val days = session.savedTimes(narrow, SAMPLE).map(Times::day)
            scrollForm = ScrollForm(suggestedDays(days, setOf(tapped, LocalDate.now())), tapped, request)
        }
    }

    /** Opens the feed at the first message from [day] on, or at its oldest, unless [form] was closed meanwhile. */
    suspend fun scrollTo(day: LocalDate?, form: ScrollForm) {
        val messageId = session.messageSince(narrow, day?.atStartOfDay(ZoneId.systemDefault())?.toInstant()) ?: return
        if (scrollForm === form) reopenAt(messageId)
    }

    /** The open dialog of a message action, or a reminder's sheet. */
    var actionDialog by mutableStateOf<(@Composable (dismiss: () -> Unit) -> Unit)?>(null)

    /** For what a dialog asks of the server. [failure] tells of an error after the dialog or the feed was left. */
    fun dialogRequest(@StringRes failure: Int) = unseenFailures.request(viewModelScope, session, failure)

    /** The user IDs of who has read [message]. */
    fun readReceipts(message: Message) = ServerContent(viewModelScope, status) { session.api.readReceipts(message.id) }

    /** The Markdown [message] was written in. */
    fun source(message: Message) = ServerContent(viewModelScope, status) { session.api.messageSource(message.id) }

    suspend fun delete(message: Message) = session.api.deleteMessage(message.id)

    /** [type] is the key of a [dev.ondt.zulix.core.model.ReportType]. */
    suspend fun report(message: Message, type: String, description: String) = session.api.reportMessage(message.id, type, description)

    /** Has the server remind you of [message], and says so once it will. The mark on the message comes with its event. */
    suspend fun remind(message: Message, at: Instant, note: String) {
        session.api.createReminder(message.id, at, note)
        _effects.send(FeedEffect.ReminderScheduled(at))
    }

    suspend fun deleteReminder(reminder: Reminder) = session.api.deleteReminder(reminder.id)

    /** What a sheet shows of [reminder]. */
    fun shown(reminder: Reminder) = reminder.shown(account, session.state.value?.users.orEmpty(), place = null)

    /** Opens one of the reminders under a message. */
    fun openReminder(reminder: Reminder) {
        val request = dialogRequest(R.string.unseen_delete_reminder)
        val message = openFeed.value.feed.state.value.messages.find { it.id == reminder.messageId }
        val place = message?.conversation?.takeIf { conversation == null }
        actionDialog = { ReminderSheet(reminder, place, request, this, it) }
    }

    /** [message] as the phone keeps it, or null if it doesn't. */
    suspend fun saved(message: Message): StoredMessage? = try {
        session.store.message(message.id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // the saved messages can't be read
    }

    val realmUrl get() = account.realmUrl

    fun link(message: Message): String = messageLink(account.realmUrl, message.conversation, message.id, account.userId)

    /** To what the feed is about. A topic's follows it when it moves. */
    fun link(): String? {
        val realm = session.state.value ?: return null
        val topic = conversation as? Conversation.Topic ?: return narrow.toLink(account.realmUrl, realm)
        val newest = openFeed.value.feed.state.value.messages.lastOrNull()?.id
        return topicLink(account.realmUrl, topic.channelId, realm.channel(topic.channelId)?.name, topic.topic, newest)
    }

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

    override fun onCleared() {
        openFeeds.remove(account.key, screen, this)
        setOnScreen(false)
    }

    /** Runs [action] here, so that it goes on if the screen turns meanwhile. */
    fun run(action: suspend MessageActionScope.() -> Unit, with: MessageActionScope) {
        viewModelScope.launch { action(with) }
    }

    suspend fun showTestNotification(message: Message) {
        testNotification.show(login, message)?.let { _effects.send(FeedEffect.TestedNotification(it)) }
    }
}

/** From how many messages on marking them unread asks first, once all of them are known (unread_ops.ts). */
private const val MANY_UNREAD = 50

/** How many are worth telling where more may follow, and what the number is rounded to. */
private const val FEW_UNREAD = 10
private const val UNREAD_STEP = 25

/** Below this, they're marked unread by ID, which shows at once. */
private const val UNREAD_BY_ID = 200

/** Before a feed that hasn't shown opens again elsewhere. */
private val UNTIL_SETTLED = 500.milliseconds

/** What [FeedWriting.save] gives, in the state Android keeps. */
private const val WRITING = "writing"

/** How many saved messages the suggested days are chosen by: enough to tell the busy days, and quickly read. */
private const val SAMPLE = 300

/** Whether it's a search for images, which would often be in the part of a long message that's cut off. */
private val Narrow.isForImages: Boolean
    get() = this is Narrow.Search && search.terms.any { it is SearchTerm.Has && it.kind == HasKind.IMAGE && !it.isNegated }
