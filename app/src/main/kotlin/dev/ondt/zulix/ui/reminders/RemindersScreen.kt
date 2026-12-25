package dev.ondt.zulix.ui.reminders

import androidx.compose.material3.SnackbarHostState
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
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.scheduled.LaterCard
import dev.ondt.zulix.ui.scheduled.LaterPage
import dev.ondt.zulix.ui.scheduled.tell
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.launch

/**
 * The web app's reminders (reminders_overlay_ui.ts). There, each is shown as the message Notification Bot will send, and
 * leads nowhere. Here it's under the conversation of the message it's about, and a tap goes there.
 */
@Composable
fun RemindersScreen(
    /** Null when this is a tab. */
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    viewModel: RemindersViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val latestOnNavigate by rememberUpdatedState(onNavigate)
    var toDelete by rememberSaveable { mutableStateOf<Int?>(null) }
    val place = LocalPlace.current
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            place?.untilShown()
            fun say(text: String) = scope.launch { snackbar.tell(text) }
            when (effect) {
                is ReminderEffect.Open -> latestOnNavigate(effect.conversation.toScreen().copy(messageId = effect.messageId))
                ReminderEffect.MessageGone -> say(resources.getString(R.string.reminder_message_gone))
                is ReminderEffect.Failed -> say(resources.errorMessage(effect.error))
            }
        }
    }
    RemindersContent(reminders, realm, status, onBack, viewModel::open, { toDelete = it.id }, viewModel.busy, snackbar)
    // None once it came meanwhile.
    reminders?.find { it.reminder.id == toDelete }?.let { shown ->
        QuestionDialog(
            Question.DELETE_REMINDER,
            stringResource(R.string.reminder_delete_title),
            stringResource(R.string.delete),
            onConfirm = {
                toDelete = null
                viewModel.delete(shown.reminder)
            },
            onDismiss = { toDelete = null },
            isDestructive = true,
        )
    }
}

@Composable
fun RemindersContent(
    reminders: List<ShownReminder>?,
    realm: RealmState?,
    status: ConnectionStatus,
    onBack: (() -> Unit)?,
    onOpen: (ShownReminder) -> Unit,
    onDelete: (Reminder) -> Unit,
    busy: Set<Int> = emptySet(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) = LaterPage(
    stringResource(R.string.reminders),
    reminders,
    key = { it.reminder.id },
    realm,
    status,
    onBack,
    snackbar,
    empty = {
        EmptyState(
            R.drawable.ic_symbol_alarm,
            stringResource(R.string.reminders_empty),
            text = stringResource(R.string.reminders_empty_hint),
        )
    },
) { shown, now, modifier ->
    val reminder = shown.reminder
    LaterCard(
        shown.conversation,
        now,
        reminder.at,
        reminder.hasFailed,
        shown.text,
        onClickLabel = stringResource(R.string.reminder_open_message),
        onClick = { onOpen(shown) },
        deleteLabel = stringResource(R.string.reminder_delete),
        onDelete = { onDelete(reminder) },
        isEnabled = reminder.id !in busy,
        modifier,
        noConversation = stringResource(R.string.reminder_from),
        note = shown.note?.let { { MessageContentView(it) } },
    ) { MessageContentView(shown.content) }
}
