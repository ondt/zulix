package dev.ondt.zulix.ui.feed

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.errorMessage

/**
 * Asks before [message] is deleted, in the web app's words (message_delete.ts delete_message), and
 * stays until the server has done it. The message itself goes with the server's event. If it's
 * gone already, the server says so here.
 */
@Composable
fun DeleteMessageDialog(message: Message, request: ServerRequest, viewModel: FeedViewModel, onDeleted: () -> Unit, onDismiss: () -> Unit) {
    fun close() {
        request.close()
        onDismiss()
    }

    LaunchedEffect(request.isDone) {
        if (request.isDone) {
            onDeleted()
            close()
        }
    }

    QuestionDialog(
        Question.DELETE_MESSAGE,
        stringResource(R.string.delete_message_title),
        stringResource(R.string.delete),
        { request.start { viewModel.delete(message) } },
        ::close,
        isDestructive = true,
        isBusy = request.isRunning,
        hasFailed = request.error != null,
    ) {
        Text(stringResource(R.string.delete_message_text))
        request.error?.let { RequestError(stringResource(R.string.delete_message_failed, errorMessage(it))) }
    }
}
