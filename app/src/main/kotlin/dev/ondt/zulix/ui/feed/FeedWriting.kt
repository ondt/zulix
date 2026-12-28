package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.ondt.zulix.core.api.GifApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.messageLink
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.content.unfinishedPictures
import dev.ondt.zulix.core.model.AccountSettings
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.unresolved
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.TopicMove
import dev.ondt.zulix.core.session.TypedIn
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.data.Draft
import dev.ondt.zulix.data.Drafts
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.compose.BoxNotice
import dev.ondt.zulix.ui.compose.ComposeSettings
import dev.ondt.zulix.ui.compose.MessageBoxParts
import dev.ondt.zulix.ui.compose.MessageBoxState
import dev.ondt.zulix.ui.compose.MessageChecks
import dev.ondt.zulix.ui.compose.MessageText
import dev.ondt.zulix.ui.compose.QuoteSource
import dev.ondt.zulix.ui.compose.QuotedMessage
import dev.ondt.zulix.ui.compose.SendToForm
import dev.ondt.zulix.ui.compose.SendToForms
import dev.ondt.zulix.ui.compose.SuggestionData
import dev.ondt.zulix.ui.compose.emojiNames
import dev.ondt.zulix.ui.compose.forwarded
import dev.ondt.zulix.ui.compose.quoted
import dev.ondt.zulix.ui.compose.quotedTogether
import dev.ondt.zulix.ui.theme.ThemeChoices
import dev.ondt.zulix.ui.theme.runCommand
import dev.ondt.zulix.ui.theme.themeCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTimedValue

/** What's kept of a [FeedWriting] while Android has stopped the app, such as while another one takes a photo for it. */
@Serializable
private class SavedWriting(
    val draftId: String?,
    /** What's too short for a draft. */
    val text: String,
    /** Whether it goes elsewhere than to the feed's own conversation: [to] another, or one still to be chosen. */
    val isElsewhere: Boolean,
    val to: Conversation?,
    val isPicked: Boolean,
)

/** Most quotes are there sooner, and saying so would only flicker. */
private val QUOTING_SHOWN_AFTER = 500.milliseconds

/** The feed shows what was sent long before. It's for when it can't. */
private val EMPTY_AFTER = 150.milliseconds

/**
 * One message or several to quote, the oldest first, or to forward to [forwardedTo], in what [text] is at the moment. With a
 * [part], only that Markdown of the one message.
 */
private class PendingQuote(val messages: List<Message>, val text: MessageText, val part: String?, val forwardedTo: Conversation? = null) {
    val turn = text.turn
}

/**
 * What's being written below a feed: the text, its draft, and where it goes. In a conversation's own feed that's the
 * conversation, unless you chose another. A feed of several conversations has a text only once you ask to write.
 */
@Stable
class FeedWriting(
    private val login: SessionState.LoggedIn,
    private val settings: ComposeSettings,
    private val sendToForms: SendToForms,
    private val forms: UnfinishedForms.OfAccount,
    private val gifs: GifApi,
    private val themes: ThemeChoices,
    private val scope: CoroutineScope,
    /** The feed's own conversation, or null for a feed of several. */
    private val home: () -> Conversation?,
    /** The messages in the feed, the oldest first. */
    private val messages: () -> List<Message>,
    /** Whether the feed's own conversation surely has no messages. */
    private val isKnownEmpty: () -> Boolean,
    /** Whether the feed shows a message sent to a conversation. */
    private val showsSent: (Conversation) -> Boolean,
    /** The edit that shows in place of the text, for which this has the box, too. */
    private val edit: () -> MessageEdit?,
    /** The text of that edit, once it's there. */
    private val edited: () -> MessageText?,
    /** What [save] gave before Android stopped the app, or null. */
    saved: String?,
    newRequest: (Int) -> ServerRequest,
    private val tell: (FeedEffect) -> Unit,
) {
    /** Of the line that says where the text goes, in pixels, or 0 while there's none. Written while measuring, so it isn't state. */
    var recipientHeight = 0

    private val session = login.session
    private val account = login.account
    private val drafts = login.drafts

    /** Saved in the draft [draftId] as you type. */
    val text = MessageText(drafts.uploads) { session.emojiNames() }

    private fun isEditing() = edit() != null

    private val typing = session.typingReporter()

    /** With no [conversation], one has yet to be chosen. */
    private class Recipient(val conversation: Conversation?, val isPicked: Boolean = true)

    /** Null while the text goes to the feed's own conversation, or while there's no box. */
    private var elsewhere by mutableStateOf<Recipient?>(null)

    /** Where the text goes, or null if that's still to be chosen. */
    val to: Conversation? get() = elsewhere.let { if (it == null) home() else it.conversation }

    /** The box of a feed of several conversations was closed, but still has what was in it until [onBoxGone]. */
    private var isClosing by mutableStateOf(false)

    /** Whether there's a box to write in. */
    val isOpen: Boolean get() = home() != null || (elsewhere != null && !isClosing)

    /** Whether closing leaves no box: not in a conversation's own feed. */
    val canClose: Boolean get() = isOpen && home() == null

    /** Whether the box says where the text goes, as the feed doesn't. */
    val showsRecipient: Boolean get() = elsewhere != null

    /** The message the box was opened to answer, which stays in view until you scroll. */
    var answered by mutableStateOf<Long?>(null)
        private set

    /** The conversation nearest the end of what's on screen. */
    private var nearest: Conversation? = null

    /** The sheet that asks where the text goes. */
    var sendTo by mutableStateOf<SendToForm?>(null)
        private set

    private val boxState = MessageBoxState()

    /** The box it's written in. */
    val box: MessageBoxParts by lazy {
        MessageBoxParts(
            account.key,
            boxState,
            settings,
            SuggestionData(session, { if (isEditing()) home() else to }, ::isEditing, scope) {
                messages().asReversed().map { it.senderId }.distinct()
            },
            MessageChecks(session, { if (isEditing()) home() else to }, messages, scope, newRequest),
            EmojiChoices(session, scope),
            ::preview,
            ::schedule,
            session.api,
            session.state,
            gifs,
            forms,
            newRequest,
            ::onWritten,
            onFilesRemoved = { text, removed -> tell(FeedEffect.FilesRemoved(text, removed)) },
            scope,
        )
    }

    private fun onWritten(text: MessageText, isBlank: Boolean) {
        val typedIn = if (text === this.text) {
            to?.let(TypedIn::NewMessage)
        } else {
            edit()?.message?.let { TypedIn.Edit(it.id, it.conversation) }
        }
        if (isBlank || typedIn == null) typing.stop() else typing.typed(typedIn)
    }

    /** The text is sent, or another one takes its place. */
    fun stopTyping() = typing.stop()

    /** As the server formats it. Pictures just uploaded show once it has made their small ones. */
    private fun preview(text: String): ServerContent<MessageContent> {
        var unfinished = emptyList<String>()
        suspend fun render(): MessageContent {
            val html = session.api.render(text)
            return withContext(Dispatchers.Default) {
                unfinished = unfinishedPictures(html)
                parseMessageContent(html)
            }
        }
        return ServerContent(
            scope,
            session.status,
            drafts.rendered[text],
            finish = {
                val pictures = unfinished.ifEmpty { return@ServerContent null }
                pictures.forEach { session.api.makeThumbnail(it) }
                render()
            },
            request = ::render,
        )
    }

    /** The draft of the text, once there's enough of it for one. */
    private var draftId: String? = null

    /** Runs while the feed is on screen. */
    private var writings: Job? = null

    /** What [saveDraft] was given last. */
    private var savedText = ""

    /** When the feed was last on screen. */
    private var leftAt = Instant.MAX

    init {
        val here = home()
        if (here == null || !openChosenDraft(here)) {
            if (saved != null) {
                restore(Json.decodeFromString(saved))
            } else if (here != null) {
                show(drafts.drafts.value.restorable(here))
            }
        }
        scope.launch(Dispatchers.Main) {
            snapshotFlow { text.markdown }.collect { text ->
                if (text.isBlank()) typing.stopUnless { it is TypedIn.Edit }
                // Finding out a file's name mustn't bring back a draft that was deleted meanwhile.
                val isGone = draftId?.let { drafts.drafts.value.find(it) == null } == true
                if (writings != null || !isGone) saveDraft(text) else savedText = text
            }
        }
        scope.launch(Dispatchers.Main) {
            snapshotFlow { to.takeIf { isOpen } }.collect { to -> typing.stopUnless { it is TypedIn.Edit || it.conversation == to } }
        }
        scope.launch(Dispatchers.Main) { drafts.topicMoves.collect(::follow) }
    }

    /** Which text is in the box and where it goes, or null without a box. */
    fun save(): String? {
        if (!isOpen) return null
        if (text.markdown != savedText) saveDraft(text.markdown)
        val short = if (draftId == null && sending == null) text.markdown else ""
        return Json.encodeToString(SavedWriting(draftId, short, isElsewhere = elsewhere != null, to, elsewhere?.isPicked != false))
    }

    private fun restore(saved: SavedWriting) {
        val draft = saved.draftId?.let(drafts.drafts.value::find)
        val to = draft?.conversation ?: saved.to
        if (saved.isElsewhere) elsewhere = Recipient(to, saved.isPicked).takeIf { to == null || to != home() }
        show(draft)
        if (saved.text.isNotEmpty()) text.show(saved.text)
    }

    /** Where the text goes was moved: it goes along, as its draft does. */
    private fun follow(move: TopicMove) {
        val before = elsewhere?.takeIf { isOpen && it.conversation == move.from } ?: return
        elsewhere = Recipient(move.to, before.isPicked).takeIf { move.to != home() }
        draftId?.let(drafts::takeMoved)
        if (!move.isYours && !move.isResolving && text.field.text.isNotBlank()) text.notice = BoxNotice.Moved(move.to)
    }

    private fun show(draft: Draft?): Boolean {
        boxState.leaveText()
        draftId = draft?.id
        text.show(draft?.text.orEmpty())
        savedText = text.markdown
        val topic = draft?.conversation as? Conversation.Topic
        if (topic != null && drafts.takeMoved(draft.id)) text.notice = BoxNotice.Moved(topic)
        return draft != null
    }

    /** Goes on with the draft chosen among all drafts, if it's one for [conversation]. */
    private fun openChosenDraft(conversation: Conversation): Boolean {
        val chosen = drafts.takeOpening(conversation) ?: return false
        // What's in the box is a draft already, unless it was too short for one.
        if (draftId == null && isOpen) drafts.save(null, to, text.markdown, evenShort = true, at = chosen.updatedAt.minusMillis(1))
        elsewhere = Recipient(conversation).takeIf { conversation != home() }
        // The message it couldn't be sent as would otherwise stay, to be sent a second time.
        drafts.drafts.value.failedMessage(chosen.id)?.let(session::discardOutgoing)
        tell(FeedEffect.OpenedDraft)
        show(chosen)
        if (isEditing() && conversation == home()) text.notice = BoxNotice.BehindEdit
        drafts.takeUnscheduled(chosen.id)?.let {
            settings.setLastScheduled(account.key, it)
            text.notice = BoxNotice.Unscheduled(it)
        }
        return true
    }

    /** Brings the text up to date with what happened to its draft elsewhere: among all drafts, or in a bubble. */
    private fun catchUpWithDrafts() {
        if (home()?.let(::openChosenDraft) == true || !isOpen) return
        // Files just chosen come before the screen is back.
        if (text.markdown != savedText) return saveDraft(text.markdown)
        val open = draftId
        val now = drafts.drafts.value
        if (open != null) {
            val draft = now.find(open)
            if (draft?.text != text.markdown) show(draft)
        } else if (text.field.text.isBlank() && !awaitsQuote()) {
            to?.let(now::restorable)?.takeIf { it.updatedAt > leftAt }?.let(::show)
        }
    }

    private fun saveDraft(text: String) {
        // What's sent isn't a draft anymore. What was typed since is saved once it's alone in the box.
        if (sending != null) return
        savedText = text
        if (isOpen && drafts.isOpen) draftId = drafts.save(draftId, to, text)
    }

    /** How many drafts there are for where the text goes, its own included. */
    val draftCount: StateFlow<Int> = combine(drafts.drafts, snapshotFlow { to }) { drafts, _ -> count(drafts) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), count(drafts.drafts.value))

    private fun count(drafts: Drafts) = to?.let(drafts::count) ?: 0

    fun canStartNew() = drafts.isSavable(text.markdown)

    /** Leaves the text in its draft and empties the box. The draft comes back when the conversation opens again. */
    fun startNew() {
        saveDraft(text.markdown)
        show(null)
    }

    /**
     * The conversation nearest the end of what's on screen. Until you write or choose, that's where the text goes, but only
     * if it's there because [isScrolling] says you scrolled: messages that arrive don't change it.
     */
    fun onNearest(conversation: Conversation?, isScrolling: Boolean = false) {
        if (isScrolling) answered = null
        nearest = conversation ?: return
        if (!isScrolling || !isOpen || elsewhere?.isPicked != false || text.field.text.isNotEmpty()) return
        if (sendTo == null && !boxState.isInUse) elsewhere = Recipient(conversation, isPicked = false)
    }

    /** Opens the box in a feed of several conversations. [channelId] is the one the feed is about, for one without messages. */
    fun open(channelId: Int?) {
        onBoxGone()
        val conversation = nearest ?: return chooseRecipient(channelId)
        elsewhere = Recipient(conversation, isPicked = false)
        show(drafts.drafts.value.restorable(conversation))
        tell(FeedEffect.Write(""))
    }

    /**
     * What's written goes to [conversation] from now on, in the same draft. If nothing is written yet, a draft that was
     * left there comes back.
     */
    fun writeTo(conversation: Conversation) {
        onBoxGone()
        val written = text.markdown
        saveDraft(written)
        draftId?.let { drafts.redirect(it, conversation) }
        elsewhere = Recipient(conversation).takeIf { conversation != home() }
        // A quote that's on its way isn't for the draft.
        if (written.isBlank() && !awaitsQuote()) show(drafts.drafts.value.restorable(conversation))
    }

    /**
     * The same while the conversation is being typed, letter by letter, so no draft of another comes in. Null as long as it
     * isn't one. The first time, it opens the box.
     */
    fun aim(conversation: Conversation?) {
        if (isClosing || sending != null) return
        val before = elsewhere?.conversation
        // Topics that differ only in case are equal, but a new one gets the name as it's typed.
        val isSameName = (before as? Conversation.Topic)?.topic == (conversation as? Conversation.Topic)?.topic
        if (elsewhere != null && before == conversation && isSameName) return
        elsewhere = Recipient(conversation)
        draftId?.let { drafts.redirect(it, conversation) }
    }

    /**
     * Closes the box for good. What's written waits in the one of [conversation], which opens next, and a draft that was
     * there stays one.
     */
    fun handOver(conversation: Conversation) {
        typing.stop()
        val written = text.markdown
        if (isOpen && sending == null && written.isNotBlank()) {
            drafts.save(draftId, to, written, evenShort = true)?.let {
                drafts.redirect(it, conversation)
                drafts.openLater(it)
            }
        }
        leave()
    }

    /** Opens the keyboard to write to [conversation], with what's written so far. [messageId] is what you answer. */
    fun reply(conversation: Conversation, messageId: Long?) {
        writeTo(conversation)
        answered = messageId
        tell(FeedEffect.Write(""))
    }

    /** Opens the sheet that asks where the text goes, in [channelId] at first if there's no conversation yet. */
    fun chooseRecipient(channelId: Int? = null) = chooseRecipient(channelId, forTime = false)

    /** The same, and then, with [forTime], when it's sent. */
    fun chooseRecipient(channelId: Int?, forTime: Boolean) {
        sendTo?.close()
        val to = to
        sendTo = sendToForms.create(
            login,
            scope,
            forms,
            "send to $to",
            to,
            (to as? Conversation.Topic)?.channelId ?: channelId,
            goesOn = forTime,
        ) {
            reply(it, messageId = null)
            boxState.asksForTime = forTime
        }
    }

    /** The message can't be scheduled for where it goes now. The box says why. */
    fun stopAsking() {
        boxState.asksForTime = false
        sendTo?.end()
    }

    fun closeSendTo() {
        sendTo = null
    }

    /** Closes the box, or goes back to the feed's own conversation. The text stays a draft. */
    fun close() {
        if (!isOpen) return
        val conversation = to
        saveDraft(text.markdown)
        val isKept = draftId != null
        leave()
        if (isKept) tell(FeedEffect.SavedAsDraft(conversation))
    }

    private fun leave() {
        // A whole page goes with everything in it.
        if (boxState.isExpanded) boxState.closeTray() else boxState.collapse()
        isClosing = true
        // The box of the feed's own conversation stays.
        if (home() != null) onBoxGone()
    }

    /** The box that was closed doesn't show anymore, or it's needed again. */
    fun onBoxGone() {
        if (!isClosing) return
        isClosing = false
        boxState.collapse()
        elsewhere = null
        answered = null
        show(home()?.let(drafts.drafts.value::restorable))
    }

    fun setOnScreen(isOnScreen: Boolean) {
        writings?.cancel()
        writings = null
        if (isOnScreen) {
            catchUpWithDrafts()
            writings = scope.launch {
                home()?.let { here -> drafts.writingsIn(here).collect { tell(FeedEffect.Write(it)) } }
            }
        } else {
            typing.stop()
            leftAt = Instant.now()
            drafts.saveNow()
        }
    }

    fun send(text: String) {
        // What was just sent is in the box until that has closed, or the message shows.
        if (!isOpen || sending != null) return
        val conversation = to ?: return
        typing.stop()
        val localId = UUID.randomUUID().toString()
        // Until the server has the message, so that the text survives if it can't be sent.
        drafts.send(draftId, conversation, text, localId)
        draftId = null
        // Before it's sent, so that no answer is missed.
        login.scope.launch(Dispatchers.Main, CoroutineStart.UNDISPATCHED) {
            val waiting = coroutineContext.job
            val discard = launch {
                session.awaitDiscard(localId)
                waiting.cancel()
            }
            val sent = session.sent.first { it.localId == localId }
            discard.cancel()
            session.state.value?.noteOf(sent)?.let(login.sentNotes::add)
        }
        session.send(text, conversation, localId)
        session.state.value?.let { guestsIn(conversation, it) }?.let { this.text.closed += it }
        val sent = Sending(localId, this.text.turn, this.text.field.text.toString())
        sending = sent
        if (boxState.isExpanded || !showsSent(conversation)) {
            empty(sent)
        } else {
            scope.launch {
                delay(EMPTY_AFTER)
                empty(sent)
            }
        }
        tell(FeedEffect.Sent(conversation, localId))
    }

    /** Does what the slash command [text] says, which is no message (zcommand.ts process). False if it isn't one. */
    fun runCommand(text: String): Boolean {
        val theme = themeCommand(text)
        when {
            theme != null -> attempt {
                themes.runCommand(theme, session.state.value?.settings?.colorScheme, { tell(FeedEffect.ThemeAnswered(it)) }) {
                    session.change(AccountSettings.COLOR_SCHEME, theme.apiValue)
                }
            }

            text == "/ping" -> attempt {
                val (_, time) = measureTimedValue { session.api.ping() }
                tell(FeedEffect.Pinged(time.inWholeMilliseconds))
            }

            else -> return false
        }
        drop()
        return true
    }

    private fun attempt(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: IOException) {
                tell(FeedEffect.Failed(e))
            } catch (e: ZulipException) {
                tell(FeedEffect.Failed(e))
            }
        }
    }

    /** Empties the box without sending or keeping what's in it. */
    private fun drop() {
        if (sending != null) return
        typing.stop()
        drafts.save(draftId, to, "")
        show(null)
    }

    /** A message sent as [localId] while its text is still in the box, where it was [written] in the text's [turn]. */
    private class Sending(val localId: String, val turn: Int, val written: String)

    private var sending: Sending? = null

    /** A message you sent shows in the feed: the box is empty from the same frame on, so that it's never in neither. */
    fun onRowShown(localId: String) {
        sending?.takeIf { it.localId == localId }?.let(::empty)
    }

    private fun empty(sent: Sending) {
        if (sending !== sent) return
        sending = null
        // Something else is in the box by now.
        if (text.turn != sent.turn) return
        val added = text.field.text.toString().takeIf { it.startsWith(sent.written) }?.substring(sent.written.length).orEmpty()
        if (elsewhere != null) {
            leave()
        } else {
            boxState.shrink()
            text.show(added)
        }
    }

    private suspend fun schedule(conversation: Conversation, text: String, at: Instant) {
        // Another draft may be in the box by the time the server has answered.
        saveDraft(this.text.markdown)
        val draft = draftId
        session.api.scheduleMessage(conversation, text, at, account.userId)
        settings.setLastScheduled(account.key, at)
        // What was written meanwhile stays.
        val isLeft = this.text.markdown.trim() == text
        draft?.takeIf { drafts.drafts.value.find(it)?.text?.trim() == text }?.let {
            drafts.delete(setOf(it))
            if (draftId == it) draftId = null
        }
        if (isLeft) if (elsewhere != null) leave() else this.text.show("")
        tell(FeedEffect.Scheduled(at))
    }

    /** Takes back that [topic] is resolved. One without messages only gets another name here. */
    suspend fun unresolve(topic: Conversation.Topic) {
        val message = messages().lastOrNull { it.conversation == topic }?.id
            ?: session.moves.newestIn(topic)
        if (message != null) {
            session.moves.rename(message, topic, topic.unresolved())
        } else if (to == topic) {
            writeTo(topic.unresolved())
        }
    }

    suspend fun unmute(topic: Conversation.Topic) = session.setTopicVisibility(topic, TopicVisibility.UNMUTED)

    /** The server's name for the explanation that other conversations are faded. */
    internal val fadingStep: String
        get() = if (home() == null) "interleaved_view_messages_fading" else "non_interleaved_view_messages_fading"

    /** The explanation [step] was read. */
    fun markRead(step: String) {
        scope.launch {
            try {
                session.api.markOnboardingStepRead(step)
            } catch (e: IOException) {
                tell(FeedEffect.Failed(e))
            } catch (e: ZulipException) {
                tell(FeedEffect.Failed(e))
            }
        }
    }

    /** A quote's Markdown is taking a while to come. */
    val isQuoting: StateFlow<Boolean> field = MutableStateFlow(false)

    /** The quotes that aren't there yet. */
    private var pending = emptyList<PendingQuote>()

    /** Whether the text is still there that it's for. */
    private val PendingQuote.isWanted: Boolean
        get() = text.turn == turn && (text === this@FeedWriting.text || text === edited())

    private fun awaitsQuote() = pending.any { it.text === text && it.isWanted }

    /**
     * Adds [message], or only a [part] of it, to what's written, or if that's nothing yet, starts an answer where
     * [message] is.
     */
    fun quote(message: Message, part: String? = null) = quote(listOf(message), message.conversation, part)

    /**
     * Quotes all of [messages], the oldest first. As in the web app, the answer to messages of several topics of one channel
     * goes to the first one's topic. If they have nothing in common, it asks where to write.
     */
    fun quote(messages: List<Message>) {
        val first = messages.first().conversation
        val channelId = (first as? Conversation.Topic)?.channelId
        val isInOneChannel = channelId != null && messages.all { (it.conversation as? Conversation.Topic)?.channelId == channelId }
        when {
            isInOneChannel || messages.all { it.conversation == first } -> quote(messages, first, part = null)

            isOpen && !isClosing && text.field.text.isNotBlank() -> write(PendingQuote(messages, text, part = null))

            else -> sendTo = sendToForms.create(login, scope, forms, "quote ${messages.map { it.id }}") {
                forwardTo(it, messages, part = null)
            }
        }
    }

    private fun quote(messages: List<Message>, conversation: Conversation, part: String?) {
        scope.launch {
            val realm = session.state.filterNotNull().first()
            onBoxGone()
            val edited = if (home() == conversation) edited() else null
            // Into an edit, or with what's there already.
            val isAnswer = !(isEditing() && home() == conversation) && text.field.text.isBlank()
            if (isAnswer && !realm.canWriteIn(conversation, isKnownEmpty = home() == conversation && isKnownEmpty())) {
                return@launch tell(FeedEffect.CannotReply)
            }
            if (isAnswer) {
                writeTo(conversation)
                if (home() == null) answered = messages.last().id
            }
            write(PendingQuote(messages, edited ?: text, part))
        }
    }

    /** Asks where [message], or only a [part] of it, is forwarded to. Nothing happens before that's chosen. */
    fun forward(message: Message, part: String? = null): SendToForm {
        val topic = (message.conversation as? Conversation.Topic)?.topic.orEmpty()
        return sendToForms.create(login, scope, forms, "forward ${message.id}", topic = topic, except = message.conversation) {
            forwardTo(it, listOf(message), part)
        }
    }

    /** Writes a message to [conversation] with [messages], or only a [part] of the one, in it. What was being written stays a draft. */
    private fun forwardTo(conversation: Conversation, messages: List<Message>, part: String?) {
        onBoxGone()
        if (isOpen) startNew()
        write(PendingQuote(messages, text, part, conversation))
        reply(conversation, messageId = null)
    }

    private fun write(quote: PendingQuote) {
        pending = pending.filter { it.isWanted } + quote
        scope.launch {
            val slow = launch {
                delay(QUOTING_SHOWN_AFTER)
                isQuoting.value = true
            }
            try {
                val realm = session.state.filterNotNull().first()
                val markdown = markdown(quote, realm)
                pending -= quote
                // Another text has nothing to do with it.
                if (!quote.isWanted) return@launch
                quote.text.insertBlock(markdown)
                // Ready to add to, as in the web app.
                if (quote.forwardedTo != null || quote.messages.any { it.conversation != home() }) tell(FeedEffect.Write(""))
            } catch (e: IOException) {
                if (quote.isWanted) tell(FeedEffect.Failed(e, retry = { retry(quote) }))
            } catch (e: ZulipException) {
                pending -= quote
                if (quote.isWanted) tell(FeedEffect.Failed(e))
            } finally {
                slow.cancel()
                isQuoting.value = false
            }
        }
    }

    private suspend fun markdown(quote: PendingQuote, realm: RealmState): String {
        fun link(message: Message) = messageLink(account.realmUrl, message.conversation, message.id, realm.selfUserId)
        val message = quote.messages.first()
        if (quote.messages.size == 1) {
            val quoted = QuotedMessage(message)
            val source = quote.part ?: session.api.messageSource(message.id)
            return if (quote.forwardedTo != null) forwarded(quoted, source, link(message), realm) else quoted(quoted, source, link(message))
        }
        val sources = session.api.messageSources(quote.messages.map { it.id })
        return quotedTogether(
            quote.messages.mapNotNull { message -> sources[message.id]?.let { QuoteSource(QuotedMessage(message), it, link(message)) } },
            realm,
        )
    }

    /** Once its text is gone, it starts another one. */
    private fun retry(quote: PendingQuote) = when {
        quote.isWanted -> write(quote)
        quote.forwardedTo != null -> forwardTo(quote.forwardedTo, quote.messages, quote.part)
        quote.part != null -> quote(quote.messages.first(), quote.part)
        else -> quote(quote.messages)
    }
}
