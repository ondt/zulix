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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.compose.scheduledTime
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.drafts.WrittenCard
import dev.ondt.zulix.ui.home.rememberTabListState
import java.time.Instant

/** The list of what the server sends later, scheduled messages or reminders, each as a [LaterCard]. */
@Composable
internal fun <T> LaterPage(
    title: String,
    /** Null for a moment. */
    items: List<T>?,
    key: (T) -> Any,
    realm: RealmState?,
    status: ConnectionStatus,
    /** Null when this is a tab. */
    onBack: (() -> Unit)?,
    snackbar: SnackbarHostState,
    /** The [key] of the item whose deletion was just undone. The list goes to it, as it may come back out of sight. */
    restored: Any? = null,
    empty: @Composable () -> Unit,
    card: @Composable (T, RealmState, Modifier) -> Unit,
) = Scaffold(
    topBar = { PageTopBar(title, onBack) },
    snackbarHost = { SnackbarHost(snackbar) },
) { padding ->
    val bars = padding.behindGestureBar()
    Box(Modifier.padding(bars).fillMaxSize()) {
        when {
            items == null || realm == null -> LoadingSpinner()

            items.isEmpty() -> empty()

            else -> {
                val list = rememberTabListState()
                val back = if (restored == null) -1 else items.indexOfFirst { key(it) == restored }
                LaunchedEffect(restored, back >= 0) {
                    if (back < 0) return@LaunchedEffect
                    withFrameNanos {} // laid out with it
                    val isInSight = with(list.layoutInfo) {
                        visibleItemsInfo.any { it.index == back && it.offset >= 0 && it.offset + it.size <= viewportEndOffset }
                    }
                    if (!isInSight) list.animateScrollToItem(back)
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    list,
                    PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + noticeRoomOnceShown(status)),
                ) {
                    items(items, key) { card(it, realm, animatedRow()) }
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

/** What the server sends [at] a time, or couldn't, with a button to delete it. */
@Composable
internal fun LaterCard(
    conversation: Conversation?,
    realm: RealmState,
    at: Instant,
    hasFailed: Boolean,
    /** For TalkBack, in place of the content. */
    text: String,
    onClickLabel: String,
    onClick: () -> Unit,
    deleteLabel: String,
    onDelete: () -> Unit,
    isEnabled: Boolean,
    modifier: Modifier = Modifier,
    /** In place of the [conversation], if it isn't known. */
    noConversation: String = "",
    /** Above the [content], and never cut. */
    note: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) = WrittenCard(
    conversation,
    realm,
    LocalResources.current.scheduledTime(at, LocalContentEnvironment.current.use24HourTime),
    text,
    onClickLabel,
    onClick,
    modifier,
    isEnabled = isEnabled,
    error = if (hasFailed) stringResource(R.string.reminder_failed) else null,
    noConversation = noConversation,
    note = note,
    buttons = { AppIconButton(R.drawable.ic_symbol_delete, deleteLabel, onDelete, enabled = isEnabled) },
    content = content,
)

/** Says [text] in place of what's said now, with "Undo" if there's something to do for it. */
internal suspend fun SnackbarHostState.tell(text: String, resources: Resources, onUndo: (() -> Unit)? = null) {
    currentSnackbarData?.dismiss()
    val result = showSnackbar(
        text,
        actionLabel = onUndo?.let { resources.getString(R.string.undo) },
        duration = if (onUndo == null) SnackbarDuration.Short else SnackbarDuration.Long,
    )
    if (result == SnackbarResult.ActionPerformed) onUndo?.invoke()
}
