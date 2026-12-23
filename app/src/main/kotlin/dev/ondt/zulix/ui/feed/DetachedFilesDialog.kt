package dev.ondt.zulix.ui.feed

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.RequestError

/**
 * Offers to delete the files that an edit took out of the last message they were in, as the web
 * app's suggest_delete_detached_attachments (attachments_ui.ts). Files that couldn't be deleted stay listed.
 */
@Composable
fun DetachedFilesDialog(viewModel: FeedViewModel, realm: RealmState) {
    val files by viewModel.detachedFiles.collectAsStateWithLifecycle()
    if (files.isEmpty()) return
    val request = viewModel.detachedFilesRequest
    val hasHistory = realm.messageRules.editHistory != EditHistoryVisibility.NONE
    ConfirmDialog(
        stringResource(R.string.detached_title),
        stringResource(R.string.detached_delete),
        viewModel::deleteDetachedFiles,
        onDismiss = { if (!request.isRunning) viewModel.keepDetachedFiles() },
        isDestructive = true,
        isBusy = request.isRunning,
        dismiss = stringResource(R.string.detached_keep),
    ) {
        Text(stringResource(if (hasHistory) R.string.detached_text_history else R.string.detached_text))
        files.forEach { Text("• ${it.name}") }
        if (request.error != null) RequestError(stringResource(R.string.detached_failed))
    }
}
