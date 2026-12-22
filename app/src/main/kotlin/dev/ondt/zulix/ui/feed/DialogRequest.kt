package dev.ondt.zulix.ui.feed

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.ondt.zulix.core.api.ZulipException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * What a dialog of a message action asks of the server, and how that goes. It goes on while the
 * screen turns, and also when the dialog is closed meanwhile, but then [onFailedUnseen] has to
 * tell about an error.
 */
@Stable
class DialogRequest(private val scope: CoroutineScope, private val onFailedUnseen: (Throwable) -> Unit) {
    var isRunning by mutableStateOf(false)
        private set

    /** Why the last try failed, until the next one. */
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** The server did it, so the dialog should close. */
    var isDone by mutableStateOf(false)
        private set

    private var isClosed = false

    /** Asks with [request], unless it's asking already. */
    fun start(request: suspend () -> Unit) {
        if (isRunning || isDone) return
        isRunning = true
        error = null
        scope.launch {
            try {
                request()
                isDone = true
            } catch (e: IOException) {
                fail(e)
            } catch (e: ZulipException) {
                fail(e)
            } finally {
                isRunning = false
            }
        }
    }

    private fun fail(e: Throwable) = if (isClosed) onFailedUnseen(e) else error = e

    /** The dialog is closing for good. */
    fun close() {
        isClosed = true
    }
}
