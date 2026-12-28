package dev.ondt.zulix.ui.drafts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Draft
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.compose.SendToForm
import dev.ondt.zulix.ui.compose.SendToForms
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
class DraftsViewModel @Inject constructor(shown: ShownLogin, private val sendToForms: SendToForms, unfinished: UnfinishedForms) :
    ViewModel() {
    private val login = shown.get()
    private val store = login.drafts
    private val forms = unfinished.of(login.account)
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    /** Newest first. */
    val drafts: StateFlow<List<Draft>> = store.drafts.map { it.listed }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), store.drafts.value.listed)

    /** Whether those saved earlier are among [drafts]. */
    val isLoaded: StateFlow<Boolean> = store.drafts.map { it.isLoaded }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), store.drafts.value.isLoaded)

    /** What [render] made of [text] before, or null. */
    fun rendered(text: String): MessageContent? = store.rendered[text]

    private val requests = HashMap<String, Deferred<MessageContent?>>()

    /**
     * [text] as the message would look, or null if that's how it's written, or while the server
     * can't say. The web app renders most drafts itself and asks the server for the rest
     * (drafts_overlay_ui.ts fetch_server_rendered_drafts); Zulix's own Markdown
     * ([dev.ondt.zulix.core.content.renderLocally]) has no previews or math, so here the server does it all.
     */
    suspend fun render(text: String): MessageContent? {
        if (!FORMATTED.containsMatchIn(text)) return null
        return rendered(text) ?: requests.getOrPut(text) {
            viewModelScope.async { request(text) }.also { it.invokeOnCompletion { _ -> viewModelScope.launch { requests -= text } } }
        }.await()
    }

    private suspend fun request(text: String): MessageContent? = try {
        val html = session.api.render(text)
        val content = withContext(Dispatchers.Default) { parseMessageContent(html) }
        // A picture just uploaded has no small one yet. The next time it may.
        if ("image-loading-placeholder" !in html) store.rendered.put(text, content)
        content
    } catch (_: IOException) {
        null
    } catch (_: ZulipException) {
        null
    }

    /** The sheet that asks where a draft goes whose conversation isn't there. */
    var sendTo by mutableStateOf<SendToForm?>(null)

    /** Asks where [draft] goes, and then calls [onOpen] to go on with it there. */
    fun chooseConversation(draft: Draft, onOpen: (Conversation) -> Unit) {
        sendTo?.close()
        val topic = (draft.conversation as? Conversation.Topic)?.topic.orEmpty()
        sendTo = sendToForms.create(login, viewModelScope, forms, "draft ${draft.id}", topic = topic) {
            store.redirect(draft.id, it)
            openLater(draft)
            onOpen(it)
        }
    }

    fun openLater(draft: Draft) = store.openLater(draft.id)
    fun delete(ids: Set<String>): List<Draft> = store.delete(ids)
    fun forget(drafts: List<Draft>) = store.forget(drafts)

    private companion object {
        /** Anything but words with ordinary punctuation, a dot inside a word (a link), or an indented line (code). */
        val FORMATTED = Regex("""[^\p{L}\p{M}\s.,!?'"()]|\p{L}\.\p{L}|(?m:^[ \t]{2,}\S)""")
    }
}
