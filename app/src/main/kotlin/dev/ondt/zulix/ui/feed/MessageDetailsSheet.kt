package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.store.StoredMessage
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.theme.SourceCode
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * What the app knows about [message], for reporting one that looks wrong: its IDs, flags and times,
 * and its HTML as the server sent it, which the app keeps. [load] finds it among the saved messages,
 * which alone know when it was edited or moved. Everything is one text, so that what's copied is
 * what shows. It's in English and in UTC, for whoever gets the report.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailsSheet(
    message: Message,
    load: suspend (Message) -> StoredMessage?,
    copy: suspend (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val text by produceState(details(message, null), message) { load(message)?.let { value = details(message, it) } }
    val sheet = rememberFullSheetState()
    val scope = rememberCoroutineScope()
    fun close(first: suspend () -> Unit = {}) {
        scope.launch {
            first()
            sheet.hide()
            onDismiss()
        }
    }
    AppBottomSheet(onDismiss, sheet) {
        Text(
            stringResource(R.string.message_details),
            Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = ZulixTheme.colors.textStrong,
        )
        HorizontalDivider(color = ZulixTheme.colors.divider)
        // The buttons keep their place below a long text, which scrolls.
        Column(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    remember(text) { text.withTopicCheck((message.conversation as? Conversation.Topic)?.topic) },
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = SourceCode),
                    color = ZulixTheme.colors.text,
                )
            }
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton({ close() }) { Text(stringResource(R.string.close)) }
            Button({ close { copy(text) } }, colors = filledButtonColors()) { Text(stringResource(R.string.source_copy)) }
        }
    }
}

private fun details(message: Message, saved: StoredMessage?): String = buildString {
    appendLine("Message: ${message.id}")
    appendLine("Sender: ${message.senderId}")
    when (val conversation = message.conversation) {
        is Conversation.Topic -> {
            appendLine("Channel: ${conversation.channelId}")
            appendLine("Topic: ${conversation.topic.ifEmpty { "(general chat)" }}")
        }

        is Conversation.Direct -> appendLine("Direct, with: ${conversation.otherUserIds.joinToString().ifEmpty { "(yourself)" }}")
    }
    appendLine("Flags: ${message.flags.sorted().joinToString().ifEmpty { "(none)" }}")
    appendLine("Sent: ${message.sentAt}")
    appendLine("Edited: ${saved?.editedAt?.let(Instant::ofEpochSecond) ?: if (message.isEdited) "yes" else "no"}")
    appendLine("Moved: ${saved?.movedAt?.let(Instant::ofEpochSecond) ?: if (message.isMoved) "yes" else "no"}")
    appendLine("Saved on this phone: ${if (saved != null) "yes" else "no"}")
    appendLine()
    append(message.html)
}
