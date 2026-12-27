package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import android.util.LruCache
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.lifecycle.Lifecycle
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.api.meansNotDone
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.session.MessageEdit
import dev.ondt.zulix.core.session.MessageEdits
import dev.ondt.zulix.core.session.TopicMove
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.compose.MessageText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/** The drafts of every account, by [Drafts.account]. */
@Serializable
internal data class StoredDrafts(val accounts: Map<String, List<StoredDraft>> = emptyMap())

/** For a channel's topic with [channelId] and [topic], or for a direct conversation with [userIds]. */
@Serializable
internal data class StoredDraft(
    val id: String,
    val text: String,
    val updatedAt: Long,
    val channelId: Int? = null,
    val topic: String = "",
    /** Without yourself. */
    val userIds: List<Int> = emptyList(),
    /** Where it goes was still to be chosen. */
    val hasNoConversation: Boolean = false,
) {
    /** Keeps the text out of logs. */
    override fun toString() = "StoredDraft($id)"
}

private fun Draft.toStored() = when (conversation) {
    is Conversation.Topic -> StoredDraft(id, text, updatedAt.toEpochMilli(), conversation.channelId, conversation.topic)
    is Conversation.Direct -> StoredDraft(id, text, updatedAt.toEpochMilli(), userIds = conversation.otherUserIds)
    null -> StoredDraft(id, text, updatedAt.toEpochMilli(), hasNoConversation = true)
}

private object StoredDraftsSerializer : Serializer<StoredDrafts> {
    private val json = Json { ignoreUnknownKeys = true }

    override val defaultValue = StoredDrafts()

    override suspend fun readFrom(input: InputStream): StoredDrafts = try {
        json.decodeFromString(input.readBytes().decodeToString())
    } catch (_: SerializationException) {
        // Without the cause, which quotes the text.
        throw CorruptionException("The drafts aren't readable")
    }

    override suspend fun writeTo(t: StoredDrafts, output: OutputStream) = output.write(encode(t))

    fun encode(drafts: StoredDrafts): ByteArray = json.encodeToString(drafts).encodeToByteArray()
}

/** The drafts of all accounts, in one file of the app's own. */
@Singleton
class DraftStores internal constructor(
    private val store: DataStore<StoredDrafts>,
    private val context: Context,
    private val appScope: CoroutineScope,
    /** Whether the app is on screen. When it no longer is, Android may end it at any time. */
    private val isVisible: Flow<Boolean>,
    /** For reading and writing files. */
    private val io: CoroutineDispatcher,
) {
    @Inject constructor(@ApplicationContext context: Context, @AppScope appScope: CoroutineScope) : this(
        DataStoreFactory.create(
            serializer = StoredDraftsSerializer,
            corruptionHandler = ReplaceFileCorruptionHandler { StoredDrafts() },
            produceFile = { DraftStore.file(context) },
        ),
        context,
        appScope,
        AppLifecycle.state.map { it.isAtLeast(Lifecycle.State.STARTED) },
        Dispatchers.IO,
    )

    /** Unfinished edits of messages, from when an account's [DraftStore] closed until it opens again. They're only in memory. */
    private val edits = ConcurrentHashMap<AccountKey, List<UnfinishedEdit>>()

    /** Those of [account], read, and what their files need to go on uploading with [api]. Close it before opening another for the same account. */
    suspend fun open(account: AccountKey, api: ZulipApi): DraftStore =
        DraftStore(store, appScope, isVisible, account, FileUploads(context, appScope, account, api, io), edits).also { it.load() }

    /** All of them, by the file, which has them a moment after they're written. */
    internal suspend fun stored(): StoredDrafts = store.data.first()

    /** How many [account] has, by the file, which has them a moment after they're written. */
    suspend fun count(account: AccountKey): Int = try {
        store.data.first().accounts[account.name].orEmpty().size
    } catch (_: IOException) {
        0
    }

    /** Deletes what's kept for [account], after closing it. Throws an [IOException] if something stays. */
    suspend fun delete(account: AccountKey) {
        try {
            edits.remove(account)
            withContext(io) { FileUploads.deleteAll(context, account) }
        } finally {
            store.updateData { StoredDrafts(it.accounts - account.name) }
        }
    }
}

/** An [edit] of a message with its text as it is so far. */
internal class UnfinishedEdit(val edit: MessageEdit, val markdown: String)

/**
 * Unsent text of one account, messages to quote in it, and the text of unsaved edits.
 *
 * Unsent text is kept in drafts: they're in memory, and go to the file of [DraftStores] a moment after
 * each change. Drafts are only on the phone, as the web app's are only in the browser, and the
 * file isn't part of the phone's backups (data_extraction_rules.xml). Edits are kept for as long as the app
 * runs, and the rest while the login is in use.
 */
class DraftStore internal constructor(
    private val store: DataStore<StoredDrafts>,
    private val appScope: CoroutineScope,
    private val isVisible: Flow<Boolean>,
    private val account: AccountKey,
    val uploads: FileUploads,
    /** The edits of all accounts that aren't in use. */
    private val unfinished: MutableMap<AccountKey, List<UnfinishedEdit>>,
) {
    private val _drafts = MutableStateFlow(Drafts(account.name))
    val drafts: StateFlow<Drafts> = _drafts.asStateFlow()

    /** Whether they can still change: not once the login is over. */
    val isOpen get() = _drafts.value.account != null

    /** Changes the drafts, unless the login is over. */
    private fun change(change: (Drafts) -> Drafts) = _drafts.update { if (it.account == null) it else change(it) }

    /** Drafts as the messages would look, by their text. */
    val rendered = LruCache<String, MessageContent>(200)

    /** Before any screen can show a compose box. */
    internal suspend fun load() {
        try {
            val saved = store.data.first()
            change { it.loaded(saved) }
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't read the drafts", e) // the next write tries again
        }
        val now = _drafts.value
        val texts = now.all.map { it.text } + unfinished[account].orEmpty().map { it.markdown }
        val files = texts.flatMapTo(HashSet()) { text -> FileUploads.pendingIn(text).map { it.second } }
        uploads.load(files.takeIf { now.isLoaded })
    }

    /** With those in [saved] too, once. */
    private fun Drafts.loaded(saved: StoredDrafts): Drafts {
        if (isLoaded) return this
        val drafts = saved.accounts[account].orEmpty().filter { find(it.id) == null }.map {
            Draft(
                it.id,
                when {
                    it.hasNoConversation -> null
                    it.channelId != null -> Conversation.Topic(it.channelId, it.topic)
                    else -> Conversation.Direct.of(it.userIds, this@DraftStore.account.userId)
                },
                it.text,
                Instant.ofEpochMilli(it.updatedAt),
            )
        }
        return copy(all = all + drafts, isLoaded = true)
    }

    @Volatile private var editing: MessageEdits? = null

    /** Has [session] go on with the edits from when the account was last in use. Before any screen shows it. */
    fun resumeEdits(session: ZulipSession) {
        val left = unfinished.remove(account).orEmpty()
        for (one in left) resumed[one.edit.id] = one.markdown
        session.edits.resume(left.map { it.edit })
        editing = session.edits
    }

    private fun leaveEdits() {
        // One that has no text yet has nothing to lose.
        val left = editing?.all?.value.orEmpty().filter { !it.isSaved && it.source != null }.map {
            UnfinishedEdit(it.copy(isSaving = false), edits[it.id]?.markdown ?: resumed[it.id] ?: it.source.orEmpty())
        }
        editing = null
        if (left.isNotEmpty()) unfinished[account] = left
    }

    /** Follows the messages being sent by [session], and saves every change. Runs until cancelled. */
    suspend fun keep(session: ZulipSession): Unit = coroutineScope {
        launch { uploads.finished.collect { file -> change { it.withFile(file) } } }
        launch { session.outgoing.collect { outgoing -> change { it.following(outgoing) } } }
        launch {
            _drafts.collect {
                delay(SAVE_AFTER) // the changes in the meantime go with it
                write()
            }
        }
        launch {
            isVisible.collect { if (!it) write() }
        }
    }

    /** Drafts that waited for [file] have its link. */
    private fun Drafts.withFile(file: AttachedFile): Drafts = all.fold(this) { drafts, draft ->
        val place = FileUploads.pendingIn(draft.text).find { it.second == file.id } ?: return@fold drafts
        drafts.with(draft.copy(text = draft.text.replaceRange(place.first, file.markdown)))
    }

    /** Saves now, rather than in a moment. */
    fun saveNow() {
        appScope.launch { write() }
    }

    /** Writes the file only if it would change. */
    private suspend fun write() {
        try {
            store.updateData { saved ->
                val now = _drafts.updateAndGet { if (it.account == null) it else it.loaded(saved) }
                val account = now.account ?: return@updateData saved
                val drafts = now.all.map { it.toStored() }
                when {
                    drafts == saved.accounts[account].orEmpty() -> saved
                    drafts.isEmpty() -> StoredDrafts(saved.accounts - account)
                    else -> StoredDrafts(saved.accounts + (account to drafts))
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't save the drafts", e)
        }
    }

    /** The login is over. Its drafts stay on the phone for the next one, until [DraftStores.delete]. */
    suspend fun close() {
        write()
        leaveEdits()
        _drafts.value = Drafts()
        uploads.close()
        rendered.evictAll()
        opening = null
        unscheduled = null
        uncertain.clear()
        writings.value = emptyMap()
        edits.clear()
        resumed.clear()
        focusOnEditOf = null
    }

    /**
     * Keeps [text] in the draft [id], or in a new one for [conversation], and returns its ID. As in
     * the web app (drafts.ts update_draft), a new draft needs more than two characters, one you
     * have can get shorter, and one left empty is deleted. Without a [conversation], that's still to be chosen. The
     * conversation opens with the draft that has the latest time, [at] for a new one.
     */
    fun save(id: String?, conversation: Conversation?, text: String, evenShort: Boolean = false, at: Instant = Instant.now()): String? {
        val newId = UUID.randomUUID().toString()
        var savedId: String? = null
        change { now ->
            val old = id?.let(now::find)
            savedId = null
            when {
                old != null && old.text == text -> {
                    savedId = old.id
                    now
                }

                text.isBlank() -> if (old == null) now else now.without(setOf(old.id))

                old != null -> {
                    savedId = old.id
                    now.with(old.copy(text = text, updatedAt = Instant.now()))
                }

                !evenShort && !isSavable(text) -> now

                else -> {
                    savedId = newId
                    now.with(Draft(newId, conversation, text, at))
                }
            }
        }
        return savedId
    }

    /** The draft [id] is for [conversation] from now on, or for one still to be chosen. */
    fun redirect(id: String, conversation: Conversation?) = change { now ->
        now.find(id)?.takeIf { it.conversation != conversation }?.let { now.with(it.copy(conversation = conversation)) } ?: now
    }

    /** Whether [text] is long enough for a new draft. */
    fun isSavable(text: CharSequence) = text.trim().length >= SHORTEST

    /** Keeps [text] while the message [localId] is on its way with it, hidden unless that fails. [onSent] deletes it. */
    fun send(id: String?, conversation: Conversation, text: String, localId: String) {
        val saved = save(id, conversation, text, evenShort = true) ?: return
        change { now ->
            now.find(saved)?.let { now.with(it.copy(conversation = conversation)).sendingAs(saved, localId) } ?: now
        }
    }

    fun onSent(localId: String) = change { it.sent(localId) }

    private val _topicMoves = MutableSharedFlow<TopicMove>(extraBufferCapacity = 16)

    /** Where topics go, for texts that aren't drafts yet. */
    val topicMoves: SharedFlow<TopicMove> = _topicMoves.asSharedFlow()

    fun onTopicMoved(move: TopicMove) {
        change { it.moved(move) }
        _topicMoves.tryEmit(move)
    }

    /** Whether someone moved the topic of the draft [id], to be told once. */
    fun takeMoved(id: String): Boolean {
        var isMoved = false
        change {
            isMoved = id in it.moved
            if (isMoved) it.copy(moved = it.moved - id) else it
        }
        return isMoved
    }

    /** Deletes them, and returns them for [restore], or else for [forget]. */
    fun delete(ids: Set<String>): List<Draft> {
        val deleted = _drafts.value.all.filter { it.id in ids }
        change { it.without(ids) }
        // They go on if it's restored and opened.
        for (draft in deleted) FileUploads.pendingIn(draft.text).forEach { uploads.pause(it.second) }
        return deleted
    }

    /** The [deleted] ones don't come back, nor do the files they waited for, unless another text has them now. */
    fun forget(deleted: List<Draft>) {
        val used = _drafts.value.all.flatMapTo(HashSet()) { draft -> FileUploads.pendingIn(draft.text).map { it.second } }
        for (draft in deleted) for ((_, id) in FileUploads.pendingIn(draft.text)) if (id !in used) uploads.forget(id)
    }

    /** The draft chosen to go on with. */
    @Volatile private var opening: String? = null

    /** Puts the draft [id] in its conversation's compose box, the next time that opens. */
    fun openLater(id: String) {
        opening = id
    }

    /** The draft [draftId] of a message that was scheduled. With an [error], it may still be. */
    class TakenBack(val draftId: String?, val error: Throwable? = null)

    /** The drafts of messages that may or may not be scheduled any more, by the message's ID. */
    private val uncertain = ConcurrentHashMap<Int, String>()

    /**
     * Has [request] tell the server that [message] isn't to be sent, and keeps it as a draft from before that on: the
     * server's answer can get lost, and the message with it. Only if the message is surely still scheduled there's no draft.
     */
    suspend fun takeBack(message: ScheduledMessage, request: suspend () -> Unit): TakenBack {
        val earlier = uncertain[message.id]?.takeIf { _drafts.value.find(it) != null }
        val id = earlier ?: keep(message)
        val error = try {
            request()
            uncertain -= message.id
            return TakenBack(id)
        } catch (e: IOException) {
            e
        } catch (e: ZulipException) {
            e
        }
        if (earlier != null || id == null) return TakenBack(id, error)
        if (error.meansNotDone) {
            drop(id, message)
            return TakenBack(null, error)
        }
        uncertain[message.id] = id
        return TakenBack(id, error)
    }

    /** Saves [message] as a draft at once, and returns its ID. */
    fun keep(message: ScheduledMessage): String? = save(null, message.conversation, message.content, evenShort = true).also { saveNow() }

    /** Deletes the draft [id] that [message] was kept as, unless you changed it since. */
    fun drop(id: String, message: ScheduledMessage) {
        if (_drafts.value.find(id)?.text == message.content) delete(setOf(id))
    }

    /** The draft of a message that was scheduled, and when it was to be sent. */
    @Volatile private var unscheduled: Pair<String, Instant>? = null

    /** Puts the draft [id] of [message], which isn't scheduled any more, in its conversation's compose box, the next time that opens. */
    fun openUnscheduled(id: String, message: ScheduledMessage) {
        unscheduled = id to message.at
        openLater(id)
    }

    /** When the draft [id] was to be sent, if it was scheduled, once. */
    fun takeUnscheduled(id: String): Instant? = unscheduled?.takeIf { it.first == id }?.second?.also { unscheduled = null }

    /** The draft to open in [conversation], once. */
    fun takeOpening(conversation: Conversation): Draft? =
        opening?.let(_drafts.value::find)?.takeIf { it.conversation == conversation }?.also { opening = null }

    private val writings = MutableStateFlow<Map<Conversation, String>>(emptyMap())

    /**
     * Opens the keyboard in [conversation]'s compose box, with [mention] added where the cursor is, at
     * once if the conversation is on screen, or else the next time it is.
     */
    fun writeIn(conversation: Conversation, mention: String = "") = writings.update { it + (conversation to mention) }

    /** What [writeIn] was given for [conversation], each once. */
    fun writingsIn(conversation: Conversation): Flow<String> = writings.mapNotNull { it[conversation] }
        .onEach { writings.update { all -> all - conversation } }

    private val edits = ConcurrentHashMap<Long, MessageText>()

    /** The texts of edits that no screen has shown since [resumeEdits]. */
    private val resumed = ConcurrentHashMap<Long, String>()

    /** What you typed in [edit], which starts as the message's Markdown, with the emoji of [emojiNames]. Every screen with the edit shares it. */
    fun editText(edit: MessageEdit, emojiNames: () -> Map<String, Emoji>): MessageText {
        val source = edit.source ?: return MessageText(uploads)
        return edits.getOrPut(edit.id) { MessageText(uploads, resumed[edit.id] ?: source, emojiNames) }
    }

    /** Whether giving up [edit] loses nothing. */
    fun isUnchanged(edit: MessageEdit): Boolean {
        val source = edit.source ?: return true
        val text = edits[edit.id]?.markdown ?: resumed[edit.id] ?: return true
        return MessageEdits.isSame(text, source)
    }

    /** Forgets the text of all edits but [open], which are over. */
    fun keepEdits(open: List<MessageEdit>) {
        val ids = open.mapTo(HashSet()) { it.id }
        for (id in edits.keys - ids) edits.remove(id)?.shownFiles?.forEach { uploads.forget(it.second) }
        for (id in resumed.keys - ids) resumed.remove(id)?.let(FileUploads::pendingIn)?.forEach { uploads.forget(it.second) }
    }

    /** The message you just chose to edit, whose text gets the keyboard once it shows. */
    @Volatile private var focusOnEditOf: Long? = null

    fun focusOnEdit(message: Message) {
        focusOnEditOf = message.id
    }

    /** Whether to open the keyboard for [edit], once. */
    fun takeEditFocus(edit: MessageEdit): Boolean = (focusOnEditOf == edit.message.id).also { if (it) focusOnEditOf = null }

    companion object {
        /** Where they're kept. */
        fun file(context: Context): File = context.dataStoreFile("drafts.json")

        /** What the file has with [drafts] in it. */
        internal fun encode(drafts: StoredDrafts): ByteArray = StoredDraftsSerializer.encode(drafts)

        private const val TAG = "DraftStore"

        /** One more than drafts.ts MINIMUM_MESSAGE_LENGTH_TO_SAVE_DRAFT, which a draft has to exceed. */
        private const val SHORTEST = 3
        private val SAVE_AFTER = 200.milliseconds
    }
}
