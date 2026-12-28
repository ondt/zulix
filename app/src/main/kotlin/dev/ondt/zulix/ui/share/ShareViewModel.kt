package dev.ondt.zulix.ui.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.compose.insertLines
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.data.Organizations
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.compose.SendToForm
import dev.ondt.zulix.ui.compose.SendToForms
import dev.ondt.zulix.ui.compose.uploadLimit
import dev.ondt.zulix.ui.isZulipLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** What another app shared, until it's a draft in the conversation chosen for it. */
@HiltViewModel
class ShareViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val saved: SavedStateHandle,
    private val sessions: SessionManager,
    organizations: Organizations,
    private val sendToForms: SendToForms,
    private val unfinished: UnfinishedForms,
    private val notifications: MessageNotifications,
) : ViewModel() {
    val organizations: StateFlow<OrganizationList?> = organizations.list

    /** Where [form] asks about: the login that gets the files, and no other. */
    class Target(val login: SessionState.LoggedIn, val form: SendToForm)

    /** Null until it's read. */
    var shared by mutableStateOf<Shared?>(null)
        private set

    /** Null while the organization's session starts. */
    var target by mutableStateOf<Target?>(null)
        private set

    /** Opens the conversation with everything in it. */
    var opening by mutableStateOf<Intent?>(null)
        private set

    /** The one chosen in Android's share sheet already, until it opens or turns out not to take this. */
    var chosen by mutableStateOf<Conversation?>(null)
        private set

    /** Whether there's something to ask or to wait for. A chosen conversation usually opens before that. */
    var isShown by mutableStateOf(false)
        private set

    private var intent: Intent? = null
    private var reading: Job? = null
    private var aiming: Job? = null

    /**
     * The organization it goes to: the open one unless another was chosen. Null if none is logged in. While that isn't known
     * yet, [OrganizationList] isn't either.
     */
    val account: StateFlow<AccountKey?> =
        combine(this.organizations.filterNotNull(), saved.getStateFlow<String?>(ACCOUNT, null)) { list, id ->
            val usable = list.all.filterNot { it.hasEnded }
            (usable.find { it.key.id == id } ?: usable.find { it.key == list.open } ?: usable.maxByOrNull { it.openedAt })?.key
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            @OptIn(ExperimentalCoroutinesApi::class)
            account.flatMapLatest { key -> key?.let { sessions.sessions.state(it) } ?: emptyFlow() }.collect { state ->
                show(state as? SessionState.LoggedIn)
            }
        }
    }

    private fun show(login: SessionState.LoggedIn?) {
        target?.form?.close()
        target = login?.let {
            // What's typed goes with this share only.
            val form =
                sendToForms.create(it, viewModelScope, unfinished.of(it.account), "share ${saved.get<String>(SHARE)}") { conversation ->
                    deliver(it, conversation)
                }
            Target(it, form)
        }
    }

    /** Whether there's nothing yet, as after Android stopped the app. */
    val isNew get() = intent == null

    /** What's in [intent] takes the place of what was shared before. [isAgain] after Android stopped the app. */
    fun take(intent: Intent, isAgain: Boolean = false) {
        this.intent = intent
        shared = null
        opening = null
        if (!isAgain || saved.get<String>(SHARE) == null) {
            saved[SHARE] = UUID.randomUUID().toString()
            saved[ACCOUNT] = null
        }
        target?.login?.let(::show)
        reading?.cancel()
        reading = viewModelScope.launch { shared = withContext(Dispatchers.IO) { Shared.read(context, intent) } }
        aiming?.cancel()
        chosen = null
        val shortcut = intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)
        isShown = shortcut == null
        aiming = shortcut?.let { viewModelScope.launch { openTarget(it) } }
    }

    /** Opens the conversation of [shortcut] with it. The sheet asks instead if it can't go there. */
    private suspend fun openTarget(shortcut: String) = coroutineScope {
        val patience = launch {
            delay(PATIENCE)
            isShown = true
        }
        val (account, conversation) = withContext(Dispatchers.IO) { notifications.shareTarget(shortcut) } ?: (null to null)
        val isUsable = organizations.filterNotNull().first().all.any { it.key == account && !it.hasEnded }
        if (account != null && conversation != null && isUsable) {
            chosen = conversation
            saved[ACCOUNT] = account.id
            val login = snapshotFlow { target?.login }.filterNotNull().first { it.account.key == account }
            val realm = login.session.state.filterNotNull().first()
            val shared = snapshotFlow { shared }.filterNotNull().first()
            login.drafts.drafts.first { it.account != null }
            val takesIt = !shared.isEmpty && shared.leftOut == 0 && (shared.files.isEmpty() || realm.uploadLimit > 0)
            if (takesIt && realm.canWriteIn(conversation)) deliver(login, conversation)
        }
        patience.cancel()
        chosen = null
        isShown = isShown || opening == null
    }

    fun choose(account: AccountKey) {
        if (account == this.account.value) return
        aiming?.cancel()
        chosen = null
        // Nothing can be chosen in the one before any more.
        show(null)
        saved[ACCOUNT] = account.id
    }

    /** Which login the shared address leads into, if it's a link that Zulix opens there: the chosen one if several do. */
    fun ownerOfLink(organizations: OrganizationList): Account? {
        val link = shared?.address ?: return null
        val all = organizations.all.filter { !it.hasEnded && isZulipLink(link, it.realmUrl) }
        return all.find { it.key == account.value } ?: all.maxByOrNull { it.openedAt }
    }

    /** Opens the shared link in Zulix instead of sending it. */
    fun openLink(owner: Account) {
        val link = shared?.address ?: return
        if (opening == null) opening = notifications.linkIntent(ShortcutOwner(owner), link)
    }

    suspend fun awaitLogin() {
        account.filterNotNull().map { it.id }.distinctUntilChanged().first()
    }

    /**
     * Makes a draft of it in [conversation], which opens with that. A draft that's there already stays beside it. The files
     * start uploading at once, which goes on without this screen.
     */
    private fun deliver(login: SessionState.LoggedIn, conversation: Conversation) {
        val shared = shared ?: return
        val realm = login.session.state.value ?: return
        val drafts = login.drafts
        if (opening != null || !drafts.isOpen) return
        val limit = realm.uploadLimit
        val sources = ArrayList<FileSource>()
        // It couldn't be sent as a message.
        val isTextFile = limit > 0 && shared.text.length > realm.maxMessageLength
        if (isTextFile) sources += FileSource.Text(context.getString(R.string.paste_file_name), shared.text)
        if (limit > 0) shared.files.mapTo(sources) { FileSource.Pasted(it, shared.type, permission = shared) }
        val text = if (isTextFile) "" else shared.text
        val files = drafts.uploads.add(sources, limit)
        // As files are put in at the cursor.
        val writing = Writing(text, text.length).let {
            if (files.isEmpty()) it else it.insertLines(files.joinToString("\n") { file -> file.markdown })
        }
        drafts.save(null, conversation, writing.text, evenShort = true)?.let(drafts::openLater)
        drafts.writeIn(conversation)
        drafts.saveNow()
        opening = notifications.sharedIntent(ShortcutOwner(login.account), conversation).also { intent ->
            if (limit <= 0) return@also
            // Files from the internet can take a while to open, and what this activity may read ends with it.
            for (file in shared.files) {
                val item = ClipData.Item(file)
                intent.clipData?.addItem(item) ?: run { intent.clipData = ClipData("", arrayOf("*/*"), item) }
            }
            if (shared.files.isNotEmpty()) intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun onCleared() {
        target?.form?.close()
    }

    private companion object {
        const val ACCOUNT = "account"
        const val SHARE = "share"

        /** How long a chosen conversation may take to open before the sheet says so. */
        val PATIENCE = 700.milliseconds
    }
}
