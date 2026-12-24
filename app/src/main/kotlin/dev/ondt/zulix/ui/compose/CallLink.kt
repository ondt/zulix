package dev.ondt.zulix.ui.compose

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.FileLink
import dev.ondt.zulix.core.model.CallProvider
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** A link to a call that the server is making, for the text it was asked for in. */
@Stable
internal class CallLink(
    private val provider: CallProvider,
    private val isVoice: Boolean,
    private val place: String,
    val again: () -> Unit,
) {
    /** Why there's none. */
    var error by mutableStateOf<Throwable?>(null)
        private set

    private var job: Job? = null

    fun make(api: ZulipApi, scope: CoroutineScope, onMade: (String) -> Unit) {
        job = scope.launch {
            try {
                onMade(api.createCall(provider, isVoice, place))
            } catch (e: IOException) {
                error = e
            } catch (e: ZulipException) {
                error = e
            }
        }
    }

    /** It isn't wanted any more. A call that nobody has the link to does nothing. */
    fun cancel() {
        job?.cancel()
    }

    val name get() = provider.title
}

/** Adds a link to a new call to [text], as the web app does (compose_call_ui.ts). [to] is where the message goes. */
internal fun addCall(
    text: MessageText,
    isVoice: Boolean,
    to: Conversation?,
    realm: RealmState,
    parts: MessageBoxParts,
    resources: Resources,
) {
    val provider = realm.calls.provider ?: return
    val label = resources.getString(if (isVoice) R.string.call_join_voice else R.string.call_join_video)
    fun add(url: String) = text.insertLines(FileLink(label, url, isShown = false).markdown)
    text.dropCall()
    if (provider == CallProvider.JITSI) {
        realm.calls.newJitsiCall(isVoice)?.let(::add)
        return
    }
    // A conversation with yourself has no name for others.
    val place = if (to == null || (to as? Conversation.Direct)?.otherUserIds?.isEmpty() == true) "" else composeTarget(to, realm)
    val call = CallLink(provider, isVoice, place) { addCall(text, isVoice, to, realm, parts, resources) }
    text.call = call
    call.make(parts.api, parts.scope) { url ->
        text.call = null
        add(url)
    }
}

/** What there is to say about the link to a call that [text] waits for. [email] is your account's. */
@Composable
internal fun callNotice(text: MessageText, email: String): Notice? {
    val call = text.call ?: return null
    val error = call.error ?: return Notice(
        call,
        Notice.Kind.NEWS,
        R.drawable.ic_symbol_call,
        AnnotatedString(stringResource(R.string.call_making, call.name)),
        isBusy = true,
        onClose = text::dropCall,
    )
    val open = LocalContentEnvironment.current.onOpenLink
    val again = stringResource(R.string.retry) to call.again
    val code = (error as? ZulipException)?.code
    val (said, actions) = when (code) {
        // Its login ends in the browser's own session of the web app, which Zulix has no part in.
        ZulipException.NO_CALL_ACCOUNT ->
            AnnotatedString(stringResource(R.string.call_no_account, call.name)) to
                listOf(stringResource(R.string.call_open_web) to { open("/") }, again)

        ZulipException.UNKNOWN_ZOOM_USER -> stringResource(R.string.call_unknown_zoom_user, email).withBold(email) to emptyList()

        else -> AnnotatedString(stringResource(R.string.call_failed, errorMessage(error))) to listOf(again)
    }
    return Notice(call to code, Notice.Kind.ERROR, R.drawable.ic_symbol_error, said, actions, onClose = text::dropCall)
}
