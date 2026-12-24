package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.Anchor
import dev.ondt.zulix.core.api.ApiAttachment
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.messageLink
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.model.suggestedDays
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.FeedState
import dev.ondt.zulix.core.session.FeedWindow
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.MessageMove
import dev.ondt.zulix.core.session.OutgoingMessage
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.data.Draft
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.Drafts
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.data.PendingQuote
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.OpenConversation
import dev.ondt.zulix.push.TestNotification
import dev.ondt.zulix.push.TestNotificationNote
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.compose.BoxNotice
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.compose.MessageBoxParts
import dev.ondt.zulix.ui.compose.MessageBoxState
import dev.ondt.zulix.ui.compose.MessageText
import dev.ondt.zulix.ui.compose.QuotedMessage
import dev.ondt.zulix.ui.compose.RemovedFiles
import dev.ondt.zulix.ui.compose.SuggestionData
import dev.ondt.zulix.ui.compose.forward
import dev.ondt.zulix.ui.compose.quote
import dev.ondt.zulix.ui.content.FeedChanges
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

data class FeedUiState(
    val realm: RealmState,
    val feed: FeedState,
    /** Newest first. */
    val items: List<FeedItem>,
    val typing: Set<Int>,
    /** How often the feed was opened again elsewhere. Its scroll position goes with it. */
    val opening: Int = 0,
)

/** An image the image viewer showed: its message, and its [ViewerImage.spotKey][dev.ondt.zulix.ui.ViewerImage.spotKey] there. */
data class ViewedImage(val messageId: Long, val spotKey: String?)

sealed interface FeedEffect {
    /** With [intoDraft], into the message being written, even while an edit shows in its place. */
    data class InsertText(val text: String, val intoDraft: Boolean = false) : FeedEffect

    /** Opens the keyboard in the compose box, with [mention] added at the cursor. */
    data class Write(val mention: String) : FeedEffect
    data class Failed(val error: Throwable, val retry: (() -> Unit)? = null) : FeedEffect

    /** The message you just discarded is still a draft. */
    data object KeptAsDraft : FeedEffect

    /** There's no quoting where you may not post. */
    data object CannotReply : FeedEffect

    /** Files left [text], which can take them back. */
    class FilesRemoved(val text: MessageText, val removed: RemovedFiles) : FeedEffect

    /** The compose box shows a draft chosen to go on with. */
    data object OpenedDraft : FeedEffect
    data class Scheduled(val message: ScheduledMessage) : FeedEffect
    data class ReminderScheduled(val at: Instant) : FeedEffect
    data class TestedNotification(val note: TestNotificationNote) : FeedEffect
}

/** Most quotes are there sooner, and saying so would only flicker. */
private val QUOTING_SHOWN_AFTER = 500.milliseconds

@HiltViewModel(assistedFactory = FeedViewModel.Factory::class)
class FeedViewModel @AssistedInject constructor(
    @Assisted private val screen: Screen.Feed,
    sessions: SessionManager,
    private val openFeeds: OpenFeeds,
    private val drafts: DraftStore,
    private val uploads: FileUploads,
    private val openConversation: OpenConversation,
    private val notifications: MessageNotifications,
    val menu: MessageMenu,
    private val composeSettings: ComposeSettings,
    private val testNotification: TestNotification,
    private val unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.Feed): FeedViewModel
    }

    private val account = sessions.requireLogin().account
    private val session = sessions.requireLogin().session
    val narrow: Narrow = screen.narrow
    val status: StateFlow<ConnectionStatus> = session.status

    private class OpenFeed(val feed: FeedWindow, val scope: CoroutineScope, val opening: Int)

    private val openFeed = MutableStateFlow(
        // What a person sent opens at the newest, as in the web app (allow_use_first_unread_when_narrowing).
        open(
            screen.messageId?.let(Anchor::At) ?: if (narrow is Narrow.SentBy || screen.opensAtNewest) Anchor.Newest else Anchor.FirstUnread,
        ),
    )

    /** With the topic's name as its messages have it, since a change of case only keeps you here. None for what a search found. */
    val conversation: Conversation?
        get() {
            if (screen.isFound) return null
            val opened = (narrow as? Narrow.InConversation)?.conversation ?: return null
            return openFeed.value.feed.state.value.messages.lastOrNull()?.conversation?.takeIf { it == opened } ?: opened
        }

    /** A feed you have as a tab comes from the session already loaded. */
    private fun open(anchor: Anchor.Opening, opening: Int = 0): OpenFeed {
        val scope = viewModelScope + Job(viewModelScope.coroutineContext[Job])
        return OpenFeed(session.openFeed(narrow, anchor, scope), scope, opening)
    }

    /** The items last built, whose unchanged ones the next build reuses. Only one build runs at a time. */
    @Volatile
    private var lastItems: List<FeedItem> = emptyList()

    private fun buildState(
        realm: RealmState,
        opened: Pair<Int, FeedState>,
        outgoing: List<OutgoingMessage>,
        typing: Set<Int>,
        saving: Set<Long>,
    ): FeedUiState {
        val (opening, feed) = opened
        val items = feedItems(
            messages = feed.messages.map(realm::withSender),
            outgoing = if (feed.isLoaded && feed.hasNewest) outgoing else emptyList(),
            showRecipients = conversation == null,
            realm = realm,
            saving = saving,
            separate = screen.isFound && narrow.isPartial,
        )
        lastItems = reuseUnchanged(lastItems, items)
        return FeedUiState(realm, feed, lastItems, typing, opening)
    }

    private fun outgoingHere(outgoing: List<OutgoingMessage>) = outgoing.filter { it.conversation == conversation }
    private fun typingHere(typing: Map<Conversation, Set<Int>>) = conversation?.let(typing::get).orEmpty()
    private fun savingIds(edits: List<MessageEdit>) = edits.filter { it.isSaving }.mapTo(HashSet()) { it.message.id }

    /** A feed that's loaded already shows from the first frame, without a moment of the spinner. */
    private fun loadedState(): FeedUiState? {
        val realm = session.state.value ?: return null
        val feed = openFeed.value.feed.state.value.takeIf { it.isLoaded } ?: return null
        return buildState(
            realm,
            openFeed.value.opening to feed,
            outgoingHere(session.outgoing.value),
            typingHere(session.typing.value),
            savingIds(session.edits.all.value),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<FeedUiState?> = combine(
        session.state.filterNotNull(),
        openFeed.flatMapLatest { open -> open.feed.state.map { open.opening to it } },
        session.outgoing.map(::outgoingHere),
        session.typing.map(::typingHere),
        session.edits.all.map(::savingIds).distinctUntilChanged(),
        ::buildState,
    ).flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), loadedState())

    /** The open window's state, whichever window that is, for the image viewer to follow. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val window: StateFlow<FeedState> = openFeed.flatMapLatest { it.feed.state }
        .stateIn(viewModelScope, SharingStarted.Eagerly, openFeed.value.feed.state.value)

    init {
        openFeeds.add(screen, this)
        viewModelScope.launch {
            // Counting the emoji used most reads the store, which first is to open this feed.
            window.first { it.isLoaded || it.error != null }
            menu.refresh()
        }
    }

    /**
     * Pages older or newer as scrolling there would, and returns once what it fetched shows, or
     * the fetch failed.
     */
    suspend fun page(older: Boolean): FeedState {
        val feed = openFeed.value.feed
        (if (older) feed.loadOlder() else feed.loadNewer()).join()
        return feed.state.first { !it.isLoadingOlder && !it.isLoadingNewer && !it.isCheckingOlder }
    }

    /** What the open window shows now: [window] follows it a moment later. */
    val windowNow: FeedState get() = openFeed.value.feed.state.value

    /** [message] with its sender as they are now. */
    fun withSender(message: Message): Message = session.state.value?.withSender(message) ?: message

    /** Whether the feed hides [message], as it's from someone you muted and you didn't reveal it. */
    fun hides(message: Message): Boolean =
        message.senderId in session.state.value?.mutedUserIds.orEmpty() && !changes.of(message).isRevealed

    /** Waits for the open window, whichever it is by then, to show what [predicate] wants. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun awaitWindow(predicate: (FeedState) -> Boolean): FeedState = openFeed.flatMapLatest { it.feed.state }.first(predicate)

    /**
     * Opens the feed again at [messageId], as a link to it would: a fresh window there, which
     * the store fills where it vouches for the messages and the server elsewhere. Only where you
     * asked to go elsewhere, or under the image viewer, so nothing shown is replaced while you look.
     */
    fun reopenAt(messageId: Long) = openFeed.update { old ->
        old.scope.cancel()
        open(Anchor.At(messageId), old.opening + 1)
    }

    suspend fun nextWithImage(from: Long, older: Boolean): Long? = session.nextWithImage(narrow, from, older)

    /** The image the image viewer showed last, for the list to show when it comes back. */
    @Volatile var focus: ViewedImage? = null

    fun takeFocus(): ViewedImage? = focus.also { focus = null }

    private val _effects = Channel<FeedEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /** A quote's Markdown is taking a while to come. */
    val isQuoting: StateFlow<Boolean> field = MutableStateFlow(false)

    /** What you're writing here. Saved in the draft [draftId] as you type. */
    val composeText = MessageText(uploads)

    /** The box it's written in. */
    val messageBox: MessageBoxParts by lazy {
        MessageBoxParts(
            MessageBoxState(),
            composeSettings,
            SuggestionData(session, conversation, viewModelScope) {
                openFeed.value.feed.state.value.messages.asReversed().map { it.senderId }.distinct()
            },
            EmojiChoices(session, viewModelScope),
            ::preview,
            ::schedule,
            newScheduleRequest = { dialogRequest(R.string.unseen_schedule) },
            onFilesRemoved = { text, removed -> _effects.trySend(FeedEffect.FilesRemoved(text, removed)) },
            viewModelScope,
        )
    }

    /** As the server formats it. The web app does most of it itself; Zulix has no Markdown of its own. */
    private fun preview(text: String) = ServerContent(viewModelScope, status, drafts.rendered[text]) {
        val html = session.api.render(text)
        withContext(Dispatchers.Default) { parseMessageContent(html) }
    }

    /** The draft in the compose box, once there's enough text for one. */
    private var draftId: String? = null

    /** Runs while this is on screen. */
    private var writings: Job? = null

    /** What [saveDraft] was given last. */
    private var savedText = ""

    /** When this feed was last on screen. */
    private var leftAt = Instant.MAX

    init {
        conversation?.let { here ->
            if (!openChosenDraft(here)) show(drafts.drafts.value.restorable(here))
            viewModelScope.launch(Dispatchers.Main) {
                snapshotFlow { composeText.markdown }.collect { text ->
                    // Finding out a file's name mustn't bring back a draft that was deleted meanwhile.
                    val isGone = draftId?.let { drafts.drafts.value.find(it) == null } == true
                    if (writings != null || !isGone) saveDraft(text) else savedText = text
                }
            }
        }
        writePendingQuote()
    }

    private fun show(draft: Draft?): Boolean {
        draftId = draft?.id
        composeText.show(draft?.text.orEmpty())
        savedText = composeText.markdown
        return draft != null
    }

    /** Goes on with the draft chosen among all drafts, if it's from here. */
    private fun openChosenDraft(here: Conversation): Boolean {
        val chosen = drafts.takeOpening(here) ?: return false
        // The message it couldn't be sent as would otherwise stay, to be sent a second time.
        drafts.drafts.value.failedMessage(chosen.id)?.let(session::discardOutgoing)
        _effects.trySend(FeedEffect.OpenedDraft)
        show(chosen)
        drafts.takeUnscheduled(chosen.id)?.let {
            composeSettings.lastScheduled = it
            composeText.notice = BoxNotice.Unscheduled(it)
        }
        return true
    }

    /** Brings the compose box up to date with what happened to its draft elsewhere: among all drafts, or in a bubble. */
    private fun catchUpWithDrafts() {
        val here = conversation ?: return
        if (openChosenDraft(here)) return
        // Files just chosen come before the screen is back.
        if (composeText.markdown != savedText) return saveDraft(composeText.markdown)
        val open = draftId
        val now = drafts.drafts.value
        if (open != null) {
            val draft = now.find(open)
            if (draft?.text != composeText.markdown) show(draft)
        } else if (composeText.field.text.isBlank()) {
            now.restorable(here)?.takeIf { it.updatedAt > leftAt }?.let(::show)
        }
    }

    private fun saveDraft(text: String) {
        savedText = text
        draftId = drafts.save(draftId, conversation ?: return, text)
    }

    /** How many drafts this conversation has, the one in the compose box included. */
    val draftCount: StateFlow<Int> = drafts.drafts.map(::draftsHere)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), draftsHere(drafts.drafts.value))

    private fun draftsHere(drafts: Drafts) = conversation?.let(drafts::count) ?: 0

    fun canStartNewMessage() = drafts.isSavable(composeText.markdown)

    /** Leaves the text in its draft and empties the compose box. The draft comes back when the conversation opens again. */
    fun startNewMessage() {
        saveDraft(composeText.markdown)
        show(null)
    }

    /** Writes what another screen left here to quote or forward. */
    private fun writePendingQuote() {
        conversation?.let(drafts::takeQuote)?.let(::write)
    }

    private fun editHere(edits: List<MessageEdit>) = edits.lastOrNull { it.message.conversation == conversation && !it.isSaved }

    /** The edit this conversation's compose box shows, until it's saved or cancelled. Then the one before it, if that's still open. */
    val edit: StateFlow<MessageEdit?> = session.edits.all.map(::editHere)
        .stateIn(viewModelScope, SharingStarted.Eagerly, editHere(session.edits.all.value))

    init {
        viewModelScope.launch { session.edits.all.collect(drafts::keepEdits) }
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

    fun editText(edit: MessageEdit): MessageText = drafts.editText(edit)
    fun takeEditFocus(edit: MessageEdit): Boolean = drafts.takeEditFocus(edit)
    fun saveEdit(edit: MessageEdit, text: String) = session.edits.save(edit.id, text)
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
    fun retry() = openFeed.value.feed.retry()

    /** Opens the feed again at its end, when the newest messages aren't loaded. */
    fun jumpToNewest() = openFeed.update { old ->
        old.scope.cancel()
        open(Anchor.Newest, old.opening + 1)
    }

    fun setOnScreen(isOnScreen: Boolean) {
        openConversation.set(this, conversation.takeIf { isOnScreen })
        writings?.cancel()
        writings = null
        if (isOnScreen) {
            conversation?.let(notifications::clear)
            catchUpWithDrafts()
            // Forwarding a message to the conversation it's in comes back to this screen.
            writePendingQuote()
            writings = conversation?.let { here ->
                viewModelScope.launch { drafts.writingsIn(here).collect { _effects.send(FeedEffect.Write(it)) } }
            }
        } else {
            leftAt = Instant.now()
            drafts.saveNow()
        }
    }

    /** After "mark as unread", looking at the messages must not mark them read again. */
    private var isReadingPaused = false

    /** Marks them read if Settings' "Automatically mark messages as read" allows it in this feed. */
    fun onSeen(messageIds: List<Long>) {
        if (!isReadingPaused) session.markSeen(narrow, messageIds)
    }

    fun send(text: String) {
        val to = conversation ?: return
        val localId = UUID.randomUUID().toString()
        // Until the server has the message, so that the text survives if it can't be sent.
        drafts.send(draftId, to, text, localId)
        draftId = null
        session.send(text, to, localId)
    }

    private suspend fun schedule(text: String, at: Instant) {
        val to = conversation ?: return
        val id = session.api.scheduleMessage(to, text, at, account.userId)
        composeSettings.lastScheduled = at
        // What was written meanwhile stays.
        if (composeText.markdown.trim() == text) composeText.show("")
        draftId?.takeIf { drafts.drafts.value.find(it)?.text?.trim() == text }?.let {
            drafts.delete(setOf(it))
            draftId = null
        }
        _effects.send(FeedEffect.Scheduled(ScheduledMessage(id, to, text, html = "", at)))
    }

    /** Takes back a message just scheduled. What's written since is a draft. */
    fun unschedule(message: ScheduledMessage) = attempt {
        session.api.deleteScheduledMessage(message.id)
        drafts.openUnscheduled(message)
        openChosenDraft(message.conversation)
    }

    fun retrySend(localId: String) = session.retrySend(localId)

    fun discard(localId: String) {
        if (drafts.drafts.value.keeps(localId)) _effects.trySend(FeedEffect.KeptAsDraft)
        session.discardOutgoing(localId)
    }

    fun markAllRead() = attempt { session.markAllRead(narrow) }

    fun setStarred(message: Message, starred: Boolean) = attempt { session.setStarred(message.id, starred) }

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

    fun markUnreadFrom(message: Message) = attempt {
        isReadingPaused = true
        val feed = openFeed.value.feed.state.value
        session.markUnread(feed.messages.filter { it.id >= message.id && it.conversation == message.conversation }.map { it.id })
    }

    /** What to tell of a move of messages, once a feed shows again. */
    val moveNews: StateFlow<MessageMove?> = session.moves.news
    fun take(news: MessageMove): Boolean = session.moves.take(news)

    /** What you changed on the screen in the messages. */
    val changes = FeedChanges()

    // What's open over the feed, kept here so it stays as the screen turns.

    /** The message whose menu is open. */
    var pressed by mutableStateOf<PressedMessage?>(null)

    /** The emoji picker for [message], for its menu to turn into. */
    fun emojiPicker(message: Message, realm: RealmState): @Composable (dismiss: () -> Unit) -> Unit {
        val choices = EmojiChoices(session, viewModelScope)
        val yours = message.reactions.filter { it.userId == realm.selfUserId }.mapTo(HashSet()) { it.emoji }
        return { dismiss -> EmojiPickerSheet(realm, yours, choices, { toggleReaction(message, it) }, dismiss) }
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

    /** Opens one of the reminders under a message. */
    fun openReminder(reminder: Reminder) {
        val request = dialogRequest(R.string.unseen_delete_reminder)
        actionDialog = { ReminderSheet(reminder, request, this, it) }
    }

    fun quote(message: Message) = write(PendingQuote(QuotedMessage(message)))

    private fun write(quote: PendingQuote) {
        viewModelScope.launch {
            // It would go into a text that doesn't show, unless you're editing a message.
            val here = conversation
            val goesIntoDraft = quote.isForward || editHere(session.edits.all.value) == null
            if (here != null && goesIntoDraft && !session.state.filterNotNull().first().canWriteIn(here, windowNow.isKnownEmpty)) {
                _effects.send(FeedEffect.CannotReply)
                return@launch
            }
            val slow = launch {
                delay(QUOTING_SHOWN_AFTER)
                isQuoting.value = true
            }
            try {
                val message = quote.message
                val source = quote.source ?: session.api.messageSource(message.id)
                val realm = session.state.filterNotNull().first()
                val link = messageLink(account.realmUrl, message.conversation, message.id, realm.selfUserId)
                val text = if (quote.isForward) forward(message, source, link, realm) else quote(message, source, link)
                _effects.send(FeedEffect.InsertText(text, intoDraft = quote.isForward))
            } catch (e: IOException) {
                _effects.send(FeedEffect.Failed(e, retry = { write(quote) }))
            } catch (e: ZulipException) {
                _effects.send(FeedEffect.Failed(e))
            } finally {
                slow.cancel()
                isQuoting.value = false
            }
        }
    }

    /** [message] as the phone keeps it, or null if it doesn't. */
    suspend fun saved(message: Message): StoredMessage? = try {
        session.store.message(message.id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // the saved messages can't be read
    }

    /** Quotes [message] in its conversation's own compose box, for a feed without one. Open that conversation next. */
    fun quoteInConversation(message: Message) = drafts.quoteLater(message.conversation, PendingQuote(QuotedMessage(message)))

    fun link(message: Message): String = messageLink(account.realmUrl, message.conversation, message.id, account.userId)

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
        openFeeds.remove(screen, this)
        setOnScreen(false)
    }

    /** Runs [action] here, so that it goes on if the screen turns meanwhile. */
    fun run(action: MessageAction, with: MessageActionScope) {
        viewModelScope.launch { action.run(with) }
    }

    suspend fun showTestNotification(message: Message) {
        testNotification.show(message)?.let { _effects.send(FeedEffect.TestedNotification(it)) }
    }
}

/** How many saved messages the suggested days are chosen by: enough to tell the busy days, and quickly read. */
private const val SAMPLE = 300
