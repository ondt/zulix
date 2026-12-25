package dev.ondt.zulix.ui.scheduled

import android.content.res.Resources
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.MessageContentView
import kotlinx.coroutines.launch

/**
 * The web app's scheduled messages (scheduled_messages_overlay_ui.ts). A tap takes one back into its conversation's
 * message box, to change it, send it now or choose another time.
 */
@Composable
fun ScheduledScreen(
    /** Null when this is a tab. */
    onBack: (() -> Unit)?,
    onOpen: (Conversation) -> Unit,
    viewModel: ScheduledViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val latestOnOpen by rememberUpdatedState(onOpen)
    var toDelete by rememberSaveable { mutableStateOf<Int?>(null) }
    val place = LocalPlace.current
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            place?.untilShown()
            when (effect) {
                is ScheduledEffect.Open -> latestOnOpen(effect.conversation)
                is ScheduledEffect.Failed -> scope.launch { snackbar.tell(resources.scheduledError(effect.error, effect.isDraft)) }
            }
        }
    }
    ScheduledContent(
        messages,
        realm,
        status,
        onBack,
        onOpen = { message ->
            val topic = message.conversation as? Conversation.Topic
            if (topic != null && realm?.channel(topic.channelId) == null) {
                scope.launch { snackbar.showSnackbar(resources.getString(R.string.scheduled_no_channel)) }
            } else {
                viewModel.open(message)
            }
        },
        onDelete = { toDelete = it.id },
        busy = viewModel.busy,
        snackbar,
    )
    // None once it was sent meanwhile.
    messages?.find { it.message.id == toDelete }?.let { shown ->
        QuestionDialog(
            Question.DELETE_SCHEDULED_MESSAGE,
            stringResource(R.string.scheduled_delete_title),
            stringResource(R.string.delete),
            onConfirm = {
                toDelete = null
                viewModel.delete(shown.message)
            },
            onDismiss = { toDelete = null },
            isDestructive = true,
        ) { Text(stringResource(R.string.scheduled_delete_text)) }
    }
}

/** Says why a scheduled message couldn't be changed, and if it [isDraft] by now. */
fun Resources.scheduledError(error: Throwable, isDraft: Boolean): String =
    errorMessage(error).let { if (isDraft) getString(R.string.scheduled_uncertain, it) else it }

@Composable
fun ScheduledContent(
    messages: List<ShownScheduled>?,
    realm: RealmState?,
    status: ConnectionStatus,
    onBack: (() -> Unit)?,
    onOpen: (ScheduledMessage) -> Unit,
    onDelete: (ScheduledMessage) -> Unit,
    busy: Set<Int> = emptySet(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) = LaterPage(
    stringResource(R.string.scheduled),
    messages,
    key = { it.message.id },
    realm,
    status,
    onBack,
    snackbar,
    empty = {
        EmptyState(
            R.drawable.ic_symbol_calendar_month,
            stringResource(R.string.scheduled_empty),
            text = stringResource(R.string.scheduled_empty_hint),
        )
    },
) { shown, now, modifier ->
    val message = shown.message
    LaterCard(
        message.conversation,
        now,
        message.at,
        message.hasFailed,
        message.content,
        onClickLabel = stringResource(R.string.scheduled_open),
        onClick = { onOpen(message) },
        deleteLabel = stringResource(R.string.delete),
        onDelete = { onDelete(message) },
        isEnabled = message.id !in busy,
        modifier,
    ) { MessageContentView(shown.content) }
}
