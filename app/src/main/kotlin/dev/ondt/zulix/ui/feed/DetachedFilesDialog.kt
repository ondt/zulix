package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Offers to delete the files that an edit took out of the last message they were in, as the web
 * app's suggest_delete_detached_attachments (attachments_ui.ts). Files that couldn't be deleted stay listed.
 */
@Composable
fun DetachedFilesDialog(viewModel: FeedViewModel, realm: RealmState) {
    val files by viewModel.detachedFiles.collectAsStateWithLifecycle()
    if (files.isEmpty()) return
    var isDeleting by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val hasHistory = realm.messageRules.editHistory != EditHistoryVisibility.NONE
    AlertDialog(
        onDismissRequest = { if (!isDeleting) viewModel.keepDetachedFiles() },
        title = { Text(stringResource(R.string.detached_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (hasHistory) R.string.detached_text_history else R.string.detached_text))
                files.forEach { Text("• ${it.name}") }
                if (hasFailed) {
                    Text(
                        stringResource(R.string.detached_failed),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = ZulixTheme.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    scope.launch {
                        isDeleting = true
                        hasFailed = false
                        try {
                            viewModel.deleteDetachedFiles()
                        } catch (_: IOException) {
                            hasFailed = true
                        } catch (_: ZulipException) {
                            hasFailed = true
                        } finally {
                            isDeleting = false
                        }
                    }
                },
                enabled = !isDeleting,
                colors = ButtonDefaults.textButtonColors(contentColor = ZulixTheme.colors.error),
            ) { Text(stringResource(R.string.detached_delete)) }
        },
        dismissButton = {
            TextButton(viewModel::keepDetachedFiles, enabled = !isDeleting) { Text(stringResource(R.string.detached_keep)) }
        },
    )
}
