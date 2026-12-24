package dev.ondt.zulix.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.feed.EmojiChoices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What a view model holds for its message box, besides the text. */
@Stable
class MessageBoxParts(
    val state: MessageBoxState,
    val settings: ComposeSettings,
    val suggestions: SuggestionData,
    val emoji: EmojiChoices,
    /** Has the server format a message. */
    val preview: (String) -> ServerContent<MessageContent>,
    /** Files left the text. It can take them back for a while. */
    val onFilesRemoved: (MessageText, RemovedFiles) -> Unit,
    /** For what goes on without the screen. */
    val scope: CoroutineScope,
)

/** Shows [parts]' box, or the preview of what's written in it. */
@Composable
internal fun MessageBoxOrPreview(
    text: MessageText,
    use: MessageBoxUse,
    parts: MessageBoxParts,
    realm: RealmState,
    focus: FocusRequester,
    header: @Composable () -> Unit = {},
) {
    val state = parts.state
    val preview = state.preview
    val limit = realm.uploadLimit
    FollowFiles(text, limit) { parts.onFilesRemoved(text, it) }
    val addFiles = { files: List<FileSource> -> text.add(files, limit) }
    val headers = @Composable {
        header()
        BoxNotices(text, realm.maxUploadSize, { addFiles(listOf(it)) }, { text.retry(it, limit) }) { huge ->
            val conversion = PasteConversion(realm, huge.pasted, huge.html, text.field.writing, text.uploads.realmUrl)
            parts.scope.launch { text.paste(conversion.await() ?: huge.pasted) }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    var goesOn by remember { mutableStateOf(false) }
    if (preview != null) {
        PreviewBox(
            preview,
            state.isExpanded,
            onEdit = {
                state.preview = null
                goesOn = true
            },
            onBack = { state.preview = null },
            onSend = {
                if (text.hasAllFiles) {
                    state.collapse()
                    keyboard?.hide()
                    use.onSend()
                } else {
                    text.explainFiles()
                }
            },
            use.isSendable,
            use.sendIcon,
            waitsFor = whyNotSendable(text),
            headers,
        )
        return
    }
    val tools by parts.settings.tools.collectAsStateWithLifecycle()
    val entersSend by parts.settings.enterSends.collectAsStateWithLifecycle()
    MessageBox(
        text,
        use,
        state,
        parts.settings,
        tools,
        entersSend,
        realm,
        parts.suggestions,
        parts.emoji,
        focus,
        addFiles,
        header = headers,
    )
    if (goesOn) {
        LaunchedEffect(Unit) {
            focus.requestFocus()
            keyboard?.show()
            goesOn = false
        }
    }
}

/** Why Send doesn't send yet, for TalkBack, or null if it does. */
@Composable
internal fun whyNotSendable(text: MessageText): String? = when {
    text.hasAllFiles -> null
    text.shownFiles.any { it.second.isUnderWay } -> stringResource(R.string.files_uploading_short)
    else -> stringResource(R.string.files_failed_short)
}

/** The box to write a new message in. */
@Composable
fun ComposeBox(
    text: MessageText,
    placeholder: AnnotatedString,
    title: @Composable () -> Unit,
    parts: MessageBoxParts,
    realm: RealmState,
    onSend: (String) -> Unit,
    drafts: Int,
    onOpenDrafts: () -> Unit,
    onOpenHelp: () -> Unit,
    /** Null while there's no draft to keep. */
    onStartNew: (() -> Unit)?,
    focus: FocusRequester,
    /** A message is being fetched to quote here. */
    isQuoting: Boolean = false,
) = MessageBoxOrPreview(
    text,
    MessageBoxUse(
        label = placeholder.text,
        placeholder = placeholder,
        title = title,
        onSend = {
            onSend(text.markdown.trim())
            text.show("")
        },
        isSendable = text.field.text.isNotBlank(),
        drafts = drafts,
        onPreview = { parts.state.preview = parts.preview(text.previewed) },
        onOpenDrafts = onOpenDrafts,
        onOpenHelp = onOpenHelp,
        onStartNew = onStartNew,
    ),
    parts,
    realm,
    focus,
    header = { if (isQuoting) QuotingNotice() },
)

/**
 * In place of the compose box where you may not post, such as in an archived channel: the web app's
 * disabled reply button, with the [reason] it gives in a tooltip. What you wrote before is still in
 * the drafts, and in the compose box once you may post again.
 */
@Composable
fun NoPostingNotice(reason: String, draftCount: Int, onViewDrafts: () -> Unit) = Row(
    // As tall as the compose box with a line of text.
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()
        .heightIn(min = 72.dp).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        reason,
        Modifier.weight(1f).padding(vertical = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    if (draftCount > 0) TextAction(stringResource(R.string.view_drafts), onViewDrafts)
}

@Composable
private fun QuotingNotice() = Text(
    stringResource(R.string.quoting),
    Modifier.padding(start = 28.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)
