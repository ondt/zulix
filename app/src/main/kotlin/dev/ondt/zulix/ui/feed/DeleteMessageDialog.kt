package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.components.RequestButton
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.home.loadingSemantics

/**
 * Asks before [message] is deleted, in the web app's words (message_delete.ts delete_message), and
 * stays until the server has done it. The message itself goes with the server's event. If it's
 * gone already, the server says so here.
 */
@Composable
fun DeleteMessageDialog(message: Message, request: ServerRequest, viewModel: FeedViewModel, onDismiss: () -> Unit) {
    fun close() {
        request.close()
        onDismiss()
    }

    LaunchedEffect(request.isDone) { if (request.isDone) close() }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(stringResource(R.string.delete_message_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.delete_message_text))
                request.error?.let { RequestError(stringResource(R.string.delete_message_failed, errorMessage(it))) }
            }
        },
        confirmButton = {
            RequestButton(
                stringResource(R.string.delete),
                request.isRunning,
                { request.start { viewModel.delete(message) } },
                color = MaterialTheme.colorScheme.error,
            )
        },
        dismissButton = { TextButton(::close, enabled = !request.isRunning) { Text(stringResource(R.string.cancel)) } },
    )
}
