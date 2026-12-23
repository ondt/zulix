package dev.ondt.zulix.ui.feed

import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.MainActivity
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.DirectProblem
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.core.session.directProblem
import dev.ondt.zulix.data.debug.StartContentShown
import dev.ondt.zulix.push.MessageNotifications
import dev.ondt.zulix.ui.MessagePlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelInfoItem
import dev.ondt.zulix.ui.channel.ChannelInfoSheet
import dev.ondt.zulix.ui.channel.ChannelPage
import dev.ondt.zulix.ui.channel.shownChannel
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.ChannelBarTitle
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.TopicSnackbarHost
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.channelClickable
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.hasNotice
import dev.ondt.zulix.ui.components.noticeRoom
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.components.withoutBottom
import dev.ondt.zulix.ui.compose.ComposeBox
import dev.ondt.zulix.ui.compose.EditBox
import dev.ondt.zulix.ui.compose.NoPostingNotice
import dev.ondt.zulix.ui.compose.SendOptions
import dev.ondt.zulix.ui.compose.composeTarget
import dev.ondt.zulix.ui.compose.insertBlock
import dev.ondt.zulix.ui.compose.insertWord
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.FeedChanges
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalFeedViewportHeight
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.LocalMessageInFeed
import dev.ondt.zulix.ui.content.LocalPictureToShow
import dev.ondt.zulix.ui.content.PictureToShow
import dev.ondt.zulix.ui.content.viewerImages
import dev.ondt.zulix.ui.home.ChannelLabel
import dev.ondt.zulix.ui.home.StartupTasks
import dev.ondt.zulix.ui.home.composeDirectNames
import dev.ondt.zulix.ui.home.conversationTitle
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.move.TellMoves
import dev.ondt.zulix.ui.search.SearchHereItem
import dev.ondt.zulix.ui.search.SearchResults
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.widget.LocalWidgetHost
import dev.ondt.zulix.ui.widget.copyText
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

@Composable
fun FeedScreen(
    screen: Screen.Feed,
    /** Null when this is a tab, which has nowhere to go back to. */
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    /** The conversation was renamed or moved, so this screen should become that one. */
    onReplace: (Screen) -> Unit,
    /** For a channel's feed beside its topics (ChannelScreen). */
    page: ChannelPage? = null,
    /** For the results of a search. */
    found: FoundFeed? = null,
    viewModel: FeedViewModel = hiltViewModel<FeedViewModel, FeedViewModel.Factory>(key = screen.toString()) { it.create(screen) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val composeState = viewModel.composeText
    val composeFocus = remember { FocusRequester() }
    var composeTakesFocus by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val context = LocalContext.current

    LaunchedEffect(state?.feed?.movedTo) { state?.feed?.movedTo?.let { onReplace(it.toScreen()) } }
    val use24Hour by rememberUpdatedState(LocalContentEnvironment.current.use24HourTime)
    LaunchedEffect(viewModel, page) {
        viewModel.effects.collect { effect ->
            page?.untilShown()
            when (effect) {
                // Into the text that shows.
                is FeedEffect.InsertText -> {
                    val edit = viewModel.edit.value?.takeIf { it.source != null && !effect.intoDraft }
                    (edit?.let(viewModel::editText) ?: composeState).insertBlock(effect.text)
                    // Ready to add to, as in the web app.
                    if (effect.intoDraft) composeTakesFocus = true
                }

                is FeedEffect.Write -> {
                    val edit = viewModel.edit.value?.takeIf { it.source != null }
                    if (effect.mention.isNotEmpty()) (edit?.let(viewModel::editText) ?: composeState).insertWord(effect.mention)
                    if (edit == null) composeTakesFocus = true
                }

                is FeedEffect.Failed -> launch {
                    val result = snackbar.showSnackbar(
                        resources.errorMessage(effect.error),
                        actionLabel = effect.retry?.let { resources.getString(R.string.retry) },
                        // The message would be lost with it, so it waits for you.
                        withDismissAction = effect.retry != null,
                        duration = if (effect.retry == null) SnackbarDuration.Short else SnackbarDuration.Indefinite,
                    )
                    if (result == SnackbarResult.ActionPerformed) effect.retry?.invoke()
                }

                FeedEffect.KeptAsDraft -> launch { snackbar.showSnackbar(resources.getString(R.string.draft_kept)) }

                FeedEffect.CannotReply -> launch { snackbar.showSnackbar(resources.getString(R.string.cannot_reply)) }

                FeedEffect.OpenedDraft -> composeTakesFocus = true

                is FeedEffect.ReminderScheduled -> launch {
                    snackbar.showSnackbar(resources.getString(R.string.reminder_scheduled, resources.fullDateTime(effect.at, use24Hour)))
                }

                is FeedEffect.TestedNotification -> launch {
                    snackbar.currentSnackbarData?.dismiss() // the last test's
                    val settings = effect.note.settings(context)
                    val result = snackbar.showSnackbar(
                        resources.getString(effect.note.text),
                        actionLabel = settings?.let { resources.getString(R.string.settings) },
                        duration = if (settings == null) SnackbarDuration.Short else SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) settings?.let(context::startActivity)
                }
            }
        }
    }
    TellMoves(viewModel, snackbar, onNavigate)
    val mainActivity = LocalActivity.current as? MainActivity
    LifecycleResumeEffect(viewModel, mainActivity) {
        viewModel.setOnScreen(true)
        val locus = viewModel.conversation?.let(MessageNotifications::locusId)
        locus?.let { mainActivity?.showLocus(it) }
        onPauseOrDispose {
            viewModel.setOnScreen(false)
            locus?.let { mainActivity?.hideLocus(it) }
        }
    }

    val changes = rememberSaveable(saver = viewModel.changes.saver()) { viewModel.changes }
    // The image viewer opened from here follows this feed.
    val environment = LocalContentEnvironment.current
    val feedEnvironment = remember(environment, screen) {
        environment.copy(onOpenInGallery = { onNavigate(Screen.ImageViewer(listOf(it), feed = screen)) })
    }
    CompositionLocalProvider(LocalWidgetHost provides viewModel.widgets, LocalContentEnvironment provides feedEnvironment) {
        FeedContent(
            narrow = viewModel.conversation?.let(Narrow::InConversation) ?: viewModel.narrow,
            state = state, status = status, changes = changes, snackbar = snackbar,
            actions = remember(viewModel) {
                FeedActions(
                    viewModel::loadOlder, viewModel::loadNewer, viewModel::retry, viewModel::jumpToNewest,
                    viewModel::markAllRead, viewModel::onSeen, viewModel::retrySend, viewModel::discard,
                    viewModel::toggleReaction, onShowReactors = { message, emoji -> viewModel.reactorsOf = message.id to emoji },
                    takeFocus = viewModel::takeFocus,
                    onOpenReminder = viewModel::openReminder,
                    expand = { viewModel.setCollapsed(it, false) },
                    onDate = viewModel::askWhereToScroll,
                )
            },
            onBack = onBack, onNavigate = onNavigate, page = page,
            onLongPress = { viewModel.pressed = PressedMessage(it, changes.of(it)) },
            pressed = viewModel.pressed, opened = screen, found = found,
            composeBox = viewModel.conversation?.let { conversation ->
                { realm ->
                    val edit by viewModel.edit.collectAsStateWithLifecycle()
                    val current = edit
                    when {
                        current == null && !realm.canWriteIn(conversation, state?.feed?.isKnownEmpty == true) -> {
                            val count by viewModel.draftCount.collectAsStateWithLifecycle()
                            val problem = (conversation as? Conversation.Direct)?.let {
                                realm.directProblem(it, state?.feed?.isKnownEmpty == true)
                            }
                            NoPostingNotice(
                                stringResource(problem?.text ?: R.string.cannot_post),
                                count,
                                onViewDrafts = { onNavigate(Screen.Drafts(conversation)) },
                            )
                            LaunchedEffect(composeTakesFocus) { composeTakesFocus = false }
                        }

                        // The draft stays in composeState during an edit, and shows again after it.
                        current == null -> {
                            val isQuoting by viewModel.isQuoting.collectAsStateWithLifecycle()
                            ComposeBox(
                                composeState,
                                composePlaceholder(conversation, realm),
                                realm,
                                viewModel::send,
                                isQuoting = isQuoting,
                                focus = composeFocus,
                                options = {
                                    val count by viewModel.draftCount.collectAsStateWithLifecycle()
                                    SendOptions(
                                        count,
                                        canStartNew = viewModel::canStartNewMessage,
                                        onViewDrafts = { onNavigate(Screen.Drafts(conversation)) },
                                        onStartNew = {
                                            viewModel.startNewMessage()
                                            composeTakesFocus = true
                                        },
                                    )
                                },
                            )
                            if (composeTakesFocus) {
                                val keyboard = LocalSoftwareKeyboardController.current
                                val window = LocalWindowInfo.current
                                LaunchedEffect(Unit) {
                                    // A card or sheet that just closed has the keyboard until its window is gone.
                                    snapshotFlow { window.isWindowFocused }.first { it }
                                    composeFocus.requestFocus()
                                    keyboard?.show()
                                    composeTakesFocus = false
                                }
                            }
                        }

                        else -> EditBox(
                            current,
                            remember(current.id, current.source) { viewModel.editText(current) },
                            realm,
                            takeFocus = { viewModel.takeEditFocus(current) },
                            onSave = { viewModel.saveEdit(current, it) },
                            onCancel = { viewModel.cancelEdit(current) },
                            onRetry = { viewModel.retryEdit(current) },
                        )
                    }
                }
            },
        )
    }

    val realm = state?.realm ?: return
    val clipboard = LocalClipboard.current
    viewModel.pressed?.let { current ->
        val message = current.message
        // As it is now, with the reactions and the star it gets meanwhile, or as it was if it's gone.
        val latest = state?.items?.find { it.key == message.id } as? FeedItem.Posted
        val shown = remember(current) {
            mutableStateOf(latest ?: FeedItem.Posted(message, showSender = true, isFromMuted = message.senderId in realm.mutedUserIds))
        }
        if (latest != null) SideEffect { shown.value = latest }
        val text = copyText(message, realm)
        CompositionLocalProvider(LocalWidgetHost provides viewModel.widgets) {
            MessageActionsSheet(
                pressed = current,
                item = latest ?: shown.value,
                realm = realm,
                text = text,
                quickReactions = remember(current) { viewModel.menu.quickReactions.value },
                tiles = remember(current) { viewModel.menu.tiles.value },
                onReact = { viewModel.toggleReaction(message, it) },
                newEmojiPicker = { viewModel.emojiPicker(message, realm) },
                onAction = { action ->
                    val with = MessageActionScope(message, realm, text, viewModel, current, clipboard, onNavigate) {
                        viewModel.actionDialog = it
                    }
                    viewModel.run(action, with)
                },
                onCustomize = {
                    current.leave()
                    onNavigate(Screen.MessageMenuSettings)
                },
                onDismiss = {
                    if (viewModel.pressed === current) {
                        viewModel.pressed = null
                        viewModel.menu.refresh()
                    }
                },
            )
        }
    }
    DetachedFilesDialog(viewModel, realm)
    viewModel.scrollForm?.let { form -> ScrollToSheet(form, viewModel) { viewModel.scrollForm = null } }
    viewModel.actionDialog?.let { dialog -> dialog { viewModel.actionDialog = null } }
    viewModel.reactorsOf?.let { (id, emoji) ->
        // Looked up each time, so the list stays current. It closes when the last reaction goes.
        val message = state?.feed?.messages?.find { it.id == id && it.reactions.isNotEmpty() }
        if (message == null) {
            LaunchedEffect(Unit) { viewModel.reactorsOf = null }
        } else {
            ReactorsSheet(message, emoji, realm, { viewModel.reactorsOf = null })
        }
    }
}

/** In the web app's words. */
private val DirectProblem.text: Int
    get() = when (this) {
        DirectProblem.DISABLED -> R.string.direct_disabled
        DirectProblem.NOBODY_MAY -> R.string.direct_nobody_may
        DirectProblem.MAY_NOT_START -> R.string.direct_may_not_start
        DirectProblem.TO_DELETED -> R.string.direct_to_deleted
        DirectProblem.TO_DEACTIVATED -> R.string.direct_to_deactivated
    }

/**
 * "Message #design > general chat", with the empty topic's name in italics like everywhere else.
 * To one other person with a status text, "Message Aaron (In a meeting)", to several "Message
 * Aaron, Bea, and Cleo" (see [composeDirectNames]), and to
 * yourself "Write yourself a note", as the web app's compose_ui.ts compute_placeholder_text.
 */
@Composable
private fun composePlaceholder(conversation: Conversation, realm: RealmState): AnnotatedString {
    if (conversation is Conversation.Direct && conversation.otherUserIds.isEmpty()) {
        return AnnotatedString(stringResource(R.string.compose_placeholder_self))
    }
    val status = (conversation as? Conversation.Direct)?.otherUserIds?.singleOrNull()?.let(realm::statusText).orEmpty()
    val target = if (conversation is Conversation.Direct) composeDirectNames(conversation, realm) else composeTarget(conversation, realm)
    val text = if (status.isNotEmpty()) {
        stringResource(R.string.compose_placeholder_status, target, status)
    } else {
        stringResource(R.string.compose_placeholder, target)
    }
    val style = conversation.nameStyle ?: return text.withTopicCheck((conversation as? Conversation.Topic)?.topic)
    val start = text.lastIndexOf(realm.emptyTopicName).takeIf { it >= 0 } ?: return AnnotatedString(text)
    return AnnotatedString(text, listOf(AnnotatedString.Range(SpanStyle(fontStyle = style), start, start + realm.emptyTopicName.length)))
}

class FeedActions(
    val loadOlder: () -> Unit = {},
    val loadNewer: () -> Unit = {},
    val retry: () -> Unit = {},
    val jumpToNewest: () -> Unit = {},
    val markAllRead: () -> Unit = {},
    val onSeen: (List<Long>) -> Unit = {},
    val retrySend: (String) -> Unit = {},
    val discard: (String) -> Unit = {},
    val toggleReaction: (Message, Emoji) -> Unit = { _, _ -> },
    val onShowReactors: (Message, Emoji) -> Unit = { _, _ -> },
    /** The image the image viewer showed last, once, for the list to show it as it comes back. */
    val takeFocus: () -> ViewedImage? = { null },
    val onOpenReminder: (Reminder) -> Unit = {},
    /** Shows a collapsed message again. */
    val expand: (Message) -> Unit = {},
    /** A day in the feed was tapped, to scroll to another. */
    val onDate: (LocalDate) -> Unit = {},
)

@Composable
fun FeedContent(
    narrow: Narrow,
    state: FeedUiState?,
    status: ConnectionStatus,
    changes: FeedChanges,
    actions: FeedActions,
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    onLongPress: (Message) -> Unit,
    page: ChannelPage? = null,
    /** The message whose menu is open, which the menu shows in place of its row. */
    pressed: PressedMessage? = null,
    /** What opened the feed, for the place of the message it opens at. */
    opened: Screen.Feed? = null,
    found: FoundFeed? = null,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    composeBox: (@Composable (RealmState) -> Unit)? = null,
) {
    val shown = shownChannel(narrow.channelId, state?.realm, status)
    // The messages may still be on their way out.
    val isGone = shown.isGone && state?.items.isNullOrEmpty()
    FeedScaffold(
        narrow, state, status, shown.channel, isGone, changes, actions, onBack, onNavigate, onLongPress, page,
        pressed, opened, found, snackbar,
        // What you wrote is among the drafts.
        composeBox.takeIf { !isGone },
    )
}

/** The channel a feed is about, or null for one of all channels or of direct messages. */
private val Narrow.channelId: Int?
    get() = when (this) {
        is Narrow.InChannel -> channelId
        is Narrow.InConversation -> (conversation as? Conversation.Topic)?.channelId
        else -> null
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedScaffold(
    narrow: Narrow,
    state: FeedUiState?,
    status: ConnectionStatus,
    /** As it last was, if it's gone. */
    channel: Channel?,
    isGone: Boolean,
    changes: FeedChanges,
    actions: FeedActions,
    onBack: (() -> Unit)?,
    onNavigate: (Screen) -> Unit,
    onLongPress: (Message) -> Unit,
    page: ChannelPage?,
    pressed: PressedMessage?,
    opened: Screen.Feed?,
    found: FoundFeed?,
    snackbar: SnackbarHostState,
    composeBox: (@Composable (RealmState) -> Unit)?,
) {
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    if (showsInfo && channel != null && state != null) ChannelInfoSheet(channel, state.realm) { showsInfo = false }
    Scaffold(
        topBar = topBar@{
            if (found != null) return@topBar
            TopAppBar(
                modifier = page?.topBar ?: Modifier,
                title = { FeedTitle(narrow, state?.realm, channel, onNavigate) },
                navigationIcon = {
                    if (onBack != null) {
                        AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp)
                    }
                },
                actions = {
                    FeedMenu(narrow, actions, onNavigate, onShowInfo = { showsInfo = true }.takeIf { channel != null })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.feedTopBar),
            )
        },
        snackbarHost = {
            if (composeBox == null) TopicSnackbarHost(snackbar, page?.run { slide.padding(bottom = switchTop) } ?: Modifier)
        },
        // The topics show beside the feed during a swipe, and the search has a background of its own.
        containerColor = if (page == null && found == null) ZulixTheme.colors.background else Color.Transparent,
    ) { padding ->
        // With a text box, the bottom is the box's to fill, in its own color.
        val bars = if (composeBox != null) padding.withoutBottom() else padding.behindGestureBar()
        Column((page?.slide ?: Modifier).padding(bars).consumeWindowInsets(bars).fillMaxSize().imePadding()) {
            Box(Modifier.weight(1f).padding(top = if (found == null) 0.dp else FoundLineHeight)) {
                // With its margins, once it has been shown.
                var noticeHeight by remember { mutableIntStateOf(0) }
                val noticeRoom = with(LocalDensity.current) { noticeRoom().roundToPx() }
                // Below the bar stuck to the top, which names the messages under it.
                val hasBars = if (found == null) narrow !is Narrow.InConversation else found.look == SearchResults.FEED
                val barHeight = if (hasBars) RecipientBarHeight else 0.dp
                val feed = state?.feed
                val error = feed?.error
                if (feed?.isLoaded == true) StartContentShown()
                when {
                    isGone -> EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.channel_gone))

                    found != null && (state == null || feed == null || (!feed.isLoaded && error == null)) -> FoundLoading()

                    // A tab may be the first screen after a start, which tells what it waits for.
                    state == null || feed == null || (!feed.isLoaded && error == null) ->
                        LoadingSpinner(Modifier.fillMaxSize().padding(32.dp), isSlow = status == ConnectionStatus.CONNECTING) {
                            if (onBack == null) StartupTasks()
                        }

                    !feed.isLoaded && error != null && found != null -> FoundFailed(error, status, actions.retry)

                    !feed.isLoaded && error != null -> EmptyState(
                        R.drawable.ic_symbol_error,
                        errorMessage(error),
                        action = stringResource(R.string.retry),
                        onAction = actions.retry,
                    )

                    state.items.isEmpty() && found != null -> found.empty(state.realm)

                    state.items.isEmpty() -> EmptyState(R.drawable.ic_all_messages, stringResource(R.string.feed_empty))

                    found != null && found.look == SearchResults.CARDS -> key(state.opening) {
                        FoundCards(
                            narrow,
                            state,
                            found,
                            actions,
                            onLongPress,
                            onOpen = { conversation, messageId ->
                                found.onOpened()
                                onNavigate(conversation.toScreen().copy(messageId = messageId))
                            },
                            topPadding = noticeRoomOnceShown(status),
                            bottomPadding = padding.bottomBehind(bars),
                        )
                    }

                    // Opened again elsewhere, it scrolls from there.
                    else -> key(state.opening) {
                        MessageList(
                            narrow,
                            state,
                            changes,
                            actions,
                            onNavigate,
                            onLongPress,
                            pressed,
                            opened,
                            found,
                            page,
                            bottomPadding = if (composeBox == null) padding.bottomBehind(bars) + (page?.room ?: 0.dp) else 0.dp,
                            // At the top end of a list from the bottom up, so nothing moves when it comes.
                            topPadding = noticeRoomOnceShown(status).let { if (it > 0.dp) it + barHeight else it },
                            barHeight = barHeight,
                            noticeHeight = if (!status.hasNotice) 0 else noticeHeight.takeIf { it > 0 } ?: noticeRoom,
                        )
                    }
                }
                // At the top, as the bottom is where you read and write.
                // A search that couldn't start says it itself.
                if (found == null || feed?.isLoaded == true) {
                    ConnectionNotice(
                        status,
                        Modifier.align(Alignment.TopCenter).padding(top = barHeight).onSizeChanged { noticeHeight = it.height }.padding(
                            NoticeMargin,
                        ),
                    )
                }
                // Above the text box and the keyboard, rather than on or behind them.
                if (composeBox != null) TopicSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            if (state != null && composeBox != null) {
                TypingNotice(state)
                composeBox(state.realm)
                Spacer(
                    Modifier.fillMaxWidth().background(ZulixTheme.colors.composeArea).windowInsetsBottomHeight(WindowInsets.navigationBars),
                )
            }
        }
    }
}

@Composable
private fun FeedTitle(narrow: Narrow, realm: RealmState?, channel: Channel?, onNavigate: (Screen) -> Unit) {
    @Composable
    fun title(text: String, modifier: Modifier = Modifier) = Text(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)

    // Someone's name opens their card.
    @Composable
    fun personTitle(text: String, userId: Int) {
        val open = LocalContentEnvironment.current.onOpenPerson
        val label = stringResource(R.string.person_open_short)
        title(text, modifier = Modifier.clickable(onClickLabel = label) { open(userId, null) }.heightIn(min = 48.dp).wrapContentHeight())
    }
    when (narrow) {
        Narrow.CombinedFeed -> title(stringResource(R.string.combined_feed))

        Narrow.Mentions -> title(stringResource(R.string.mentions))

        Narrow.Reactions -> title(stringResource(R.string.reactions))

        Narrow.Starred -> title(stringResource(R.string.starred))

        Narrow.AllDirect -> title(stringResource(R.string.direct_message_feed))

        is Narrow.SentBy -> personTitle(
            if (narrow.userId == realm?.selfUserId) {
                stringResource(R.string.messages_sent_by_you)
            } else {
                val person = realm?.let { conversationTitle(Conversation.Direct.of(listOf(narrow.userId), it.selfUserId), it) }
                stringResource(R.string.messages_sent_by, person.orEmpty())
            },
            narrow.userId,
        )

        is Narrow.InChannel -> ChannelBarTitle(channel) { withSymbol ->
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (withSymbol) ChannelIcon(channel)
                    Text(channel?.name.orEmpty(), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (channel?.isArchived == true) ArchivedMark(LocalTextStyle.current)
                }
                Text(stringResource(R.string.channel_feed), style = MaterialTheme.typography.bodySmall, color = ZulixTheme.colors.textMuted)
            }
        }

        is Narrow.InConversation -> when (val conversation = narrow.conversation) {
            is Conversation.Direct -> {
                val name = realm?.let { conversationTitle(conversation, it) }.orEmpty()
                val people = realm?.let { conversation.recipientIds(it.selfUserId) }
                if (people?.size == 1) personTitle(name, people.single()) else title(name)
            }

            is Conversation.Topic -> ChannelBarTitle(channel) { withSymbol ->
                Column {
                    val generalChatOnly = channel?.isGeneralChatOnly == true
                    Box(Modifier.channelClickable(conversation.channelId, onNavigate, generalChatOnly = generalChatOnly)) {
                        ChannelLabel(channel, withSymbol = withSymbol)
                    }
                    Text(
                        if (realm != null) topicNameText(conversation.topic, realm) else AnnotatedString(conversation.topic),
                        fontStyle = conversation.nameStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // The search screen has it in its field instead.
        is Narrow.Search -> Unit
    }
}

@Composable
private fun FeedMenu(narrow: Narrow, actions: FeedActions, onNavigate: (Screen) -> Unit, onShowInfo: (() -> Unit)?) {
    // As the web app's can_mark_messages_read.
    if (narrow == Narrow.Starred || narrow == Narrow.Mentions || narrow == Narrow.Reactions || narrow is Narrow.SentBy) return
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true }, iconSize = 24.dp)
        AppMenu(isOpen, { isOpen = false }) {
            SearchHereItem(narrow) {
                isOpen = false
                onNavigate(Screen.Search(narrow))
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.mark_all_read)) },
                leadingIcon = { AppIcon(R.drawable.ic_symbol_mark_chat_read, tint = ZulixTheme.colors.menuIcon) },
                onClick = {
                    isOpen = false
                    actions.markAllRead()
                },
            )
            val topic = (narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic
            if (topic != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.channel_feed)) },
                    leadingIcon = { AppIcon(R.drawable.ic_all_messages, tint = ZulixTheme.colors.menuIcon) },
                    onClick = {
                        isOpen = false
                        onNavigate(Screen.Feed(Narrow.InChannel(topic.channelId)))
                    },
                )
            }
            if (onShowInfo != null) {
                ChannelInfoItem {
                    isOpen = false
                    onShowInfo()
                }
            }
        }
    }
}

@Composable
private fun MessageList(
    narrow: Narrow,
    state: FeedUiState,
    feedChanges: FeedChanges,
    actions: FeedActions,
    onNavigate: (Screen) -> Unit,
    onLongPress: (Message) -> Unit,
    pressed: PressedMessage?,
    opened: Screen.Feed?,
    found: FoundFeed?,
    page: ChannelPage?,
    bottomPadding: Dp,
    topPadding: Dp,
    /** Of the recipient bar stuck to the top, or 0 in a conversation, which has none. */
    barHeight: Dp,
    /** How much of the feed the notice covers now, below that bar, in pixels. */
    noticeHeight: Int,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val items = state.items
    val feed = state.feed
    val realm = state.realm
    val scope = rememberCoroutineScope()
    // The rows before the newest message: the note that the channel is archived.
    val noteRows = if (feed.hasNewest && narrow.channelId?.let(realm::channel)?.isArchived == true) 1 else 0

    // Opens with the first unread message about a quarter of the way down, the newest at the bottom
    // otherwise. A message opened from another feed stays where it was there, unless the text box
    // would cover its start.
    val placedBottom = with(LocalDensity.current) {
        opened?.place?.takeIf { opened.messageId == feed.initialAnchor && it.top + 48.dp.toPx() <= constraints.maxHeight }
            ?.let { it.bottom - constraints.maxHeight + (FeedPadding + bottomPadding).roundToPx() }
    }
    val anchorIndex = feed.initialAnchor
        ?.let { anchor -> items.indexOfFirst { it is FeedItem.Posted && it.message.id <= anchor } }?.coerceAtLeast(0)
    // After scrolling to a day, its date is at the top, however tall its first message is.
    val dateBottom = with(LocalDensity.current) { constraints.maxHeight - (topPadding + bottomPadding + DateRoom).roundToPx() }
    val dateIndex = anchorIndex?.takeIf { state.opening > 0 }?.plus(1)
        ?.takeIf { items.getOrNull(it) is FeedItem.Date || items.getOrNull(it) is FeedItem.Recipient }
    val bar = with(LocalDensity.current) { barHeight.roundToPx() }
    val barGap = with(LocalDensity.current) { RecipientBarGap.roundToPx() }
    val height = constraints.maxHeight
    val end = with(LocalDensity.current) { height - (FeedPadding + bottomPadding).roundToPx() }
    // With bars, exactly where the stuck one is, or right below it for a day further on in a conversation.
    val dateTop = when {
        bar == 0 || dateIndex == null -> null
        noticeHeight > 0 -> bar + noticeHeight
        items[dateIndex] is FeedItem.Recipient -> -barGap
        else -> bar
    }
    // Offsets count from the end of the last row, which is this much higher with the switch below it.
    val room = with(LocalDensity.current) { (page?.room ?: 0.dp).roundToPx() }
    val list = rememberLazyListState(
        // By the row above, as the date's isn't measured yet. If there is none, the feed starts there.
        initialFirstVisibleItemIndex = (dateIndex?.plus(if (dateTop != null) 1 else 0) ?: anchorIndex)?.plus(noteRows) ?: 0,
        initialFirstVisibleItemScrollOffset = when {
            dateTop != null -> dateTop - end
            dateIndex != null -> -dateBottom
            anchorIndex != null -> placedBottom ?: (room - constraints.maxHeight * 3 / 4)
            else -> 0
        },
    )

    // For keeping an edge of a message in place as it grows or shrinks.
    val shape = with(LocalDensity.current) { Triple(constraints, density, fontScale) }
    val newerError = feed.error?.takeIf { feed.isErrorNewer }
    val rowsBefore = (if (feed.isLoadingNewer || newerError != null) 1 else 0) + noteRows
    val stuckBar = rememberStuckBar(list, bar, barGap, items, rowsBefore)
    val covered by rememberUpdatedState(bar + noticeHeight)
    val viewport = remember(list, stuckBar) { FeedViewport(list, scope, feedChanges, shape, bar, { covered }, stuckBar?.interactions) }

    // Back from the image viewer: at the message of the image it showed last, its end a third of
    // the way up, or further along where the image wouldn't be in view then.
    // Before the first layout, so the list never shows where it was first.
    val focus = remember(list) {
        actions.takeFocus().also { focus ->
            if (focus == null) {
                viewport.bringBack(items, rowsBefore, end)
            } else {
                val index = items.indexOfFirst { it is FeedItem.Posted && it.message.id == focus.messageId }
                if (index >= 0) list.requestScrollToItem(index + rowsBefore, room - height / 3)
            }
        }
    }
    LaunchedEffect(viewport) { viewport.watchBroughtUp() }

    HoldPlace(list, items, rowsBefore, viewport)
    MarkSeen(list, stuckBar, items, isPaused = pressed != null || found?.isReading == false, page, actions.onSeen)
    LoadAtEdges(list, actions)
    FollowNewest(list, items, feed.hasNewest, viewport)
    ShowNote(list, noteRows)
    page?.WholeAtEnd { !list.canScrollBackward }

    // Short conversations sit at the bottom, so the space above should look like part of them.
    val background = when ((narrow as? Narrow.InConversation)?.conversation.takeIf { found == null }) {
        is Conversation.Topic -> ZulixTheme.colors.messageBackground
        is Conversation.Direct -> ZulixTheme.colors.directMessageBackground
        null -> ZulixTheme.colors.feedBackground
    }
    // For condensing long messages, read when they're measured and without following it.
    val viewportHeight = remember(list) { { Snapshot.withoutReadObservation { list.layoutInfo.viewportSize.height } } }
    // The web app goes to an earlier unread message instead, if there is one. Here it
    // stays unread when skipped, so the message you were looking at opens.
    val openAt = { conversation: Conversation, messageId: Long? ->
        found?.onOpened?.invoke()
        onNavigate(conversation.toScreen().copy(messageId = messageId, place = messageId?.let(list::placeOf)))
    }
    val feedBar: @Composable (Conversation, LocalDate, () -> Long?, Modifier) -> Unit = { conversation, date, messageBelow, modifier ->
        RecipientHeader(
            conversation,
            date,
            realm,
            showChannel = narrow !is Narrow.InChannel,
            onClick = { openAt(conversation, messageBelow()) },
            modifier = modifier,
            onDateClick = { actions.onDate(date) },
            matches = if (feed.topicMatches.isEmpty()) emptyList() else feed.topicMatches[messageBelow()].orEmpty(),
        )
    }
    // An image opens with the others in the feed, to swipe through.
    val environment = LocalContentEnvironment.current
    val shownItems by rememberUpdatedState(items)
    val feedEnvironment = remember(environment) {
        environment.copy(onOpenImage = { image -> openWithOthers(image, shownItems, environment) })
    }
    CompositionLocalProvider(LocalFeedViewportHeight provides viewportHeight, LocalContentEnvironment provides feedEnvironment) {
        LazyColumn(
            Modifier.fillMaxSize().background(background).onPlaced { viewport.coordinates = it },
            list,
            PaddingValues(top = FeedPadding + topPadding, bottom = FeedPadding + bottomPadding),
            reverseLayout = true,
        ) {
            if (noteRows > 0) item(key = "archived") { ArchivedNote() }
            if (feed.isLoadingNewer) {
                item(key = NEWER_ROW) { EdgeProgress() }
            } else if (newerError != null) {
                item(key = NEWER_ROW) {
                    PagingFailed(R.string.newer_failed, newerError, actions.loadNewer)
                }
            }
            items(items, key = { it.key }, contentType = { it::class }) { item ->
                when (item) {
                    is FeedItem.Posted -> {
                        val changes = feedChanges.of(item.message)
                        val inFeed = remember(viewport, item.key) { viewport.message(item.key) }
                        val toShow = remember(viewport, item.key) {
                            focus?.takeIf { it.messageId == item.message.id }?.spotKey
                                ?.let { spotKey -> PictureToShow(spotKey) { viewport.bringIntoView(item.key, it) } }
                        }
                        if (toShow != null) {
                            LaunchedEffect(toShow) {
                                // Laid out by then, if it's there.
                                repeat(2) { withFrameNanos {} }
                                toShow.giveUp()
                            }
                        }
                        CompositionLocalProvider(
                            LocalMessageInFeed provides inFeed,
                            LocalPictureToShow provides toShow,
                            LocalMessageChanges provides changes,
                        ) {
                            MessageRow(
                                item,
                                realm.users[item.message.senderId],
                                changes.length,
                                { onLongPress(item.message) },
                                onReact = { actions.toggleReaction(item.message, it) },
                                canReact = (item.message.conversation as? Conversation.Topic)
                                    ?.let { realm.channel(it.channelId) }?.isArchived != true,
                                onShowReactors = { actions.onShowReactors(item.message, it) },
                                onExpand = { actions.expand(item.message) },
                                modifier = if (pressed?.message?.id == item.message.id) {
                                    Modifier.pressedRow(pressed) {
                                        viewport.top + (stuckBar?.bottom ?: 0)
                                    }
                                } else {
                                    Modifier
                                },
                                statusEmoji = realm.statusEmojiOf(item.message.senderId),
                                history = editHistoryLink(item.message, realm, onNavigate),
                                onOpenReminder = actions.onOpenReminder,
                                onClick = found?.let { { openAt(item.message.conversation, item.message.id) } },
                            )
                        }
                    }

                    is FeedItem.Outgoing -> OutgoingRow(
                        item,
                        realm.users[realm.selfUserId],
                        onRetry = { actions.retrySend(item.message.localId) },
                        onDiscard = { actions.discard(item.message.localId) },
                        statusEmoji = realm.statusEmojiOf(realm.selfUserId),
                    )

                    is FeedItem.Date -> DateDivider(item.date, background, onClick = { actions.onDate(item.date) })

                    is FeedItem.Recipient ->
                        feedBar(item.conversation, item.date, { item.firstMessageId }, Modifier.padding(top = RecipientBarGap))
                }
            }
            val error = feed.error
            val olderError = error?.takeIf { !feed.isErrorNewer && !feed.hasOldest }
            if (feed.isLoadingOlder || feed.isCheckingOlder || olderError != null) {
                // Above the oldest message shown, which stays where it is as older ones come.
                item(key = "older") {
                    // Trying again leaves the row as tall as it was, or the messages would move up and down again.
                    var height by remember { mutableIntStateOf(0) }
                    val asTall = with(LocalDensity.current) { height.toDp() }
                    Box(Modifier.onSizeChanged { height = it.height }.heightIn(min = asTall), Alignment.Center) {
                        if (feed.isLoadingOlder || feed.isCheckingOlder || olderError == null) {
                            LoadingOlder()
                        } else {
                            PagingFailed(R.string.older_failed, olderError, actions.loadOlder)
                        }
                    }
                }
            }
        }
    }

    if (stuckBar != null) {
        StuckBarView(stuckBar, list) { bar -> feedBar(bar.conversation, bar.date, stuckBar::messageId, Modifier) }
    }

    val isAwayFromNewest by remember(feed.hasNewest) { derivedStateOf { !feed.hasNewest || list.firstVisibleItemIndex > 3 } }
    AnimatedVisibility(
        isAwayFromNewest,
        // It takes up 48 dp, 4 dp on each side more than it shows. Beside the switch, that's level with it.
        Modifier.align(Alignment.BottomEnd).padding(
            end = if (page == null) 12.dp else 8.dp,
            bottom = bottomPadding + if (page == null) 12.dp else page.below(48.dp) - page.room,
        ),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        SmallFloatingActionButton(
            onClick = { if (feed.hasNewest) scope.launch { list.animateScrollToItem(0) } else actions.jumpToNewest() },
            containerColor = ZulixTheme.colors.composeArea,
            contentColor = ZulixTheme.colors.scrollButtonIcon,
        ) { AppIcon(R.drawable.ic_chevron_down, contentDescription = stringResource(R.string.jump_to_newest)) }
    }
}

private val FeedPadding = 8.dp

/** From the top of the feed to the bottom of the date it scrolled to. */
private val DateRoom = 64.dp

/** Where [messageId] is on screen, if it is. In a list from the bottom up, offsets count up from the padding below. */
private fun LazyListState.placeOf(messageId: Long): MessagePlace? {
    val info = layoutInfo
    val row = info.visibleItemsInfo.find { it.key == messageId } ?: return null
    val bottom = info.viewportSize.height - info.beforeContentPadding - row.offset
    return MessagePlace(top = bottom - row.size, bottom = bottom)
}

/** Opens [image] in the image viewer, which pages through the feed's other images too. */
private fun openWithOthers(image: Image, items: List<FeedItem>, environment: ContentEnvironment) {
    // The same picture can be in two messages: the one tapped is that very object.
    val message = items.firstNotNullOfOrNull { item ->
        (item as? FeedItem.Posted)?.message?.takeIf { message -> viewerImages(listOf(message), environment).any { it.first === image } }
    }
    val found = message?.let { viewerImages(listOf(it), environment) }.orEmpty()
    val viewed = found.firstOrNull { it.first === image } ?: return environment.onOpenImage(image)
    environment.onOpenInGallery(viewed.second)
}

/** While the server is asked about what's older than the messages shown. */
@Composable
internal fun LoadingOlder() = Text(
    stringResource(R.string.loading_older),
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    style = MaterialTheme.typography.bodySmall,
    color = ZulixTheme.colors.textMuted,
    textAlign = TextAlign.Center,
)

/** At an end of the feed that isn't the end of the history. It goes on by itself once the connection is back. */
@Composable
internal fun PagingFailed(@StringRes text: Int, error: Throwable, onRetry: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    // The notice about the connection says why, but not why the server refused.
    val reason = (error as? ZulipException)?.message?.let { " $it" }.orEmpty()
    RequestError(stringResource(text) + reason, style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center))
    TextButton(onRetry) { Text(stringResource(R.string.retry)) }
}

/** Below the newest message, where the web app has it too (bookend.hbs). */
@Composable
private fun ArchivedNote() = Text(
    stringResource(R.string.channel_archived),
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    color = ZulixTheme.colors.textMuted,
    style = MaterialTheme.typography.bodySmall,
    textAlign = TextAlign.Center,
)

@Composable
private fun EdgeProgress() = Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
}

/**
 * Keeps the rows on screen where they are when others come below them. The list does so itself,
 * but for three things: many rows at once, as after a time without a connection, since it looks
 * through only about 100 either way for the row it's held to; the line below the newest message while
 * more load, which it would hold instead of that message; and the room under the last message
 * of a run, which gets smaller when the run goes on ([edgeRoom]). The list holds the row's bottom
 * edge, so its text would move by that. [before] is how many rows the list has before [items].
 */
@Composable
private fun HoldPlace(list: LazyListState, items: List<FeedItem>, before: Int, viewport: FeedViewport) {
    val previous = remember(list) { arrayOf(items) }
    val room = with(LocalDensity.current) { edgeRoom(this) }
    // Before the new rows are laid out.
    SideEffect {
        val old = previous[0]
        previous[0] = items
        // A message that's opening or closing has its own place.
        if (viewport.holdAmong(items, before) || old === items) return@SideEffect
        val visible = list.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull { it.index == list.firstVisibleItemIndex } ?: return@SideEffect
        // With the line for newer ones at the bottom, the message above it is the one to hold.
        val isAboveLine = first.key == NEWER_ROW
        val row = if (isAboveLine) visible.firstOrNull { it.index == first.index + 1 } ?: return@SideEffect else first
        val index = row.index
        val key = row.key
        if (!isAboveLine && items.getOrNull(index - before)?.key == key) return@SideEffect
        val now = items.indexOfFirst { it.key == key } + before
        // Gone, or nothing came below it.
        if (now < before || (isAboveLine && now == before)) return@SideEffect
        val offset = if (isAboveLine) -row.offset else list.firstVisibleItemScrollOffset
        val wasEdge = old.firstOrNull { it.key == key }?.isBottomEdge
        val isEdge = items[now - before].isBottomEdge
        val shrunkBy = if (wasEdge == null || isEdge == null || wasEdge == isEdge) {
            0
        } else if (wasEdge) {
            room
        } else {
            -room
        }
        // Asking for a place ends a scroll under way, during which a few pixels don't show.
        if (isAboveLine || abs(now - index) >= FAR || (shrunkBy != 0 && !list.isScrollInProgress)) {
            list.requestScrollToItem(now, offset - shrunkBy)
        }
    }
}

/** The key of the line below the newest message while more load, or if they can't. */
private const val NEWER_ROW = "newer"

/** Fewer rows than a list looks through by itself for the one it's held to. */
private const val FAR = 90

/** How much of a message has to show for it to count as seen, unless it's all there is. */
private val SeenHeight = 24.dp

/** Reports messages as seen only while the app is really in front. */
@Composable
private fun MarkSeen(
    list: LazyListState,
    stuckBar: StuckBar?,
    items: List<FeedItem>,
    /** While a message's menu covers the feed: hiding the keyboard for it brings more messages into the list. */
    isPaused: Boolean,
    page: ChannelPage?,
    onSeen: (List<Long>) -> Unit,
) {
    // Looked up by the visible rows' keys, so a scroll frame doesn't walk the whole window.
    val messages = remember(items) {
        HashMap<Any, Message>(items.size * 2).apply { for (item in items) if (item is FeedItem.Posted) put(item.key, item.message) }
    }
    val latestMessages by rememberUpdatedState(messages)
    val paused by rememberUpdatedState(isPaused)
    val owner = LocalLifecycleOwner.current
    val enough = with(LocalDensity.current) { SeenHeight.roundToPx() }
    val density = LocalDensity.current
    LaunchedEffect(list, stuckBar, page, owner, density) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow {
                // A feed that peeks in during a swipe from the topics isn't open yet.
                val byKey = if (paused || page?.isOpen == false) emptyMap() else latestMessages
                val layout = list.layoutInfo
                // What the stuck bar and the switch cover isn't seen.
                val top = layout.viewportEndOffset - (stuckBar?.bottom ?: 0)
                val bottom = layout.viewportStartOffset + with(density) { (page?.covered ?: 0.dp).roundToPx() }
                layout.visibleItemsInfo.mapNotNull { row ->
                    // One that came below the newest you were reading peeks out by a few pixels.
                    val shown = minOf(row.offset + row.size, top) - maxOf(row.offset, bottom)
                    byKey[row.key]?.takeIf { !it.isRead && shown >= minOf(row.size, enough) }?.id
                }
            }.distinctUntilChanged().filter { it.isNotEmpty() }.collect(onSeen)
        }
    }
}

@Composable
private fun LoadAtEdges(list: LazyListState, actions: FeedActions) {
    LaunchedEffect(list) {
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            Triple(last >= info.totalItemsCount - EDGE, list.firstVisibleItemIndex < EDGE, info.totalItemsCount)
        }.distinctUntilChanged().collect { (isNearOldest, isNearNewest, _) ->
            if (isNearOldest) actions.loadOlder()
            if (isNearNewest) actions.loadNewer()
        }
    }
}

private const val EDGE = 15

/** Rows, so a message or two with a date and the like above them are fewer. */
private const val MANY_AT_ONCE = 6

/**
 * Stays at the bottom when a message arrives there, and goes there when you send one. When many
 * come at once, as after a time without a connection, it stays where you were reading, with the
 * first of them right below. It also stays at a message you're reading from its start, where
 * "Show more" brought you.
 */
@Composable
private fun FollowNewest(list: LazyListState, items: List<FeedItem>, hasNewest: Boolean, viewport: FeedViewport) {
    val newest = items.firstOrNull()
    var previousKey by remember { mutableStateOf(newest?.key) }
    LaunchedEffect(newest?.key) {
        if (newest?.key == previousKey) return@LaunchedEffect
        val arrived = items.indexOfFirst { it.key == previousKey }
        previousKey = newest?.key
        if (newest !is FeedItem.Outgoing && (arrived > MANY_AT_ONCE || viewport.isAtBroughtUp)) return@LaunchedEffect
        // The list holds its place by key, so an item that was at the bottom is now just above it.
        if (hasNewest && (newest is FeedItem.Outgoing || list.firstVisibleItemIndex <= 3)) list.animateScrollToItem(0)
    }
}

/** Brings a note that comes below the newest message into view if you were at the very end. */
@Composable
private fun ShowNote(list: LazyListState, noteRows: Int) {
    var previous by remember { mutableIntStateOf(noteRows) }
    LaunchedEffect(noteRows) {
        val isNew = noteRows > previous
        previous = noteRows
        if (isNew && list.firstVisibleItemIndex <= noteRows && list.firstVisibleItemScrollOffset <= 0) list.animateScrollToItem(0)
    }
}

@Composable
private fun TypingNotice(state: FeedUiState) {
    val typing = state.typing - state.realm.mutedUserIds
    if (typing.isEmpty()) return
    val names = typing.map(state.realm::userName).sorted()
    Text(
        if (names.size > 3) {
            stringResource(R.string.typing_many)
        } else {
            pluralStringResource(R.plurals.typing, names.size, names.joinToString(", "))
        },
        Modifier.fillMaxWidth().background(ZulixTheme.colors.composeArea).padding(start = 16.dp, end = 16.dp, top = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        color = ZulixTheme.colors.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
