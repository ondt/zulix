package dev.ondt.zulix.ui.drafts

import android.content.ClipData
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Draft
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.compose.SendToSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.home.rememberTabListState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The web app's drafts (drafts_overlay_ui.ts), as a list like the app's others: a tap goes on
 * writing, a long press selects. Those of the conversation you came [from] are first.
 */
@Composable
fun DraftsScreen(
    from: Conversation?,
    /** Null when this is a tab. */
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    onOpen: (Conversation) -> Unit,
    viewModel: DraftsViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val drafts by viewModel.drafts.collectAsStateWithLifecycle()
    val isLoaded by viewModel.isLoaded.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    fun say(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
    DraftsContent(
        drafts, realm, status, from, onBack,
        onOpen = { draft ->
            val conversation = draft.conversation
            // The server doesn't say whether it was archived or you may not read it anymore.
            val isGone = conversation is Conversation.Topic && realm?.channel(conversation.channelId) == null
            if (conversation == null || isGone) {
                viewModel.chooseConversation(draft, onOpen)
            } else {
                viewModel.openLater(draft)
                onOpen(conversation)
            }
        },
        onDelete = { viewModel.forget(viewModel.delete(it)) },
        onDeleteAll = { viewModel.forget(viewModel.delete(drafts.mapTo(HashSet()) { it.id })) },
        onCopied = { say(resources.getString(R.string.copied)) },
        snackbar = snackbar,
        rendered = viewModel::rendered,
        render = viewModel::render,
        isLoaded = isLoaded,
    )
    realm?.let { now -> viewModel.sendTo?.let { SendToSheet(it, now) { viewModel.sendTo = null } } }
}

@Composable
fun DraftsContent(
    drafts: List<Draft>,
    realm: RealmState?,
    status: ConnectionStatus,
    from: Conversation?,
    onBack: (() -> Unit)?,
    onOpen: (Draft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onDeleteAll: () -> Unit,
    onCopied: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    /** A draft's text as a message, if that's here already. */
    rendered: (String) -> MessageContent? = { null },
    /** The same, asked for, or null to leave the text as it is. */
    render: suspend (String) -> MessageContent? = { null },
    /** Whether the [drafts] saved earlier are among them. */
    isLoaded: Boolean = true,
) {
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Without those that were sent or deleted meanwhile.
    val selected = remember(chosen, drafts) { drafts.map { it.id }.filterTo(LinkedHashSet()) { it in chosen } }
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    var toDelete by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val clear = { chosen = emptyList() }
    val selectAll = { chosen = drafts.map { it.id } }
    BackHandler(selected.isNotEmpty()) { clear() }

    Scaffold(
        topBar = {
            if (selected.isEmpty()) {
                DraftsTopBar(onBack, hasDrafts = drafts.isNotEmpty(), selectAll, onDeleteAll = { isConfirming = true })
            } else {
                SelectionTopBar(selected.size, clear, selectAll.takeIf { selected.size < drafts.size }) {
                    toDelete = selected.toList()
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val bars = padding.behindGestureBar()
        Box(Modifier.padding(bars).fillMaxSize()) {
            val note = stringResource(R.string.drafts_note)
            when {
                drafts.isEmpty() && !isLoaded -> LoadingSpinner()

                drafts.isEmpty() -> EmptyState(R.drawable.ic_symbol_edit_note, stringResource(R.string.drafts_empty), text = note)

                // The conversations' names come with it.
                realm == null -> LoadingSpinner()

                else -> {
                    val (here, others) = remember(drafts, from) { drafts.partition { from != null && it.conversation == from } }
                    val hereTitle = stringResource(R.string.drafts_here)
                    val othersTitle = stringResource(R.string.drafts_other)
                    val list = rememberTabListState()
                    var isTouched by remember { mutableStateOf(false) }
                    val row: @Composable (Draft, Modifier) -> Unit = { draft, modifier ->
                        val toggle = { chosen = (if (draft.id in selected) selected - draft.id else selected + draft.id).toList() }
                        DraftItem(
                            draft,
                            realm,
                            content = rememberRendered(draft.text, status == ConnectionStatus.LIVE, rendered, render) {
                                !isTouched && list.showsTopOf(draft.id)
                            },
                            isSelected = if (selected.isEmpty()) null else draft.id in selected,
                            onClick = { if (selected.isEmpty()) onOpen(draft) else toggle() },
                            onLongClick = toggle,
                            onCopied = onCopied,
                            onDelete = { toDelete = listOf(draft.id) },
                            modifier = modifier,
                        )
                    }
                    LazyColumn(
                        Modifier.fillMaxSize().onTouch { isTouched = it },
                        list,
                        PaddingValues(bottom = padding.bottomBehind(bars) + noticeRoomOnceShown(status)),
                    ) {
                        item(key = "note") {
                            // The draft right under it starts closer.
                            GroupNote(note, Modifier.padding(top = 4.dp))
                        }
                        if (here.isNotEmpty()) {
                            item(key = "here") { GroupHeading(hereTitle) }
                            drafts(here, row)
                            if (others.isNotEmpty()) item(key = "others") { GroupHeading(othersTitle) }
                        }
                        drafts(others, row)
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
    if (isConfirming) {
        DeleteAllDraftsDialog(onDismiss = { isConfirming = false }) {
            isConfirming = false
            onDeleteAll()
        }
    }
    if (toDelete.isNotEmpty()) {
        QuestionDialog(
            Question.DELETE_DRAFTS,
            pluralStringResource(R.plurals.drafts_delete_title, toDelete.size, toDelete.size),
            stringResource(R.string.delete),
            onConfirm = {
                onDelete(toDelete.toSet())
                toDelete = emptyList()
                clear()
            },
            onDismiss = { toDelete = emptyList() },
            isDestructive = true,
        ) { Text(stringResource(R.string.drafts_delete_all_text)) }
    }
}

private fun LazyListScope.drafts(drafts: List<Draft>, row: @Composable (Draft, Modifier) -> Unit) =
    items(drafts, key = { it.id }, contentType = { "draft" }) { row(it, animatedRow()) }

/**
 * [text] as a message, once [render] has it. If that comes while the text shows, it waits until
 * [canSwap]: the drafts below move when the height changes.
 */
@Composable
private fun rememberRendered(
    text: String,
    isLive: Boolean,
    rendered: (String) -> MessageContent?,
    render: suspend (String) -> MessageContent?,
    canSwap: () -> Boolean,
): MessageContent? {
    var content by remember(text) { mutableStateOf(rendered(text)) }
    val latestCanSwap by rememberUpdatedState(canSwap)
    // Again once the connection is back, if there was none.
    LaunchedEffect(text, isLive) {
        // Without a connection there's no asking.
        if (content != null || !isLive) return@LaunchedEffect
        val result = render(text) ?: return@LaunchedEffect
        snapshotFlow { latestCanSwap() }.first { it }
        content = result
    }
    return content
}

/** Whether the list rests with the top of the item [key] in sight. Then it stays in place as its height changes. */
private fun LazyListState.showsTopOf(key: Any): Boolean {
    if (isScrollInProgress) return false
    val item = layoutInfo.visibleItemsInfo.find { it.key == key } ?: return false
    return item.offset >= layoutInfo.viewportStartOffset
}

/** Tells whether a finger is down here, without taking the touch from anything. */
private fun Modifier.onTouch(onChange: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onChange(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onChange(false)
        }
    }
}

@Composable
private fun DraftsTopBar(onBack: (() -> Unit)?, hasDrafts: Boolean, onSelectAll: () -> Unit, onDeleteAll: () -> Unit) =
    PageTopBar(stringResource(R.string.drafts), onBack) {
        if (hasDrafts) {
            var isOpen by remember { mutableStateOf(false) }
            Box {
                AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true })
                AppMenu(
                    isOpen,
                    { isOpen = false },
                    listOf(
                        MenuAction(stringResource(R.string.drafts_select_all), R.drawable.ic_symbol_check, onClick = onSelectAll),
                        deleteAllDraftsAction(onClick = onDeleteAll),
                    ),
                )
            }
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(count: Int, onCancel: () -> Unit, onSelectAll: (() -> Unit)?, onDelete: () -> Unit) = TopAppBar(
    title = { Text(stringResource(R.string.drafts_selected, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.drafts_cancel_selection), onCancel) },
    actions = {
        if (onSelectAll != null) AppIconButton(R.drawable.ic_symbol_check, stringResource(R.string.drafts_select_all), onSelectAll)
        AppIconButton(R.drawable.ic_symbol_delete, stringResource(R.string.delete), onDelete)
    },
    // As Material's bar is with something under it, so that it stands out while choosing.
    colors = TopAppBarDefaults.topAppBarColors().let { it.copy(containerColor = it.scrolledContainerColor) },
)

@Composable
internal fun deleteAllDraftsAction(isEnabled: Boolean = true, onClick: () -> Unit) = MenuAction(
    stringResource(R.string.drafts_delete_all),
    R.drawable.ic_symbol_delete,
    isEnabled,
    isDestructive = true,
    onClick = onClick,
)

@Composable
internal fun DeleteAllDraftsDialog(onDismiss: () -> Unit, onDelete: () -> Unit) = QuestionDialog(
    Question.DELETE_ALL_DRAFTS,
    stringResource(R.string.drafts_delete_all_title),
    stringResource(R.string.delete),
    onDelete,
    onDismiss,
    isDestructive = true,
) { Text(stringResource(R.string.drafts_delete_all_text)) }

/** The text as the message would look, and what to do with it. */
@Composable
private fun DraftItem(
    draft: Draft,
    realm: RealmState,
    /** Null to show the text as it is. */
    content: MessageContent?,
    /** Null while nothing is selected. */
    isSelected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopied: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun copy() {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, FileUploads.withoutPending(draft.text))))
            // Android 13 and later show what was copied.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCopied()
        }
    }
    WrittenCard(
        draft.conversation,
        realm,
        Times.listStamp(draft.updatedAt, LocalContentEnvironment.current.use24HourTime),
        draft.text,
        onClickLabel = stringResource(if (isSelected == null) R.string.draft_open else R.string.draft_select),
        onClick,
        modifier,
        isSelected,
        onLongClickLabel = stringResource(R.string.draft_select),
        onLongClick = onLongClick,
        buttons = if (isSelected != null) {
            null
        } else {
            {
                AppIconButton(R.drawable.ic_symbol_content_copy, stringResource(R.string.draft_copy), ::copy)
                AppIconButton(R.drawable.ic_symbol_delete, stringResource(R.string.delete), onDelete)
            }
        },
    ) { if (content != null) MessageContentView(content) else Text(draft.text.trim()) }
}
