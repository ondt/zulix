package dev.ondt.zulix.ui.drafts

import android.content.ClipData
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.Draft
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.feed.RecipientBarText
import dev.ondt.zulix.ui.home.SectionTitle
import dev.ondt.zulix.ui.home.composeDirectNames
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.recipientBarName
import dev.ondt.zulix.ui.home.rememberTabListState
import dev.ondt.zulix.ui.search.SearchMessagesButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle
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
        onSearch = { onNavigate(Screen.Search()) },
        onOpen = { draft ->
            val conversation = draft.conversation
            when {
                conversation is Conversation.Topic && realm?.channel(conversation.channelId) == null ->
                    say(resources.getString(R.string.draft_no_channel))

                else -> {
                    viewModel.openLater(draft)
                    onOpen(conversation)
                }
            }
        },
        onDelete = { ids ->
            val deleted = viewModel.delete(ids)
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(
                    resources.getQuantityString(R.plurals.drafts_deleted, deleted.size, deleted.size),
                    actionLabel = resources.getString(R.string.undo),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.restore(deleted)
            }
        },
        onDeleteAll = { viewModel.delete(drafts.mapTo(HashSet()) { it.id }) },
        onCopied = { say(resources.getString(R.string.copied)) },
        snackbar = snackbar,
        rendered = viewModel::rendered,
        render = viewModel::render,
    )
}

@Composable
fun DraftsContent(
    drafts: List<Draft>,
    realm: RealmState?,
    status: ConnectionStatus,
    from: Conversation?,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    onOpen: (Draft) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onDeleteAll: () -> Unit,
    onCopied: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    /** A draft's text as a message, if that's here already. */
    rendered: (String) -> MessageContent? = { null },
    /** The same, asked for, or null to leave the text as it is. */
    render: suspend (String) -> MessageContent? = { null },
) {
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Without those that were sent or deleted meanwhile.
    val selected = remember(chosen, drafts) { drafts.map { it.id }.filterTo(LinkedHashSet()) { it in chosen } }
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    val clear = { chosen = emptyList() }
    val selectAll = { chosen = drafts.map { it.id } }
    BackHandler(selected.isNotEmpty()) { clear() }

    Scaffold(
        topBar = {
            if (selected.isEmpty()) {
                DraftsTopBar(onBack, onSearch, hasDrafts = drafts.isNotEmpty(), selectAll, onDeleteAll = { isConfirming = true })
            } else {
                SelectionTopBar(selected.size, clear, selectAll.takeIf { selected.size < drafts.size }) {
                    onDelete(selected)
                    clear()
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        val bars = padding.behindGestureBar()
        Box(Modifier.padding(bars).fillMaxSize()) {
            val note = stringResource(R.string.drafts_note)
            when {
                drafts.isEmpty() -> EmptyState(R.drawable.ic_drafts, stringResource(R.string.drafts_empty), text = note)

                // The conversations' names come with it.
                realm == null -> Box(Modifier.fillMaxSize().loadingSemantics(), Alignment.Center) { CircularProgressIndicator() }

                else -> {
                    val (here, others) = remember(drafts, from) { drafts.partition { from != null && it.conversation == from } }
                    val hereTitle = from?.takeIf { here.isNotEmpty() }?.let { draftsFrom(it, realm) }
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
                            onDelete = { onDelete(setOf(draft.id)) },
                            modifier = modifier,
                        )
                    }
                    LazyColumn(
                        Modifier.fillMaxSize().onTouch { isTouched = it },
                        list,
                        PaddingValues(bottom = padding.bottomBehind(bars) + maxOf(DraftGap, noticeRoomOnceShown(status))),
                        verticalArrangement = Arrangement.spacedBy(DraftGap),
                    ) {
                        item(key = "note") {
                            Text(
                                note,
                                Modifier.padding(start = SidePadding, end = SidePadding, top = 12.dp),
                                color = ZulixTheme.colors.textMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (hereTitle != null) {
                            item(key = "here") { SectionTitle(hereTitle) }
                            drafts(here, row)
                            if (others.isNotEmpty()) item(key = "others") { SectionTitle(othersTitle) }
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
        DeleteAllDialog(onDismiss = { isConfirming = false }) {
            isConfirming = false
            onDeleteAll()
        }
    }
}

private fun LazyListScope.drafts(drafts: List<Draft>, row: @Composable (Draft, Modifier) -> Unit) =
    items(drafts, key = { it.id }, contentType = { "draft" }) { row(it, Modifier.animateItem()) }

private val SidePadding = 12.dp
private val DraftGap = 10.dp

/** A longer draft is cut there, fading out: 12 lines of text. */
private val LongestDraft = 270.sp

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
private fun draftsFrom(conversation: Conversation, realm: RealmState): AnnotatedString = when {
    conversation is Conversation.Topic ->
        stringResource(R.string.drafts_from, composeTarget(conversation, realm)).withTopicCheck(
            conversation.topic,
            ZulixTheme.colors.textMuted,
        )

    conversation is Conversation.Direct && conversation.otherUserIds.isNotEmpty() ->
        AnnotatedString(stringResource(R.string.drafts_from_direct, composeDirectNames(conversation, realm)))

    else -> AnnotatedString(stringResource(R.string.drafts_from_self))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DraftsTopBar(
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    hasDrafts: Boolean,
    onSelectAll: () -> Unit,
    onDeleteAll: () -> Unit,
) = TopAppBar(
    title = { Text(stringResource(R.string.drafts), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { if (onBack != null) AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
    actions = {
        SearchMessagesButton(onSearch)
        if (hasDrafts) {
            var isOpen by remember { mutableStateOf(false) }
            Box {
                AppIconButton(R.drawable.ic_more_vertical, stringResource(R.string.more_options), { isOpen = true })
                DropdownMenu(isOpen, { isOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.drafts_select_all)) },
                        leadingIcon = { AppIcon(R.drawable.ic_check, tint = ZulixTheme.colors.menuIcon) },
                        onClick = {
                            isOpen = false
                            onSelectAll()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.drafts_delete_all)) },
                        leadingIcon = { AppIcon(R.drawable.ic_trash, tint = ZulixTheme.colors.menuIcon) },
                        onClick = {
                            isOpen = false
                            onDeleteAll()
                        },
                    )
                }
            }
        }
    },
    colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(count: Int, onCancel: () -> Unit, onSelectAll: (() -> Unit)?, onDelete: () -> Unit) = TopAppBar(
    title = { Text(stringResource(R.string.drafts_selected, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    navigationIcon = { AppIconButton(R.drawable.ic_close, stringResource(R.string.drafts_cancel_selection), onCancel) },
    actions = {
        if (onSelectAll != null) AppIconButton(R.drawable.ic_check, stringResource(R.string.drafts_select_all), onSelectAll)
        AppIconButton(R.drawable.ic_trash, stringResource(R.string.delete), onDelete)
    },
    colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.composeArea),
)

@Composable
private fun DeleteAllDialog(onDismiss: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.drafts_delete_all)) },
    text = { Text(stringResource(R.string.drafts_delete_all_text)) },
    confirmButton = {
        TextButton(onDelete, colors = ButtonDefaults.textButtonColors(contentColor = ZulixTheme.colors.error)) {
            Text(stringResource(R.string.delete))
        }
    },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** A bar as over a conversation's messages, the text as the message would look, and what to do with it. */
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
    val colors = ZulixTheme.colors
    val background = when {
        isSelected == true -> colors.inputPill
        draft.conversation is Conversation.Topic -> colors.messageBackground
        else -> colors.directMessageBackground
    }
    Column(modifier.fillMaxWidth().background(background)) {
        Box {
            // Said and touched as one, by the box over them: links and pictures don't open here.
            Column(Modifier.clearAndSetSemantics {}) {
                DraftHeader(draft.conversation, realm, isSelected)
                CompositionLocalProvider(LocalTextStyle provides messageTextStyle.copy(color = colors.text)) {
                    Box(Modifier.padding(start = SidePadding, end = SidePadding, top = 8.dp).fillMaxWidth().fadingOut(background)) {
                        if (content != null) MessageContentView(content) else Text(draft.text.trim())
                    }
                }
            }
            val name = composeTarget(draft.conversation, realm)
            Box(
                Modifier.matchParentSize()
                    .combinedClickable(
                        onClickLabel = stringResource(if (isSelected == null) R.string.draft_open else R.string.draft_select),
                        onLongClickLabel = stringResource(R.string.draft_select),
                        onLongClick = onLongClick,
                        onClick = onClick,
                    )
                    .semantics {
                        contentDescription = "$name. ${draft.text}"
                        if (isSelected != null) selected = isSelected
                    },
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = SidePadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                Times.listStamp(draft.updatedAt, LocalContentEnvironment.current.use24HourTime),
                Modifier.weight(1f),
                color = colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            if (isSelected == null) {
                val clipboard = LocalClipboard.current
                val scope = rememberCoroutineScope()
                AppIconButton(
                    R.drawable.ic_copy,
                    stringResource(R.string.draft_copy),
                    {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, draft.text)))
                            // Android 13 and later show what was copied.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCopied()
                        }
                    },
                    tint = colors.icon,
                )
                AppIconButton(R.drawable.ic_trash, stringResource(R.string.delete), onDelete, tint = colors.icon)
            }
        }
    }
}

@Composable
private fun DraftHeader(conversation: Conversation, realm: RealmState, isSelected: Boolean?) {
    val colors = ZulixTheme.colors
    val channel = (conversation as? Conversation.Topic)?.let { realm.channel(it.channelId) }
    val background = if (conversation is Conversation.Topic) colors.recipientBar(channel?.color.orEmpty()) else colors.directMessageHeader
    Row(
        Modifier.fillMaxWidth()
            .background(background)
            .heightIn(min = 38.dp).padding(horizontal = SidePadding, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelected != null) Checkbox(isSelected, onCheckedChange = null)
        when (conversation) {
            is Conversation.Topic -> {
                ChannelIcon(channel)
                Text(
                    channel?.name ?: stringResource(R.string.unknown_channel),
                    Modifier.widthIn(max = 130.dp),
                    style = RecipientBarText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AppIcon(R.drawable.ic_chevron_right, size = 14.dp, tint = colors.recipientBarChevron)
            }

            is Conversation.Direct -> AppIcon(R.drawable.ic_user, size = 17.dp, tint = colors.text)
        }
        val (name, icons) = recipientBarName(conversation, realm)
        Text(
            name,
            Modifier.weight(1f, fill = false),
            style = RecipientBarText,
            fontStyle = conversation.nameStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            inlineContent = icons,
        )
    }
}

/** At most [LongestDraft] high, and if there's more, its end fades into the [background]. */
@Composable
private fun Modifier.fadingOut(background: Color): Modifier {
    val longest = with(LocalDensity.current) { LongestDraft.toDp() }
    return heightIn(max = longest)
        .drawWithContent {
            drawContent()
            if (size.height >= longest.toPx() - 1f) {
                val fade = 48.dp.toPx()
                drawRect(
                    Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), size.height - fade, size.height),
                    Offset(0f, size.height - fade),
                    Size(size.width, fade),
                )
            }
        }
        .clipToBounds()
        .wrapContentHeight(Alignment.Top, unbounded = true)
}
