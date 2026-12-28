package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetButtons
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.growingLater
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.theme.messageTextStyle

/** The [summary] of the last messages in [topic], as the web app's dialog (message_summary.ts). [onMarkRead] is null if all are read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicSummarySheet(
    topic: Conversation.Topic,
    realm: RealmState,
    summary: ServerContent<MessageContent>,
    onMarkRead: (() -> Unit)?,
    onDismiss: () -> Unit,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), stringResource(R.string.topic_summary)) {
    val close = rememberSheetCloser()
    SheetTitle { modifier ->
        ConversationPath(topic, realm, modifier, maxLines = Int.MAX_VALUE, MaterialTheme.typography.titleLarge)
    }
    Box(Modifier.weight(1f, fill = false).growingLater()) {
        ServerContentView(summary, Modifier.fillMaxWidth().heightIn(min = 96.dp), isCompact = true) { content ->
            Column(
                Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(horizontal = SheetMargin).padding(bottom = 16.dp),
            ) {
                val style = messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalTextStyle provides style) { MessageContentView(content) }
                Text(
                    stringResource(R.string.topic_summary_note),
                    Modifier.padding(top = 16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (onMarkRead != null && summary.value != null) {
        SheetButtons { MainButton(stringResource(R.string.mark_all_read), { close(onMarkRead) }) }
    }
}
