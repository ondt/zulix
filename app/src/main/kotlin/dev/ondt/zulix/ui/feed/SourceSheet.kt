package dev.ondt.zulix.ui.feed

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import dev.ondt.zulix.ui.theme.messageTextStyle
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The Markdown a message was written in, to read, select or copy, for a message you can't edit. The
 * web app shows it in a read-only edit form (message_edit.ts edit_message), whose copy button
 * closes it too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceSheet(source: ServerContent<String>, copy: suspend (String) -> Unit, onDismiss: () -> Unit) {
    fun dismiss() {
        source.close()
        onDismiss()
    }
    val sheet = rememberFullSheetState()
    val scope = rememberCoroutineScope()
    fun close(first: suspend () -> Unit = {}) {
        scope.launch {
            first()
            sheet.hide()
            dismiss()
        }
    }
    AppBottomSheet(::dismiss, sheet) {
        Text(
            stringResource(R.string.source_title),
            Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = ZulixTheme.colors.textStrong,
        )
        HorizontalDivider(color = ZulixTheme.colors.divider)
        // The buttons keep their place below a long text, which scrolls.
        // The sheet grows smoothly to its height as it comes in.
        Box(Modifier.weight(1f, fill = false).animateContentSize()) {
            ServerContentView(source, Modifier.fillMaxWidth().heightIn(min = 96.dp), isCompact = true) { text ->
                SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text,
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        style = messageTextStyle,
                        color = ZulixTheme.colors.text,
                    )
                }
            }
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton({ close() }) { Text(stringResource(R.string.close)) }
            source.value?.let { text ->
                Button({ close { copy(text) } }, colors = filledButtonColors()) { Text(stringResource(R.string.source_copy)) }
            }
        }
    }
}
