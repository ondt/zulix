package dev.ondt.zulix.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.data.LoginException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * What a button asks of the server, one request at a time, and how that goes: for a dialog, a
 * sheet or a form that changes something and waits for the answer. For something to show that has
 * to be fetched, there's [ServerContent]. A change that shows before the server has it is the
 * session's to send, and needs neither.
 *
 * Make it in a view model, with its [scope], next to what's typed. Then it goes on while the
 * screen turns. Once started it's always finished, also when the dialog or the screen is left. If it
 * fails after that, [onFailedUnseen] has to tell, as [dev.ondt.zulix.ui.UnseenFailures] does for every
 * request it makes. [RequestButton] and [RequestError] show it.
 */
@Stable
class ServerRequest(private val scope: CoroutineScope, private val onFailedUnseen: (Throwable) -> Unit) {
    var isRunning by mutableStateOf(false)
        private set

    /** Why the last try failed, until the next one. */
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** The server did it, so the dialog should close. Nothing starts anymore, unless you [reset] it. */
    var isDone by mutableStateOf(false)
        private set

    private var isClosed = false
    private var running: Job? = null

    /** Asks with [request], unless it's asking already. */
    fun start(request: suspend () -> Unit) {
        if (isRunning || isDone) return
        isRunning = true
        error = null
        // Not the scope's, so it only ends with [cancel].
        val job = Job().also { running = it }
        scope.launch {
            try {
                withContext(job) { request() }
                isDone = true
            } catch (e: IOException) {
                fail(e)
            } catch (e: ZulipException) {
                fail(e)
            } catch (e: LoginException) {
                fail(e)
            } finally {
                isRunning = false
            }
        }
    }

    // The scope ends with the view model, and so with its screen.
    private fun fail(e: Throwable) = if (isClosed || !scope.isActive) onFailedUnseen(e) else error = e

    /** Stops the request that's running. The server may have done it already. */
    fun cancel() {
        running?.cancel()
    }

    /** Forgets how the last request went, for a button that stays and can be used again. One that's running goes on. */
    fun reset() {
        error = null
        isDone = false
    }

    /** The dialog is closing for good. */
    fun close() {
        isClosed = true
    }
}

/** Why a request failed, near its button. TalkBack reads it as it comes. */
@Composable
fun RequestError(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) =
    RequestError(AnnotatedString(text), modifier, style)

@Composable
fun RequestError(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    channels: List<NameInText> = emptyList(),
) = TextWithNames(text, channels, modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style)

/** [RequestError] for a form with its button in the top bar. It goes below what scrolls, so it's in view wherever you are and moves nothing. */
@Composable
fun RequestErrorBanner(text: String) = RequestErrorBanner(AnnotatedString(text))

@Composable
fun RequestErrorBanner(text: AnnotatedString, channels: List<NameInText> = emptyList()) = RequestError(
    text,
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 16.dp, vertical = 12.dp),
    channels = channels,
)
