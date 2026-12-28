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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

    /** The page to open in the browser, whose account has to be connected first. */
    var connectAt by mutableStateOf<String?>(null)
        private set

    private var job: Job? = null

    /** Makes it at once, or as soon as the server tells that the account for it is connected. */
    fun make(api: ZulipApi, realm: StateFlow<RealmState?>, scope: CoroutineScope, onMade: (String) -> Unit) {
        val needsAccount = realm.map { it?.calls?.needsAccount(provider) != false }
        job = scope.launch {
            try {
                if (needsAccount.first()) connect(needsAccount)
                val url = try {
                    api.createCall(provider, isVoice, place)
                } catch (e: ZulipException) {
                    if (e.code != ZulipException.NO_CALL_ACCOUNT || provider.slug == null) throw e
                    // The provider doesn't take the connection any more. The event that says so may still be on its way.
                    connect(needsAccount.dropWhile { !it })
                    api.createCall(provider, isVoice, place)
                }
                onMade(url)
            } catch (e: IOException) {
                error = e
            } catch (e: ZulipException) {
                error = e
            }
        }
    }

    private suspend fun connect(needsAccount: Flow<Boolean>) {
        connectAt = provider.connectPath
        needsAccount.first { !it }
        connectAt = null
    }

    /** It isn't wanted any more. A call that nobody has the link to does nothing. */
    fun cancel() {
        job?.cancel()
    }

    val name get() = provider.title
    val isGoogle get() = provider == CallProvider.GOOGLE_MEET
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
    call.make(parts.api, parts.realm, parts.scope) { url ->
        text.call = null
        add(url)
    }
}

/** What there is to say about the link to a call that [text] waits for. [email] is your account's. */
@Composable
internal fun callNotice(text: MessageText, email: String, isGoogleInternal: Boolean): Notice? {
    val call = text.call ?: return null
    val open = LocalContentEnvironment.current.onOpenLink
    call.connectAt?.let { page ->
        // The provider's login ends in the browser's own session of the web app, which Zulix has no part in.
        val said = stringResource(R.string.call_no_account, call.name)
        val restricted = if (call.isGoogle && isGoogleInternal) "\n" + stringResource(R.string.call_google_internal) else ""
        return Notice(
            call to page,
            Notice.Kind.NEWS,
            R.drawable.ic_symbol_call,
            AnnotatedString(said + restricted),
            listOf(stringResource(R.string.call_connect) to { open(page) }),
            onClose = text::dropCall,
        )
    }
    val error = call.error ?: return Notice(
        call,
        Notice.Kind.NEWS,
        R.drawable.ic_symbol_call,
        AnnotatedString(stringResource(R.string.call_making, call.name)),
        isBusy = true,
        onClose = text::dropCall,
    )
    val again = stringResource(R.string.retry) to call.again
    val code = (error as? ZulipException)?.code
    val (said, actions) = when (code) {
        ZulipException.UNKNOWN_ZOOM_USER -> stringResource(R.string.call_unknown_zoom_user, email).withBold(email) to emptyList()
        else -> AnnotatedString(stringResource(R.string.call_failed, errorMessage(error))) to listOf(again)
    }
    return Notice(call to code, Notice.Kind.ERROR, R.drawable.ic_symbol_error, said, actions, onClose = text::dropCall)
}
