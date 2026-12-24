package dev.ondt.zulix.ui.scheduled

import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.compose.scheduledTime
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.drafts.WrittenCard
import dev.ondt.zulix.ui.home.rememberTabListState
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
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            fun say(text: String, onUndo: (() -> Unit)? = null) {
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val result = snackbar.showSnackbar(
                        text,
                        actionLabel = onUndo?.let { resources.getString(R.string.undo) },
                        duration = if (onUndo == null) SnackbarDuration.Short else SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) onUndo?.invoke()
                }
            }
            when (effect) {
                is ScheduledEffect.Open -> latestOnOpen(effect.conversation)
                is ScheduledEffect.Deleted -> say(resources.getString(R.string.scheduled_deleted)) { viewModel.restore(effect.message) }
                ScheduledEffect.KeptAsDraft -> say(resources.getString(R.string.scheduled_too_late))
                is ScheduledEffect.Failed -> say(resources.scheduledError(effect.error, effect.isDraft))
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
        viewModel::delete,
        busy = viewModel.busy,
        snackbar,
    )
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
) = Scaffold(
    topBar = { PageTopBar(stringResource(R.string.scheduled), onBack) },
    snackbarHost = { SnackbarHost(snackbar) },
) { padding ->
    val bars = padding.behindGestureBar()
    Box(Modifier.padding(bars).fillMaxSize()) {
        when {
            messages == null || realm == null -> LoadingSpinner()

            messages.isEmpty() -> EmptyState(
                R.drawable.ic_symbol_calendar_month,
                stringResource(R.string.scheduled_empty),
                text = stringResource(R.string.scheduled_empty_hint),
            )

            else -> LazyColumn(
                Modifier.fillMaxSize(),
                rememberTabListState(),
                PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + noticeRoomOnceShown(status)),
            ) {
                items(messages, key = { it.message.id }) { shown ->
                    val message = shown.message
                    val isEnabled = message.id !in busy
                    WrittenCard(
                        message.conversation,
                        realm,
                        LocalResources.current.scheduledTime(message.at, LocalContentEnvironment.current.use24HourTime),
                        message.content,
                        onClickLabel = stringResource(R.string.scheduled_open),
                        onClick = { onOpen(message) },
                        animatedRow(),
                        isEnabled = isEnabled,
                        error = if (message.hasFailed) stringResource(R.string.reminder_failed) else null,
                        buttons = {
                            AppIconButton(
                                R.drawable.ic_symbol_delete,
                                stringResource(R.string.delete),
                                { onDelete(message) },
                                enabled = isEnabled,
                            )
                        },
                    ) { MessageContentView(shown.content) }
                }
            }
        }
        ConnectionNotice(
            status,
            Modifier.align(Alignment.BottomStart)
                .padding(start = NoticeMargin, end = NoticeMargin, bottom = padding.bottomBehind(bars) + NoticeMargin),
        )
    }
}
