package dev.ondt.zulix.ui.feed

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.core.content.getSystemService
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.ConversationTrail
import dev.ondt.zulix.ui.LocalConversationTrail
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.MessagePlace
import dev.ondt.zulix.ui.NoPresence
import dev.ondt.zulix.ui.Place
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.StillButtons
import dev.ondt.zulix.ui.channel.ChannelPage
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.channel.LocalBannerBelow
import dev.ondt.zulix.ui.channel.channelInfoAction
import dev.ondt.zulix.ui.channel.shownChannel
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.BannerPage
import dev.ondt.zulix.ui.components.BesideButton
import dev.ondt.zulix.ui.components.ChannelBarTitle
import dev.ondt.zulix.ui.components.ConnectionBannerStrip
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.FloatingButtonSize
import dev.ondt.zulix.ui.components.FloatingButtonVisibility
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.LocalBannerHost
import dev.ondt.zulix.ui.components.LocalNameLinks
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.MovingPadding
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NameSnackbar
import dev.ondt.zulix.ui.components.NameSnackbarHost
import dev.ondt.zulix.ui.components.PageTitle
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.TellBannerHost
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TextActionInset
import dev.ondt.zulix.ui.components.TightReach
import dev.ondt.zulix.ui.components.ViewAbout
import dev.ondt.zulix.ui.components.WithCheckingLine
import dev.ondt.zulix.ui.components.barTitle
import dev.ondt.zulix.ui.components.barTitleLines
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.connectionBannerHeight
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.holdable
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.onHold
import dev.ondt.zulix.ui.components.rememberBannerRise
import dev.ondt.zulix.ui.components.rememberConversationNamer
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.rememberNameLinks
import dev.ondt.zulix.ui.components.withoutBottom
import dev.ondt.zulix.ui.compose.BoxBelow
import dev.ondt.zulix.ui.compose.BoxExpansion
import dev.ondt.zulix.ui.compose.BoxOpening
import dev.ondt.zulix.ui.compose.ScheduleStep
import dev.ondt.zulix.ui.compose.SendToSheet
import dev.ondt.zulix.ui.compose.insertWord
import dev.ondt.zulix.ui.compose.offerBack
import dev.ondt.zulix.ui.compose.rememberBoxOpening
import dev.ondt.zulix.ui.compose.rememberKeyboardInsets
import dev.ondt.zulix.ui.compose.scheduledTime
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.FeedChanges
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.LocalFeedViewportHeight
import dev.ondt.zulix.ui.content.LocalMessageChanges
import dev.ondt.zulix.ui.content.LocalMessageInFeed
import dev.ondt.zulix.ui.content.LocalPictureToShow
import dev.ondt.zulix.ui.content.PictureToShow
import dev.ondt.zulix.ui.content.RowFocus
import dev.ondt.zulix.ui.content.hasThisImage
import dev.ondt.zulix.ui.content.toViewer
import dev.ondt.zulix.ui.content.viewerMedia
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.home.ConversationSheet
import dev.ondt.zulix.ui.home.HeldConversation
import dev.ondt.zulix.ui.home.MarkAllReadDialog
import dev.ondt.zulix.ui.home.StartContentShown
import dev.ondt.zulix.ui.home.StartupSteps
import dev.ondt.zulix.ui.home.TopicSheet
import dev.ondt.zulix.ui.home.conversationTitle
import dev.ondt.zulix.ui.home.partsToRead
import dev.ondt.zulix.ui.home.question
import dev.ondt.zulix.ui.home.rememberHeld
import dev.ondt.zulix.ui.invite.rememberShare
import dev.ondt.zulix.ui.move.TellMoves
import dev.ondt.zulix.ui.newconversation.WithComposeMenu
import dev.ondt.zulix.ui.orPlace
import dev.ondt.zulix.ui.organizations.AboveWayBack
import dev.ondt.zulix.ui.organizations.LocalWayBack
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.scheduled.tell
import dev.ondt.zulix.ui.search.searchHereAction
import dev.ondt.zulix.ui.sliced
import dev.ondt.zulix.ui.stillButton
import dev.ondt.zulix.ui.swipesToSide
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toMessage
import dev.ondt.zulix.ui.toScreen
import dev.ondt.zulix.ui.widget.LocalWidgetHost
import dev.ondt.zulix.ui.widget.copyText
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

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
    viewModel: FeedViewModel = LocalPlace.current.let { place ->
        hiltViewModel<FeedViewModel, FeedViewModel.Factory>(key = screen.toString()) {
            it.create(screen, isAhead = page?.isShown == false || Snapshot.withoutReadObservation { place?.isAhead == true })
        }
    },
) {
    val place = LocalPlace.current
    // Not read as state, or all of it would be composed again in the frame in which it comes into view.
    val aheadPlace = remember(place) {
        // It's built only once it has its messages, or they'd all be composed as it comes into view.
        Snapshot.withoutReadObservation { place?.takeIf { it.isAhead } }?.also(Place::onSliced)
    }
    if (aheadPlace != null) {
        LaunchedEffect(viewModel, aheadPlace) {
            val hasSaved = withTimeoutOrNull(SAVED_WAIT) { viewModel.uiState.first { it?.feed?.isLoaded == true } } != null
            // The server is asked early only if there would be nothing to see.
            if (hasSaved) {
                aheadPlace.untilOpen()
            } else {
                aheadPlace.onBuilt()
                aheadPlace.untilShown()
            }
            viewModel.onShown()
        }
    } else if (page?.isShown != false) {
        SideEffect(viewModel::onShown)
    }
    if (page?.hasShown == false) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(viewModel, owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.followFirstUnread() } }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val written = viewModel.writing.text
    var takesFocus by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val namer by rememberUpdatedState(rememberConversationNamer())
    val resources = LocalResources.current
    val context = LocalContext.current

    val follows by viewModel.follows.collectAsStateWithLifecycle()
    val shownList = remember(viewModel) { mutableStateOf<LazyListState?>(null) }
    LaunchedEffect(follows) { follows?.let { onReplace(it.toScreen().at(shownList.value, viewModel.windowNow.hasNewest)) } }
    val memory = hiltViewModel<NextUnreadViewModel>().memory
    LocalConversationTrail.current?.takeIf { NextUnread.after(screen.narrow) != null }?.Follow(
        screen,
        remember(viewModel, screen, memory) {
            {
                val feed = viewModel.windowNow
                val now = viewModel.conversation?.toScreen() ?: screen
                // A hold may have gone past newer ones than those that are loaded.
                val newest = listOfNotNull(feed.messages.lastOrNull()?.id, memory.passed.maxOrNull()).maxOrNull()
                val list = shownList.value?.takeIf { it.layoutInfo.visibleItemsInfo.isNotEmpty() }
                val left = when {
                    // The list may still be on its way there.
                    memory.isHeld -> now.copy(messageId = null, place = null, opensAtNewest = true)

                    // Left before it was laid out, it opens again where it was going to.
                    list == null -> screen.copy(narrow = now.narrow)

                    else -> now.at(list, feed.hasNewest)
                }
                ConversationTrail.Left(left, newest)
            }
        },
    )
    val use24Hour by rememberUpdatedState(LocalContentEnvironment.current.use24HourTime)
    LaunchedEffect(viewModel, page) {
        viewModel.effects.collect { effect ->
            page?.untilShown()
            place?.untilShown()
            when (effect) {
                is FeedEffect.Write -> {
                    val edit = viewModel.edit.value?.takeIf { it.isWritable }
                    if (effect.mention.isNotEmpty()) (edit?.let(viewModel::editText) ?: written).field.insertWord(effect.mention)
                    if (edit == null) takesFocus = true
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

                is FeedEffect.SavedAsDraft -> launch {
                    val result = snackbar.showSnackbar(
                        resources.getString(R.string.draft_saved),
                        actionLabel = resources.getString(R.string.draft_saved_view),
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) onNavigate(Screen.Drafts(effect.conversation))
                }

                is FeedEffect.Sent -> {
                    val conversation = effect.conversation
                    // At the message, like the web app.
                    val open = { onNavigate(Screen.Feed(Narrow.InConversation(conversation), opensAtNewest = true)) }
                    when (viewModel.after(conversation)) {
                        FeedViewModel.After.OPENS -> open()

                        FeedViewModel.After.SHOWN -> Unit

                        FeedViewModel.After.BELOW -> launch {
                            val result = snackbar.showSnackbar(
                                resources.getString(R.string.sent_below),
                                resources.getString(R.string.sent_scroll),
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) viewModel.jumpToNewest()
                        }

                        FeedViewModel.After.ELSEWHERE -> launch {
                            val realm = viewModel.uiState.value?.realm ?: return@launch
                            val (target, names) = namer.of(conversation, realm)
                            suspend fun offerToGo(text: String) {
                                val result = snackbar.showSnackbar(
                                    NameSnackbar(
                                        text,
                                        names,
                                        resources.getString(R.string.sent_go),
                                        SnackbarDuration.Long,
                                    ),
                                )
                                if (result == SnackbarResult.ActionPerformed) open()
                            }
                            val error = viewModel.failure(effect.localId)
                            if (error == null) {
                                offerToGo(resources.getString(R.string.sent_elsewhere, target))
                            } else {
                                offerToGo(resources.getString(R.string.not_sent_elsewhere, target, resources.errorMessage(error)))
                            }
                        }
                    }
                }

                FeedEffect.CannotReply -> launch { snackbar.showSnackbar(resources.getString(R.string.cannot_reply)) }

                is FeedEffect.FilesRemoved -> launch { snackbar.offerBack(effect.text, effect.removed, resources) }

                FeedEffect.OpenedDraft -> takesFocus = true

                is FeedEffect.Scheduled -> launch {
                    snackbar.tell(
                        resources.getString(R.string.schedule_done, resources.scheduledTime(effect.at, use24Hour, inSentence = true)),
                    )
                }

                is FeedEffect.ReminderScheduled -> launch {
                    snackbar.showSnackbar(resources.getString(R.string.reminder_scheduled, resources.fullDateTime(effect.at, use24Hour)))
                }

                // No undo, as the other command does that.
                is FeedEffect.ThemeAnswered -> launch { snackbar.showSnackbar(effect.answer.text(resources)) }

                is FeedEffect.Pinged -> launch { snackbar.showSnackbar(resources.getString(R.string.pinged, effect.milliseconds)) }

                FeedEffect.UnreadNoteOff -> launch { snackbar.showSnackbar(resources.getString(R.string.stays_unread_off)) }

                FeedEffect.CannotPin -> launch { snackbar.showSnackbar(resources.getString(R.string.add_to_home_screen_failed)) }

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
    TellSent(viewModel, snackbar, onNavigate, onBack)
    val realmToRead = state?.realm
    val partToRead = viewModel.partToRead
    if (partToRead != null && realmToRead != null) {
        val close = { viewModel.partToRead = null }
        MarkAllReadDialog(
            realmToRead,
            partToRead.question,
            onConfirm = {
                close()
                viewModel.markPartRead(partToRead)
            },
            onDismiss = close,
        )
    }
    val markAllReadQuestion = viewModel.markAllReadQuestion
    if (viewModel.asksToMarkAllRead && markAllReadQuestion != null && realmToRead != null) {
        val close = { viewModel.asksToMarkAllRead = false }
        MarkAllReadDialog(
            realmToRead,
            markAllReadQuestion,
            onConfirm = {
                close()
                viewModel.confirmRead()
            },
            onDismiss = {
                close()
                viewModel.dismissRead()
            },
        )
    }
    val conversationToRead = viewModel.conversation.takeIf { viewModel.asksToReadConversation }
    if (conversationToRead != null && realmToRead != null) {
        val close = { viewModel.asksToReadConversation = false }
        ReadConversationDialog(
            conversationToRead,
            realmToRead,
            onConfirm = {
                close()
                viewModel.confirmRead()
            },
            onDismiss = {
                close()
                viewModel.dismissRead()
            },
        )
    }
    viewModel.channelUnreadToRead?.let { count ->
        val close = { viewModel.channelUnreadToRead = null }
        QuestionDialog(
            Question.MARK_CHANNEL_READ,
            stringResource(R.string.count_read_title, NAME),
            stringResource(R.string.recent_mark_read),
            {
                close()
                viewModel.confirmRead()
            },
            {
                close()
                viewModel.dismissRead()
            },
            titleNames = listOfNotNull(viewModel.narrow.channelId?.let { realmToRead?.channel(it) }?.let { channelInText(it) }),
        ) { Text(pluralStringResource(R.plurals.mark_read_count, count, count)) }
    }
    if (viewModel.asksToUnstarAll) {
        val close = { viewModel.asksToUnstarAll = false }
        UnstarAllDialog(
            {
                close()
                viewModel.unstarAll()
            },
            close,
        )
    }
    viewModel.unreadToAsk?.let { asked ->
        val close = { viewModel.unreadToAsk = null }
        QuestionDialog(
            Question.MARK_UNREAD,
            asked.count?.let { stringResource(R.string.mark_unread_title_count, it) } ?: stringResource(R.string.mark_unread_title),
            stringResource(R.string.action_mark_unread_short),
            {
                close()
                viewModel.markUnread(asked.messageId)
            },
            close,
        ) { Text(stringResource(R.string.mark_unread_text)) }
    }
    if (page != null) SideEffect { page.onMarkAllRead = viewModel::markAllRead }
    LocalBannerBelow.current?.let { banner ->
        val isLoading = state?.feed?.isLoadingNewer == true
        SideEffect {
            banner.onLoadUpdates = viewModel::loadUpdates
            banner.isLoadingUpdates = isLoading
        }
    }
    val activity = LocalActivity.current as? ZulixActivity
    LifecycleResumeEffect(viewModel, activity) {
        viewModel.setOnScreen(true)
        val locus = viewModel.locus
        locus?.let { activity?.showLocus(it) }
        onPauseOrDispose {
            viewModel.setOnScreen(false)
            locus?.let { activity?.hideLocus(it) }
        }
    }
    LifecycleStartEffect(viewModel, activity) {
        onStopOrDispose {
            // Once another screen or view covers it, but not another app, nor as the phone turns.
            if (activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true) viewModel.resumeReading()
        }
    }

    var showsAbout by rememberSaveable { mutableStateOf(false) }
    var explainsUnsubscribed by rememberSaveable { mutableStateOf(false) }
    var explainedReason by rememberSaveable { mutableStateOf<UnreadReason?>(null) }
    FollowSelection(viewModel.selected, state?.feed?.messages.orEmpty(), isOpen = page?.isOpen != false)
    val selectionRealm by rememberUpdatedState(state?.realm)
    val selectionBar: (@Composable () -> Unit)? = remember(viewModel) {
        @Composable {
            val realm = selectionRealm
            if (realm != null) MessageSelectionBar(viewModel, realm)
        }
    }.takeIf { viewModel.selected.isOn }
    (page?.selectionBar ?: found?.selectionBar)?.let { above ->
        DisposableEffect(above, selectionBar) {
            above.value = selectionBar
            onDispose { above.value = null }
        }
    }
    val held = rememberHeld()
    val changes = rememberSaveable(saver = viewModel.changes.saver()) { viewModel.changes }
    // The media viewer opened from here follows this feed.
    val environment = LocalContentEnvironment.current
    val feedEnvironment = remember(environment, screen) {
        environment.copy(onOpenInViewer = { onNavigate(Screen.MediaViewer(listOf(it), feed = screen)) })
    }
    CompositionLocalProvider(LocalWidgetHost provides viewModel.widgets, LocalContentEnvironment provides feedEnvironment) {
        FeedContent(
            narrow = viewModel.conversation?.let(Narrow::InConversation) ?: viewModel.narrow,
            state = state, status = status, changes = changes, snackbar = snackbar,
            actions = remember(viewModel) {
                FeedActions(
                    viewModel.presence,
                    viewModel::loadOlder, viewModel::loadNewer, viewModel::retry, viewModel::jumpToNewest,
                    viewModel::jumpToNewestOnceLoaded,
                    viewModel::markAllRead, viewModel::markAllReadBelow, viewModel::onSeen, viewModel::retrySend, viewModel::discard,
                    viewModel::toggleReaction, viewModel::pickReaction, onShowReactors = { message, emoji ->
                        viewModel.reactorsOf = message.id to emoji
                    },
                    needsWhole = viewModel::needsWhole,
                    firstToReach = { viewModel.firstToReach },
                    onFirstReached = viewModel::onFirstReached,
                    isFirstInView = { viewModel.isFirstInView },
                    onFirstLaidOut = viewModel::onFirstLaidOut,
                    openAt = viewModel::reopenAt,
                    hold = viewModel.hold,
                    askToReadToNewest = viewModel::askToReadToNewest,
                    goesToNewest = { viewModel.goesToNewest },
                    readToNewest = viewModel::readToNewest,
                    focus = viewModel::focusIn,
                    isPassedOver = viewModel::isPassedOver,
                    takeFocus = viewModel::takeFocus,
                    onMediaTouched = viewModel::onMediaTouched,
                    onList = { shownList.value = it },
                    onOpenReminder = viewModel::openReminder,
                    expand = { viewModel.setCollapsed(it, false) },
                    onDate = viewModel::askWhereToScroll,
                    homeScreenRequest = viewModel::homeScreenRequest,
                    link = viewModel::link,
                    onTitle = { showsAbout = true },
                    onUnstarAll = { viewModel.asksToUnstarAll = true },
                    partsToRead = {
                        val shown by viewModel.uiState.collectAsStateWithLifecycle()
                        partsToRead(shown?.realm) { viewModel.partToRead = it }
                    },
                    loadUpdates = viewModel::loadUpdates,
                    subscribe = viewModel::subscribe,
                    hasLeftHere = viewModel::hasLeftHere,
                    explainUnsubscribed = { explainsUnsubscribed = true },
                    explainUnread = { explainedReason = it },
                    onHoldBar = { conversation, messageId -> held.value = HeldConversation(conversation, messageId) },
                )
            },
            onBack = onBack, onNavigate = onNavigate, page = page,
            onLongPress = { viewModel.pressed = PressedMessage(it, changes.of(it)) },
            pressed = viewModel.pressed, opened = screen, found = found,
            writing = viewModel.writing,
            selected = viewModel.selected,
            selectionBar = selectionBar,
            box = { realm ->
                val to = viewModel.writing.to
                val messages = state?.feed?.messages.orEmpty()
                FeedBox(
                    viewModel,
                    // It suggests those you wrote with last first, so only the unread counts are left out.
                    rememberWhileSame(realm) { it.copy(unreads = Unreads()) },
                    isKnownEmpty = state?.feed?.isKnownEmpty == true,
                    hasOthers = remember(messages, to) { to != null && messages.any { it.conversation != to } },
                    onNavigate,
                    takesFocus,
                    onTakesFocus = { takesFocus = it },
                )
            },
        )
    }

    val realm = state?.realm ?: return
    val clipboard = LocalClipboard.current
    val share = rememberShare()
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
                quickReactions = remember(current) { viewModel.reactions.now.value },
                tiles = remember(current) { viewModel.menu.tiles.value },
                isInConversation = viewModel.conversation != null,
                onReact = { viewModel.toggleReaction(message, it) },
                newEmojiPicker = { viewModel.emojiPicker(message, realm) },
                onAction = { action ->
                    val with =
                        MessageActionScope(message, realm, text, viewModel, current, clipboard, share, onNavigate, found?.onOpened ?: {}) {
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
                        viewModel.reactions.refresh()
                    }
                },
            )
        }
    }
    if (showsAbout) AboutSheet(viewModel, realm, onNavigate) { showsAbout = false }
    SheetFor(held) { open, onDismiss -> ConversationSheet(open, realm, onNavigate, onDismiss) }
    DetachedFilesDialog(viewModel, realm)
    // As it was when it was asked for, also once it changes.
    explainedReason?.let { reason ->
        UnreadNoteSheet(reason, { onNavigate(Screen.AppSettings()) }, viewModel::turnOffUnreadNote) { explainedReason = null }
    }
    val channel = viewModel.narrow.channelId?.takeIf { explainsUnsubscribed }?.let(realm::channel)
    if (channel != null) {
        UnsubscribedNoteSheet(channel, state?.feed?.isLoadingNewer == true, viewModel::subscribe, viewModel::loadUpdates) {
            explainsUnsubscribed = false
        }
    }
    viewModel.scrollForm?.let { form -> ScrollToSheet(form, viewModel) { viewModel.scrollForm = null } }
    viewModel.actionDialog?.let { dialog -> dialog { viewModel.actionDialog = null } }
    viewModel.reactorsOf?.let { (id, emoji) -> ReactorsSheet(id, emoji, viewModel) { viewModel.reactorsOf = null } }
}

/** Asks before a hold on the button over the messages marks all of [conversation] read. */
@Composable
private fun ReadConversationDialog(conversation: Conversation, realm: RealmState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val (name, names) = rememberConversationNamer().of(conversation, realm)
    QuestionDialog(
        Question.MARK_CONVERSATION_READ_ON_HOLD,
        stringResource(R.string.count_read_title, name),
        stringResource(R.string.recent_mark_read),
        onConfirm,
        onDismiss,
        titleNames = names,
    ) {
        // As it was on opening. The server lists only the newest ones if there are very many.
        val count = remember { realm.unreads.ids(conversation).size.takeUnless { realm.oldUnreadsMissing } }
        Text(
            if (count == null) {
                stringResource(R.string.mark_read_conversation)
            } else {
                pluralStringResource(R.plurals.mark_read_count, count, count)
            },
        )
    }
}

/** About the topic or the group conversation that the top bar names. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutSheet(viewModel: FeedViewModel, realm: RealmState, onNavigate: (Screen) -> Unit, onDismiss: () -> Unit) {
    when (val conversation = viewModel.conversation) {
        is Conversation.Topic -> TopicSheet(
            conversation,
            realm,
            viewModel.link(),
            rememberHalfSheetState(),
            viewModel::setVisibility,
            viewModel::markAllRead,
            onNavigate,
            onDismiss,
        )

        is Conversation.Direct -> GroupPeopleSheet(conversation, realm, viewModel.presence, onDismiss)

        null -> Unit
    }
}

private val PassesOnHold: StateFlow<HoldToNewest> = MutableStateFlow(HoldToNewest.PASSES)

class FeedActions(
    /** Who is around, asked for only while the title shows it. */
    val presence: StateFlow<Presence?> = NoPresence,
    val loadOlder: () -> Unit = {},
    val loadNewer: () -> Unit = {},
    val retry: () -> Unit = {},
    val jumpToNewest: () -> Unit = {},
    /** The same, but what shows stays until then, and for good if that isn't wanted any more or fails. */
    val jumpToNewestOnceLoaded: (isWanted: () -> Boolean) -> Unit = {},
    val markAllRead: () -> Unit = {},
    /** The same from the note below the messages. */
    val markAllReadBelow: () -> Unit = {},
    val onSeen: (List<Long>) -> Unit = {},
    val retrySend: (String) -> Unit = {},
    val discard: (String) -> Unit = {},
    val toggleReaction: (Message, Emoji) -> Unit = { _, _ -> },
    /** Asks for an emoji to react to a message with. */
    val pickReaction: (Message) -> Unit = {},
    val onShowReactors: (Message, Emoji) -> Unit = { _, _ -> },
    /** The image the media viewer showed last, for the list to show it as it comes back, until [takeFocus]. */
    val focus: (opening: Int) -> ViewedMedia? = { null },
    val takeFocus: () -> ViewedMedia? = { null },
    val isPassedOver: (opening: Int) -> Boolean = { false },
    /** An image or video of the message is touched, or, with null, it was no tap after all. */
    val onMediaTouched: (messageId: Long?) -> Unit = {},
    /** The list the messages show in, as it comes. */
    val onList: (LazyListState) -> Unit = {},
    val onOpenReminder: (Reminder) -> Unit = {},
    /** Shows a collapsed message again. */
    val expand: (Message) -> Unit = {},
    /** A day in the feed was tapped, to scroll to another. */
    val onDate: (LocalDate) -> Unit = {},
    /** What asks to put the conversation or channel on the home screen, or null if that can't be. */
    val homeScreenRequest: () -> (() -> Unit)? = { null },
    /** The web app's link to what the feed is about. */
    val link: () -> String? = { null },
    /** The name of a topic or of a group conversation in the top bar was tapped. */
    val onTitle: () -> Unit = {},
    val onUnstarAll: () -> Unit = {},
    /** What marks less than everything read, for the menu of the combined feed. */
    val partsToRead: @Composable () -> List<MenuAction> = { emptyList() },
    /** For a channel you aren't subscribed to. */
    val loadUpdates: () -> Unit = {},
    val subscribe: () -> Unit = {},
    val hasLeftHere: () -> Boolean = { false },
    /** The note below the messages was tapped or held. */
    val explainUnsubscribed: () -> Unit = {},
    val explainUnread: (UnreadReason) -> Unit = {},
    /** The bar above a conversation's messages was held, with the ID of one of them. */
    val onHoldBar: (Conversation, messageId: Long?) -> Unit = { _, _ -> },
    /** Whether a message counts as seen only once all of it was on the screen. */
    val needsWhole: () -> Boolean = { true },
    /** What's on screen isn't marked read before this message is reached. Null if nothing is held back. */
    val firstToReach: () -> Long? = { null },
    val onFirstReached: () -> Unit = {},
    val isFirstInView: () -> Boolean? = { false },
    val onFirstLaidOut: (isInView: Boolean) -> Unit = {},
    /** Opens the feed again at a message that isn't loaded. */
    val openAt: (Long) -> Unit = {},
    /** What holding the button over the messages does with the unread ones. */
    val hold: StateFlow<HoldToNewest> = PassesOnHold,
    /** The button was held where that marks all of the feed read. */
    val askToReadToNewest: () -> Unit = {},
    /** Whether that's to be done now: the feed goes to its newest message and calls [readToNewest]. */
    val goesToNewest: () -> Boolean = { false },
    val readToNewest: () -> Unit = {},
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
    /** Null for a feed only to look at. */
    writing: FeedWriting? = null,
    selected: SelectedMessages? = null,
    /** In place of the top bar while messages are selected. */
    selectionBar: (@Composable () -> Unit)? = null,
    box: @Composable (RealmState) -> Unit = {},
) {
    val shown = shownChannel(narrow.channelId, state?.realm, status)
    // The messages may still be on their way out.
    val isGone = shown.isGone && state?.items.isNullOrEmpty()
    // What you wrote is among the drafts.
    val isBoxOpen = writing?.isOpen == true && !isGone
    val opening = rememberBoxOpening(isBoxOpen) { writing?.onBoxGone() }
    val isBoxExpanded = (isBoxOpen || opening.isThere) && writing?.box?.state?.isExpanded == true
    // Always around the feed, so that it stays the same list as the box opens and closes.
    BoxBelow(
        isBoxOpen,
        opening,
        isBoxExpanded,
        writing?.box?.state?.expansion ?: remember { BoxExpansion() },
        box = {
            if (state != null && (isBoxOpen || opening.isThere)) {
                ClosedByBack(writing) { box(state.realm) }
            }
        },
    ) {
        FeedScaffold(
            narrow, state, status, shown.channel, isGone, changes, actions, onBack, onNavigate, onLongPress, page,
            pressed, opened, found, snackbar, writing, selected, selectionBar, opening,
        )
    }
    if (state != null) {
        writing?.sendTo?.let { form ->
            SendToSheet(
                form,
                state.realm,
                next = { if (form.goesOn) ScheduleStep(writing.box) },
                onDismiss = writing::closeSendTo,
            )
        }
    }
}

/** The channel a feed is about, or null for one of all channels or of direct messages. */
internal val Narrow.channelId: Int?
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
    writing: FeedWriting?,
    selected: SelectedMessages?,
    selectionBar: (@Composable () -> Unit)?,
    /** Of the text box below it. */
    opening: BoxOpening,
) {
    // The buttons over the messages make room for a snackbar.
    var snackbarHeight by remember { mutableIntStateOf(0) }
    val snackbarRoom by animateDpAsState(
        with(LocalDensity.current) { snackbarHeight.toDp() },
        MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "snackbar room",
    )
    val measured = Modifier.onSizeChanged { snackbarHeight = it.height }
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    if (showsInfo && channel != null && state != null) {
        ChannelSheet(channel.id, state.realm, onNavigate, { showsInfo = false }, views = emptySet())
    }
    Scaffold(
        topBar = topBar@{
            if (found != null || page != null) return@topBar
            if (selectionBar != null) return@topBar WithCheckingLine(bar = selectionBar)
            WithCheckingLine {
                TopAppBar(
                    modifier = if (NextUnread.after(narrow) != null && narrow != Narrow.AllDirect) Modifier.swipesToSide() else Modifier,
                    title = {
                        FeedTitle(narrow, state?.realm, channel, actions, isTab = onBack == null, onShowInfo = { showsInfo = true })
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack)
                        }
                    },
                    actions = {
                        if (narrow == Narrow.Starred && state?.realm?.starred?.isNotEmpty() == true) StarredMenu(actions.onUnstarAll)
                        FeedMenu(narrow, channel, actions, onNavigate, onShowInfo = { showsInfo = true }.takeIf { channel != null })
                    },
                )
            }
        },
        // The search has a background of its own.
        containerColor = if (found == null) MaterialTheme.colorScheme.surface else Color.Transparent,
    ) { padding ->
        val bars = padding.behindGestureBar()
        val bar = bars.calculateBottomPadding()
        // The box has the keyboard and the navigation bar under it.
        val below = WindowInsets(bottom = bar).union(rememberKeyboardInsets()).exclude(opening.insets)
        val barBehind = padding.bottomBehind(bars)
        val density = LocalDensity.current
        val left = remember(density, opening) { { room: Dp -> with(density) { opening.left(room.roundToPx()).toDp() } } }
        val around = Modifier.padding(bars.withoutBottom()).windowInsetsPadding(below).consumeWindowInsets(bars).fillMaxSize()
        AboveWayBack(around, below = { left(barBehind) }) {
            Box(Modifier.fillMaxSize().padding(top = if (found == null) 0.dp else FoundLineHeight)) {
                // Below the bar stuck to the top, which names the messages under it.
                val hasBars = found != null || narrow !is Narrow.InConversation
                val barHeight = if (hasBars) RecipientBarHeight else 0.dp
                val feed = state?.feed
                val error = feed?.error
                // A feed of one conversation always has its box. A search that found nothing has nothing to answer.
                val canOpenBox = writing != null && !isGone && feed?.isLoaded == true && (found == null || state.items.isNotEmpty()) &&
                    (channel == null || state.realm.canPostIn(channel))
                // Under the button that opens the box, the last message would be hard to read.
                // Nor may it be once the button goes up with the banner about the connection, and there's a gap between them then.
                val rise = rememberBannerRise()
                val bannerHeight = connectionBannerHeight()
                val buttonRoom = maxOf(BesideButton, FloatingMargin + FloatingButtonSize + bannerHeight + TightReach)
                val bottomPadding = remember(barBehind, canOpenBox, left, buttonRoom) {
                    { left(barBehind + if (canOpenBox) buttonRoom else 0.dp) }
                }
                val host = LocalBannerHost.current
                val place = LocalPlace.current
                val noteLevel = remember { NoteLevel() }
                val levelSpec = SteadyMotion.defaultSpatialSpec<Float>()
                LaunchedEffect(noteLevel, place, page) {
                    noteLevel.watch(levelSpec) { place?.isShown != false && page?.isShown != false }
                }
                // How far up the button is: with the banner, or level with a note's card, which has the banner's room below it already.
                val buttonRise = remember(noteLevel, rise, bannerHeight, canOpenBox) {
                    {
                        if (canOpenBox && narrow !is Narrow.InConversation) {
                            lerp(rise(), bannerHeight + TightReach - FloatingMargin, noteLevel.part)
                        } else {
                            rise()
                        }
                    }
                }
                TellBannerHost(
                    remember(page, place, opening) {
                        BannerPage(
                            { place?.isShown != false && page?.isShown != false },
                            hasOwn = { opening.isThere },
                            isTight = { noteLevel.hasNote },
                        )
                    },
                )
                val banner: @Composable BoxScope.() -> Unit = {
                    // A search that couldn't start says it itself.
                    if ((host == null || opening.isThere) && (found == null || feed?.isLoaded == true)) {
                        val isUnderNote = LocalWayBack.current != null
                        ConnectionBannerStrip(
                            Modifier.align(Alignment.BottomCenter),
                            behind = { if (isUnderNote) 0.dp else left(barBehind) },
                            isTight = { noteLevel.hasNote },
                            isAboveKeyboard = true,
                        )
                    }
                }
                if (feed?.isLoaded == true) StartContentShown()
                val showsMessages = !isGone && feed?.isLoaded == true && state.items.isNotEmpty()
                when {
                    isGone -> EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.channel_gone))

                    found != null && (state == null || feed == null || (!feed.isLoaded && error == null)) -> FoundLoading()

                    // A tab may be the first screen after a start, which tells what it waits for.
                    state == null || feed == null || (!feed.isLoaded && error == null) ->
                        LoadingSpinner(Modifier.fillMaxSize().padding(32.dp), isSlow = status == ConnectionStatus.CONNECTING) {
                            if (onBack == null) StartupSteps()
                        }

                    !feed.isLoaded && error != null && found != null -> FoundFailed(error, status, actions.retry)

                    !feed.isLoaded && error != null -> EmptyState(
                        R.drawable.ic_symbol_error,
                        errorMessage(error),
                        action = stringResource(R.string.retry),
                        onAction = actions.retry,
                    )

                    // It isn't known yet that there's nothing.
                    state.items.isEmpty() && (feed.isCheckingOlder || feed.isLoadingOlder || feed.isLoadingNewer) ->
                        if (found != null) FoundLoading() else LoadingSpinner(Modifier.fillMaxSize().padding(32.dp))

                    state.items.isEmpty() && found != null -> found.empty(state.realm)

                    state.items.isEmpty() -> {
                        NoMessages(narrow, state.realm, feed.hidesMuted, feed.isHistoryLimited, canOpenBox) {
                            onNavigate(Screen.Search(search = it))
                        }
                        TypingNotice(
                            state,
                            Modifier.align(Alignment.BottomStart).offset { IntOffset(0, -(FeedPadding + bottomPadding()).roundToPx()) },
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
                            bottomPadding,
                            barPadding = remember(barBehind, left) { { left(barBehind) } },
                            hasButton = canOpenBox && narrow !is Narrow.InConversation,
                            barHeight = barHeight,
                            writing,
                            selected,
                            opening,
                            buttonPadding = {
                                snackbarRoom + left(barBehind + if (canOpenBox) FloatingButtonSize + ButtonGap else 0.dp)
                            },
                            rise,
                            buttonRise,
                            onNote = noteLevel::onNote,
                            banner,
                        )
                    }
                }
                if (!showsMessages) banner()
                val hasWriteButton = canOpenBox && !opening.isOpen && selected?.isOn != true
                FloatingButtonVisibility(
                    hasWriteButton,
                    Modifier.align(Alignment.BottomEnd).padding(FloatingMargin).offset {
                        // It stays where it is, and the box comes over it.
                        val pushed = (opening.risen - bar.roundToPx()).coerceAtLeast(0)
                        IntOffset(0, pushed - (snackbarRoom + barBehind + buttonRise()).roundToPx())
                    }.then(page?.run { with(button) { Modifier.button() } } ?: Modifier)
                        .stillButton(opened, StillButtons.Kind.WRITE, "write".takeIf { hasWriteButton }),
                    isAtOnce = LocalPlace.current?.isShown == false,
                ) { WriteButton(narrow.channelId, onNavigate) { writing?.open(narrow.channelId) } }
                // Above the text box and the keyboard, rather than on or behind them.
                NameSnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, -(left(barBehind) + rise()).roundToPx()) }.then(
                        measured,
                    ),
                )
            }
        }
    }
}

@Composable
private fun FeedTitle(narrow: Narrow, realm: RealmState?, channel: Channel?, actions: FeedActions, isTab: Boolean, onShowInfo: () -> Unit) {
    @Composable
    fun title(text: String, modifier: Modifier = Modifier) = Text(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)

    val openPerson = LocalContentEnvironment.current.onOpenPerson
    val card = stringResource(R.string.person_open_short)

    @Composable
    fun Modifier.opensPerson(userId: Int) = barTitle(card, actions.link) { openPerson(userId, null) }
    when (narrow) {
        Narrow.CombinedFeed -> PageTitle(stringResource(R.string.combined_feed), isTab, ViewAbout.COMBINED)

        Narrow.Mentions -> PageTitle(stringResource(R.string.mentions), isTab, ViewAbout.MENTIONS)

        Narrow.Reactions -> PageTitle(stringResource(R.string.reactions), isTab, ViewAbout.REACTIONS)

        Narrow.Starred -> PageTitle(stringResource(R.string.starred), isTab, ViewAbout.STARRED)

        Narrow.AllDirect -> title(stringResource(R.string.direct_message_feed))

        is Narrow.SentBy -> if (realm != null) {
            val person = Conversation.Direct.of(listOf(narrow.userId), realm.selfUserId)
            val text = if (narrow.userId == realm.selfUserId) {
                stringResource(R.string.messages_sent_by_you)
            } else {
                stringResource(R.string.messages_sent_by, conversationTitle(person, realm))
            }
            DirectBarTitle(person, realm, actions.presence, Modifier.opensPerson(narrow.userId), text)
        }

        is Narrow.InChannel -> ChannelBarTitle(
            channel,
            Modifier.barTitle(stringResource(R.string.channel_info), actions.link, onOpen = onShowInfo),
        )

        is Narrow.InConversation -> if (realm != null) {
            val conversation = narrow.conversation
            val person = (conversation as? Conversation.Direct)?.recipientIds(realm.selfUserId)?.singleOrNull()
            val links = rememberNameLinks(conversation, realm)
            val opens = if (person != null) {
                Modifier.opensPerson(person)
            } else {
                val label = if (conversation is Conversation.Topic) R.string.topic_options else R.string.group_people
                Modifier.barTitle(stringResource(label), actions.link, links, actions.onTitle)
            }
            CompositionLocalProvider(LocalNameLinks provides links) { ConversationTitle(conversation, realm, actions.presence, opens) }
        }

        // The search screen has it in its field instead.
        is Narrow.Search -> Unit
    }
}

/** The title of a top bar about a conversation. */
@Composable
internal fun ConversationTitle(
    conversation: Conversation,
    realm: RealmState,
    /** For someone's picture. */
    presence: StateFlow<Presence?> = NoPresence,
    modifier: Modifier = Modifier,
) = when (conversation) {
    is Conversation.Direct -> DirectBarTitle(conversation, realm, presence, modifier)
    is Conversation.Topic -> ConversationPath(conversation, realm, modifier, maxLines = barTitleLines, splits = isLargeFont())
}

/** In the menu of a conversation or channel: its people, then the others. */
@Composable
internal fun peopleAction(from: Narrow, onNavigate: (Screen) -> Unit) =
    MenuAction(stringResource(R.string.people), R.drawable.ic_symbol_person) { onNavigate(Screen.People(from)) }

/** In the menu of a conversation or channel. */
@Composable
fun addToHomeScreenAction(onClick: () -> Unit) =
    MenuAction(stringResource(R.string.add_to_home_screen), R.drawable.ic_symbol_add_to_home_screen, onClick = onClick)

@Composable
internal fun UnstarAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) = QuestionDialog(
    Question.UNSTAR_ALL,
    stringResource(R.string.unstar_all_title),
    stringResource(R.string.action_unstar),
    onConfirm,
    onDismiss,
) { Text(stringResource(R.string.unstar_all_text)) }

@Composable
private fun StarredMenu(onUnstarAll: () -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true })
    AppMenu(
        isOpen,
        { isOpen = false },
        listOf(MenuAction(stringResource(R.string.unstar_all), R.drawable.ic_symbol_star, onClick = onUnstarAll)),
    )
}

@Composable
private fun FeedMenu(narrow: Narrow, channel: Channel?, actions: FeedActions, onNavigate: (Screen) -> Unit, onShowInfo: (() -> Unit)?) {
    // As the web app's can_mark_messages_read.
    if (narrow == Narrow.Starred || narrow == Narrow.Mentions || narrow == Narrow.Reactions || narrow is Narrow.SentBy) return
    var isOpen by remember { mutableStateOf(false) }
    var addToHomeScreen by remember { mutableStateOf<(() -> Unit)?>(null) }
    val open = {
        addToHomeScreen = actions.homeScreenRequest() // each time, as the launcher can be another one by then
        isOpen = true
    }
    Box {
        AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), open)
        val topic = (narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic
        AppMenu(
            isOpen,
            { isOpen = false },
            nextUnreadActions(narrow, isOpen, onNavigate) + listOfNotNull(
                searchHereAction(narrow) { onNavigate(Screen.Search(narrow)) },
                MenuAction(stringResource(R.string.mark_all_read), R.drawable.ic_symbol_mark_chat_read, onClick = actions.markAllRead),
            ).plus(if (narrow == Narrow.CombinedFeed) actions.partsToRead() else emptyList()).map { it.inGroup(1) } + listOfNotNull(
                topic?.takeIf { channel?.isGeneralChatOnly != true }?.let {
                    MenuAction(stringResource(R.string.channel_topic_list), R.drawable.ic_symbol_topic) {
                        onNavigate(Screen.ChannelTopics(it.channelId))
                    }
                },
                topic?.let {
                    MenuAction(stringResource(R.string.channel_feed), R.drawable.ic_symbol_format_align_left) {
                        onNavigate(Screen.Feed(Narrow.InChannel(it.channelId)))
                    }
                },
                if (narrow is Narrow.InConversation || narrow is Narrow.InChannel) peopleAction(narrow, onNavigate) else null,
                addToHomeScreen?.let { addToHomeScreenAction(it) },
                onShowInfo?.let { channelInfoAction(it) },
            ).map { it.inGroup(2) },
        )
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
    /** Less while the text box opens. */
    bottomPadding: () -> Dp,
    /** The part of it that is behind the navigation bar. */
    barPadding: () -> Dp,
    /** Whether the button to write is in the corner while the text box is closed. */
    hasButton: Boolean,
    /** Of the recipient bar stuck to the top, or 0 in a conversation, which has none. */
    barHeight: Dp,
    writing: FeedWriting?,
    selected: SelectedMessages?,
    opening: BoxOpening,
    /** Below the buttons over the messages, without the banner about the connection. */
    buttonPadding: () -> Dp,
    /** How high that banner is now. */
    rise: () -> Dp,
    /** How far that banner, or a note, lifts the buttons. */
    buttonRise: () -> Dp,
    /** Told whether there's a note below the newest message. */
    onNote: (Boolean) -> Unit,
    banner: @Composable BoxScope.() -> Unit,
) = BoxWithRoom { room ->
    val items = state.items
    val feed = state.feed
    // Without what changes with every message anywhere, which no row shows.
    val realm = rememberRealmOfRows(state.realm)
    val scope = rememberCoroutineScope()
    // The row before the newest message: a note about the channel, or about what stays unread.
    val channel = narrow.channelId?.let(realm::channel)
    val isUnsubscribed = channel != null && channel.id !in realm.channels
    val isAtEnd = feed.hasNewest || (isUnsubscribed && feed.foundNewest)
    val isFirstInView = actions.isFirstInView()
    val note = when {
        channel?.isArchived == true -> ARCHIVED_NOTE.takeIf { isAtEnd }

        // The web app says nothing where you can't subscribe. Its room is there before it's known that this is the end.
        // A channel's own feed has the banner below it instead.
        isUnsubscribed && found == null && remember(realm, channel) { realm.canRead(channel) } ->
            UNSUBSCRIBED_NOTE.takeIf { narrow is Narrow.InConversation }

        !isAtEnd -> null

        state.unreadReason == UnreadReason.OLDER_UNREAD && isFirstInView == true -> null

        state.unreadReason != null -> UNREAD_NOTE

        else -> null
    }
    // The height of the highest one so far. Its room stays until the next message, so that nothing moves when it goes or changes.
    SideEffect { onNote(note != null) }
    val density = LocalDensity.current
    val noteHeight = remember(items.firstOrNull()?.key, room.width, density, isFirstInView == true) { intArrayOf(0) }
    val hasNoteRoom = note == null && noteHeight[0] > 0
    val noteRows = if (note == null && !hasNoteRoom) 0 else 1

    // Who's typing shows below the newest message, in a line that's there all the time, so nothing moves for it.
    val hasTyping = writing != null && found == null && (narrow is Narrow.InConversation || narrow == Narrow.AllDirect)
    val typingLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
    val typingRoom = if (hasTyping) typingLine else 0.dp
    // The room kept for the button to write is enough for that line too. The banner about the connection has its room from the
    // start, so that nothing moves for it, and it covers no message at the end.
    val bannerHeight = connectionBannerHeight()
    val normalRoom = remember(bottomPadding, barPadding, typingRoom, bannerHeight) {
        { maxOf(barPadding() + maxOf(FeedPadding + typingRoom, bannerHeight), bottomPadding()) }
    }
    val goingOn = hiltViewModel<NextUnreadViewModel>()
    val goingOnChoices by goingOn.choices.collectAsStateWithLifecycle()
    val memory = goingOn.memory
    val hasNextArrow = found == null && goingOnChoices.end == EndOfUnread.ARROW && NextUnread.after(narrow) != null
    val keyboard = rememberKeyboardInsets()
    val isConversation = narrow is Narrow.InConversation && found == null
    // The button is above the note's card, also while that's out of view, so that it stays at one place.
    val cardHeight = remember(room.width, density) { mutableIntStateOf(0) }
    val expectedCard = expectedNoteHeight(
        note,
        with(density) { room.width.toDp() } - NoteMargin - if (hasButton) BesideNote else NoteMargin,
        least = if (hasButton) FloatingButtonSize else LeastNote,
    )
    // As much above a note as below, and enough for the line above.
    val aboveNote = maxOf(NoteMargin, typingRoom)
    // The one about an archived channel is text without a card, with its own space around it.
    val underNote = bannerHeight + if (note == ARCHIVED_NOTE) 0.dp else TightReach
    val aboveCard = {
        val card = maxOf(expectedCard, with(density) { cardHeight.intValue.toDp() })
        barPadding() + underNote + card + NoteToButton - FloatingMargin
    }
    // What the button needs over the newest message. As the messages' room, it stays after a note.
    val bannerRoom = maxOf(AboveJumpButton, bannerHeight)
    val latestButtonPadding by rememberUpdatedState { if (noteRows == 0) buttonPadding() else maxOf(buttonPadding(), aboveCard()) }
    val jumpButtonHeight = jumpButtonHeight()
    // Going away as the keyboard comes, or the box over the feed, both of which push the messages up.
    // A conversation's box is always there.
    val boxPart = { if (narrow is Narrow.InConversation) 0f else opening.part }
    val arrowRoom = remember(density, keyboard, jumpButtonHeight, bannerRoom) {
        {
            val risen = with(density) { keyboard.getBottom(density).toDp() }
            ((latestButtonPadding() + FloatingMargin + jumpButtonHeight + bannerRoom) * (1 - boxPart()) - risen).coerceAtLeast(0.dp)
        }
    }
    if (!memory.hasOpened) {
        memory.hasOpened = true
        val step = opened?.step
        val isReading = step?.isReading == true && found == null
        val isReturn = step?.isReturn == true
        // Before the first layout, as nothing may move for it after that.
        memory.hasRoom = hasNextArrow && if (isReturn) {
            isReading
        } else {
            (step != null || opened?.isFromList == true) &&
                (items.any { it is FeedItem.Posted && !it.message.isRead } || state.realm.unreadShownIn(narrow).any())
        }
        // One you come back to stays where you left it.
        memory.isArriving = isReading && !isReturn
        memory.isOn = isReading
        memory.hasUsed = isReading
        memory.isPaused = memory.isArriving
    }
    if (memory.opening != state.opening) {
        memory.opening = state.opening
        // Opened again at a chosen message, and not at the newest one by the hold itself.
        if (feed.initialAnchor != null) memory.isHeld = false
    }
    if (memory.isArriving && goingOnChoices.opensLong) {
        // Before it's measured for the first time, as it has to be at its place before anything shows.
        val first = items.lastOrNull {
            // The feed may hear only later that it's unread again.
            it is FeedItem.Posted && (!it.message.isRead || it.message.id in state.realm.unreads) &&
                it.message.id >= (feed.initialAnchor ?: 0)
        }
        if (first != null) feedChanges.of((first as FeedItem.Posted).message).length.showAll()
    }
    val endRoom = remember(normalRoom, arrowRoom, memory) { { if (memory.hasRoom) maxOf(normalRoom(), arrowRoom()) else normalRoom() } }
    val besideButton = if (hasButton) FloatingMargin + FloatingButtonSize else 16.dp
    val paddingNow = Snapshot.withoutReadObservation(bottomPadding)
    val endRoomNow = Snapshot.withoutReadObservation(endRoom)
    // It matters for where the feed opens, which a feed built ahead still has to find.
    val height = if (page.orPlace?.isShown == false) room.height else Snapshot.withoutReadObservation { room.height }
    // Opens with the first unread message about a quarter of the way down, the newest at the bottom
    // otherwise. A message opened from another feed stays where it was there, unless the text box
    // would cover its start, or its top was out of view and it's the one that was asked for.
    val placedBottom = with(LocalDensity.current) {
        opened?.place?.takeIf { opened.messageId == feed.initialAnchor && it.top + 48.dp.toPx() <= height }
            ?.takeIf { !opened.pulses || it.top >= barHeight.roundToPx() }
            ?.let { it.bottom - (it.height ?: height) + endRoomNow.roundToPx() }
    }
    val anchorIndex = feed.initialAnchor
        ?.let { anchor -> items.indexOfFirst { it is FeedItem.Posted && it.message.id <= anchor } }?.coerceAtLeast(0)
    // After scrolling to a day, its date is at the top, however tall its first message is.
    val dateBottom = with(LocalDensity.current) { height - (paddingNow + DateRoom).roundToPx() }
    val dateIndex = anchorIndex?.takeIf { state.isElsewhere }?.plus(1)
        ?.takeIf { items.getOrNull(it) is FeedItem.Date || items.getOrNull(it) is FeedItem.Recipient }
    val bar = with(LocalDensity.current) { barHeight.roundToPx() }
    val end = with(LocalDensity.current) { height - endRoomNow.roundToPx() }
    // With bars, exactly where the stuck one is, or right below it for a day further on in a conversation.
    val dateTop = when {
        bar == 0 || dateIndex == null -> null
        items[dateIndex] is FeedItem.Recipient -> 0
        else -> bar
    }
    val newerError = feed.error?.takeIf { feed.isErrorNewer }
    // The note on an unsubscribed channel tells itself that more load, so that no row comes and goes above it.
    val isLoadingLine = feed.isLoadingNewer && note != UNSUBSCRIBED_NOTE
    val rowsBefore = (if (isLoadingLine || newerError != null) 1 else 0) + noteRows
    // Its top is in view however tall it is, as it only counts as read once all of it was.
    val anchorTop = if (dateIndex != null || placedBottom != null) null else maxOf(height / 4, bar)
    // By the row above, as the date's or the message's own isn't measured yet. If there is none, the feed starts there.
    val openingIndex = (dateIndex?.plus(if (dateTop != null) 1 else 0) ?: anchorIndex?.plus(if (anchorTop != null) 1 else 0))
        ?.plus(rowsBefore) ?: 0
    val openingOffset = when {
        dateTop != null -> dateTop - end
        dateIndex != null -> -dateBottom
        anchorIndex != null -> placedBottom ?: ((anchorTop ?: 0) - end)
        else -> 0
    }
    val list = rememberLazyListState(openingIndex, openingOffset)
    val heldEnd = rememberHeldEnd(list)
    val roomBelow = remember(endRoom, heldEnd, density) {
        { (endRoom() + with(density) { heldEnd.room.toDp() }).coerceAtLeast(0.dp) }
    }
    // Where the button is. Only a card that's there pushes it up, and only as far as that has come into view.
    val shownCard = remember(note, room.width, density) { mutableIntStateOf(0) }
    val overCard by animateDpAsState(
        when {
            note == null -> 0.dp
            shownCard.intValue > 0 -> underNote + with(density) { shownCard.intValue.toDp() } + NoteToButton - FloatingMargin
            else -> underNote + expectedCard + NoteToButton - FloatingMargin
        },
        MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "button over the note",
    )
    val buttonLift by rememberUpdatedState {
        val down = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key in NOTES }?.let { with(density) { -it.offset.toDp() } }
        val lifted = buttonPadding() + buttonRise()
        if (down == null || overCard == 0.dp) lifted else maxOf(lifted, barPadding() + overCard - down)
    }

    // For keeping an edge of a message in place as it grows or shrinks.
    val shape = with(LocalDensity.current) { listOf(room.width, height, density, fontScale) }
    val stuckBar = rememberStuckBar(list, bar, items, rowsBefore)
    val covered by rememberUpdatedState(bar)
    // What the heights of the rows depend on.
    val width = with(LocalDensity.current) { "${room.width} $density $fontScale" }
    LaunchedEffect(list) { actions.onList(list) }
    val place = FeedPlace.remember(list)
    if (found != null) {
        LaunchedEffect(list, found) {
            found.onPlace {
                if (list.canScrollBackward) list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { it.key as? Long } else null
            }
        }
    }
    val viewport =
        remember(list, stuckBar, width) { FeedViewport(list, scope, feedChanges, shape, bar, { covered }, stuckBar?.interactions) }
    val shownItems by rememberUpdatedState(items)
    val sizes = remember(viewport, writing) {
        SteadySizes(list, viewport, { covered }, has = { key -> shownItems.any { it.key == key } }) { writing?.recipientHeight ?: 0 }
    }

    // Back from the media viewer: at the message of the image it showed last, its end a third of
    // the way up, or further along where the image wouldn't be in view then.
    // Before the first layout, so the list never shows where it was first.
    val screen = LocalPlace.current
    val returns = screen?.returns
    val isOpened = remember(list, width) { booleanArrayOf(false) }
    // At rest, the rows are still those from before the viewer, which may have paged on or opened the feed elsewhere since.
    val wanted = if (Snapshot.withoutReadObservation { screen?.isAtRest } == true) null else actions.focus(state.opening)
    val wantedIndex = if (wanted == null) -1 else items.indexOfFirst { it is FeedItem.Posted && it.message.id == wanted.messageId }
    val timesFound = remember(list) { intArrayOf(0) }
    if (wantedIndex >= 0) timesFound[0]++
    val focus = remember(list, width, returns, timesFound[0]) {
        (if (wantedIndex >= 0) actions.takeFocus() else null).also { focus ->
            if (focus != null) {
                list.requestScrollToItem(wantedIndex + rowsBefore, -(height / 3))
                place.skip(width)
            } else if (wanted != null) {
                // Its rows are still to come.
                place.skip(width)
            } else if (isOpened[0]) {
                // It was only at rest under the media viewer, and is where it was.
            } else if (viewport.bringBack(items, rowsBefore, end)) {
                place.skip(width)
            } else {
                place.find(
                    width,
                    feed.hasNewest,
                    indexOf = { key -> items.indexOfFirst { it.key == key }.let { if (it < 0) it else it + rowsBefore } },
                    open = { list.requestScrollToItem(openingIndex, openingOffset) },
                )
            }
            isOpened[0] = true
        }
    }
    LaunchedEffect(viewport) { viewport.watchBroughtUp() }

    // Until it shows, a feed built ahead is wherever it would open now, and then at the place it was left at.
    val hasShown = page?.hasShown != false
    // Or at the picture to go back to, which it may only hear about once it's partly built.
    val kept = remember(list, width, focus) { Kept(list, items, rowsBefore) }
    val latestBefore by rememberUpdatedState(rowsBefore)
    val latestOpening by rememberUpdatedState(openingIndex to openingOffset)
    val goToPlace = { part: Float ->
        val (index, offset) = if (hasShown) kept.find(shownItems, latestBefore) else latestOpening
        // A slice shows the part around the message to open at, as high up in it as in the whole feed.
        list.requestScrollToItem(index, if (offset < 0) (offset * part).toInt() else offset)
    }
    val slices = rememberSlices(list, page.orPlace) { slices -> goToPlace(slices.part) }
    if (!hasShown || !slices.isWhole) {
        // Before the first layout, and then before any with another place to open at.
        val isThere = remember(slices, items, openingIndex, openingOffset) { booleanArrayOf(false) }
        if (!isThere[0]) goToPlace(slices.part)
        isThere[0] = true
    }
    val isInPlace = hasShown && slices.isWhole
    val askedId = opened?.messageId?.takeIf { it == feed.initialAnchor && !state.isElsewhere }
    val asked = rememberAskedMessage(askedId, opened?.pulses == true, list, width, isInPlace, page.orPlace)

    val arrivals = rememberArrivals(list, items, feed.hasNewest, isInPlace, onSentShown = { writing?.onRowShown(it) })
    if (isInPlace) HoldPlace(list, items, rowsBefore, viewport)
    val parts = rememberSaveable(list, saver = SeenParts.Saver) { SeenParts() }
    val isCovered = pressed != null || found?.isReading == false
    val line = with(density) { MaterialTheme.typography.bodyLarge.lineHeight.roundToPx() }
    // What the banner covers of the end, never more than the room there.
    val coveredBelow by rememberUpdatedState { minOf(barPadding() + rise(), normalRoom()) }
    val latestNoteRoom by rememberUpdatedState {
        val note = with(density) { noteHeight[0].toDp() }
        if (noteRows == 0) 0.dp else barPadding() + aboveNote + note + underNote
    }
    val reading = rememberReadingOn(
        list,
        memory,
        parts,
        feedChanges,
        viewport,
        remember(density, normalRoom, arrowRoom, barPadding, jumpButtonHeight, line, heldEnd) {
            object : FeedEdges {
                override val top get() = covered
                override val bottom get() = px(maxOf(barPadding(), coveredBelow()))
                override val button get() = px(
                    maxOf(latestButtonPadding(), buttonPadding() + buttonRise()) + FloatingMargin + jumpButtonHeight,
                )
                override val line = line
                override fun room(hasArrow: Boolean) = px(if (hasArrow) maxOf(normalRoom(), arrowRoom()) else normalRoom()) + heldEnd.room
                override fun roomWithNote(hasArrow: Boolean) = maxOf(room(hasArrow), px(latestNoteRoom()))
                private fun px(size: Dp) = with(density) { size.roundToPx() }
            }
        },
        width,
        actions.onSeen,
        actions.openAt,
    )
    SideEffect {
        reading.update(items, rowsBefore)
        reading.opensLong = goingOnChoices.opensLong
        reading.hasArrow = hasNextArrow
    }
    val newestLoaded = (items.firstOrNull { it is FeedItem.Posted } as? FeedItem.Posted)?.message?.id ?: 0
    val beyond = remember(state.realm.unreads, newestLoaded, feed.hasNewest) {
        if (feed.hasNewest || found != null) emptyList() else state.realm.unreadShownIn(narrow).filter { it > newestLoaded }.toList()
    }
    reading.updateBeyond(beyond)
    SideEffect { reading.followPassed(state.realm.unreads, beyond) }
    WatchReading(
        reading,
        memory,
        isInPlace,
        isPaused = isCovered || page?.isOpen == false,
        isWriting = { keyboard.getBottom(density) > 0 || boxPart() > 0f },
    )
    // Without the button over them, whose text would be hard to read.
    val hidden = remember(list, bottomPadding, jumpButtonHeight) {
        {
            val button = if (list.canScrollBackward) buttonLift() + FloatingMargin + jumpButtonHeight else 0.dp
            maxOf(bottomPadding(), button, coveredBelow())
        }
    }
    val isMarking = !isCovered && !memory.isPaused
    MarkSeen(list, viewport, stuckBar, items, parts, reading, isPaused = !isMarking, page, width, hidden, actions)
    LoadAtEdges(list, isSubscribed = narrow.channelId?.let { it in state.realm.channels } == true, actions)
    if (isInPlace) {
        SideEffect { heldEnd.onItems(items, isUnsubscribed) }
        FollowNewest(list, heldEnd, items, feed.hasNewest, viewport, arrivals)
        HoldAtNote(list, items, note, rowsBefore)
        // Only after something that was just done here, as otherwise messages would move by themselves.
        val isAnswer = when (note) {
            UNSUBSCRIBED_NOTE -> actions.hasLeftHere()
            UNREAD_NOTE -> state.unreadReason == UnreadReason.PAUSED
            else -> false
        }
        ShowNote(list, if (isAnswer) noteRows else 0)
    }
    if (writing != null) TellNearest(list, stuckBar, items, rowsBefore, writing::onNearest)
    writing?.answered?.let {
        KeepInView(list, it) {
            val padding = with(density) { Snapshot.withoutReadObservation(roomBelow).roundToPx() }
            room.height - padding - bar
        }
    }
    // Other conversations than the one you're writing to, as the web app's compose_fade.ts. They fade as the box opens.
    val writingTo = writing?.takeIf { it.showsRecipient }?.to
    fun Modifier.fadedUnless(conversation: Conversation) = if (writingTo == null || writingTo == conversation) {
        this
    } else {
        graphicsLayer { alpha = lerp(1f, FADED, opening.part) }
    }

    // Short conversations sit at the bottom, so the space above should look like part of them.
    val background = if (isConversation) ZulixTheme.colors.messageBackground else ZulixTheme.colors.feedBackground
    // For condensing long messages, read when they're measured and without following it.
    val viewportHeight = remember(list, room, slices) {
        { Snapshot.withoutReadObservation { if (slices.isWhole) list.layoutInfo.viewportSize.height else room.height } }
    }
    // The web app goes to an earlier unread message instead, if there is one. Here it
    // stays unread when skipped, so the message you were looking at opens.
    val openAt = { conversation: Conversation, messageId: Long? ->
        found?.onOpened?.invoke()
        onNavigate(conversation.toScreen().copy(messageId = messageId, place = messageId?.let(list::placeOf)))
    }
    val openMessage = { message: Message ->
        found?.onOpened?.invoke()
        onNavigate(message.conversation.toMessage(message.id, list.placeOf(message.id)))
    }
    if (pressed != null) SideEffect { pressed.place = { list.placeOf(pressed.message.id) } }
    val feedBar: @Composable (Conversation, LocalDate, () -> Long?, Modifier) -> Unit = { conversation, date, messageBelow, modifier ->
        RecipientHeader(
            conversation,
            date,
            realm,
            showChannel = narrow !is Narrow.InChannel,
            onClick = { openAt(conversation, messageBelow()) },
            // Messages scroll under the one at the top, also while it's faded.
            modifier = modifier.background(background).fadedUnless(conversation),
            onDateClick = { actions.onDate(date) },
            onHold = { actions.onHoldBar(conversation, messageBelow()) },
            matches = if (feed.topicMatches.isEmpty()) emptyList() else feed.topicMatches[messageBelow()].orEmpty(),
        )
    }
    val hasArrived = remember(list) { booleanArrayOf(false) }
    val pull =
        rememberPullFurther(list, narrow.takeIf { found == null && selected?.isOn != true }, isAtEnd, goingOnChoices, goingOn, onNavigate)
    val scrollSlop = with(density) { ScrollBack.toPx() }
    val scrolls = remember(reading, scrollSlop) { reading.scrolls(scrollSlop) }
    // An image opens with the others in the feed, to swipe through.
    val environment = LocalContentEnvironment.current
    val feedEnvironment = remember(environment) {
        environment.copy(
            onOpenWithOthers = { image -> openWithOthers(image, shownItems, environment) },
            onMediaTouched = { image ->
                actions.onMediaTouched(
                    image?.let {
                        shownItems.firstNotNullOfOrNull { item ->
                            (item as? FeedItem.Posted)?.message?.takeIf { hasThisImage(it, image) }?.id
                        }
                    },
                )
            },
        )
    }
    CompositionLocalProvider(LocalFeedViewportHeight provides viewportHeight, LocalContentEnvironment provides feedEnvironment) {
        LazyColumn(
            Modifier.nestedScroll(pull).nestedScroll(scrolls).graphicsLayer { translationY = -pull.shift }
                .sliced(slices, fromBottom = true).fillMaxSize().background(background)
                .drawWithContent { if (!viewport.isOnItsWay && !actions.isPassedOver(state.opening)) drawContent() }
                .onPlaced { viewport.coordinates = it }
                .onGloballyPositioned {
                    if (!isInPlace) return@onGloballyPositioned
                    if (memory.isArriving && !hasArrived[0]) {
                        hasArrived[0] = true
                        reading.arrive()
                    }
                    if (anchorTop != null) asked?.onLaidOut(scope, anchorTop, covered)
                    place.onLaidOut(scope)
                    sizes.onLaidOut()
                }.then(sizes),
            list,
            remember(roomBelow) { MovingPadding(FeedPadding, roomBelow) },
            reverseLayout = true,
        ) {
            if (note != null || hasNoteRoom) {
                item(key = note ?: UNREAD_NOTE) {
                    val placed = Modifier.besideButton(hasButton).inRoomBelow(
                        aboveNote,
                        underNote,
                        room = { roomBelow() - barPadding() },
                        highest = noteHeight,
                        isShown = isAtEnd,
                    ).onSizeChanged {
                        cardHeight.intValue = maxOf(cardHeight.intValue, it.height)
                        shownCard.intValue = it.height
                    }
                    val color = if (isConversation) ZulixTheme.colors.noteOnMessages else ZulixTheme.colors.noteOnFeed
                    // In a layer of its own, as text isn't drawn in the row's while that has no height.
                    // Its room is there at once, but it shows only when it's sure to stay.
                    val isUnsure = note == UNREAD_NOTE && state.unreadReason == UnreadReason.OLDER_UNREAD && isFirstInView == null
                    Box(placed.graphicsLayer { alpha = if (isUnsure) 0f else 1f }) {
                        when (note) {
                            ARCHIVED_NOTE -> ArchivedNote()

                            UNSUBSCRIBED_NOTE -> UnsubscribedNote(feed.isLoadingNewer, actions, color)

                            UNREAD_NOTE -> UnreadNote(
                                { state.unreadReason?.let(actions.explainUnread) },
                                actions.markAllReadBelow,
                                color,
                                least = if (hasButton) FloatingButtonSize else LeastNote,
                            )
                        }
                    }
                }
            }
            if (isLoadingLine) {
                item(key = NEWER_ROW) { LoadingMore(R.string.loading_newer) }
            } else if (newerError != null) {
                item(key = NEWER_ROW) {
                    PagingFailed(R.string.newer_failed, newerError, actions.loadNewer)
                }
            }
            items(items, key = { it.key }, contentType = { it.kind }) { item ->
                Arriving(remember(item.key) { Snapshot.withoutReadObservation { arrivals[item.key] } }) {
                    when (item) {
                        is FeedItem.Posted -> {
                            val changes = feedChanges.of(item.message)
                            val inFeed = remember(viewport, item.key) { viewport.message(item.key) }
                            val toShow = remember(viewport, item.key, focus) {
                                focus?.takeIf { it.messageId == item.message.id }?.spotKey
                                    ?.let { spotKey ->
                                        // Each slice of a feed that's still being built goes back to where it opens.
                                        PictureToShow(spotKey, canShow = { slices.isWhole }) { viewport.bringIntoView(item.key, it) }
                                    }
                            }
                            if (toShow != null) {
                                LaunchedEffect(toShow) {
                                    // Laid out by then, if it's there. Until all of the feed has its place, nothing in it does.
                                    snapshotFlow { screen?.isPlaced != false && slices.isWhole }.first { it }
                                    repeat(2) { withFrameNanos {} }
                                    toShow.giveUp()
                                }
                            }
                            val isFocused by remember(memory, item.message.id) { derivedStateOf { memory.focused == item.message.id } }
                            if (isFocused) FollowForTalkBack(inFeed.rowFocus)
                            val isSelected by remember(selected, item.message.id) {
                                derivedStateOf { selected?.takeIf { it.isOn }?.let { item.message.id in it } }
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
                                        Modifier.fadedUnless(item.message.conversation)
                                    },
                                    statusEmoji = realm.statusEmojiOf(item.message.senderId),
                                    history = editHistoryLink(item.message, realm, onNavigate),
                                    isBeingEdited = item.message.id in state.beingEdited,
                                    onOpenReminder = actions.onOpenReminder,
                                    onClick = found?.let { { openMessage(item.message) } },
                                    onDoubleTap = { actions.pickReaction(item.message) }.takeIf {
                                        realm.canReact(item.message, item.isHidden())
                                    },
                                    isFocused = isFocused,
                                    pulse = asked?.takeIf { it.id == item.message.id }?.pulse?.strength,
                                    isSelected = isSelected.takeUnless { item.isHidden() },
                                    onSelect = { selected?.toggle(item.message) },
                                )
                            }
                        }

                        is FeedItem.Outgoing -> OutgoingRow(
                            item,
                            realm.users[realm.selfUserId],
                            onRetry = { actions.retrySend(item.message.localId) },
                            onDiscard = { actions.discard(item.message.localId) },
                            Modifier.fadedUnless(item.message.conversation),
                            statusEmoji = realm.statusEmojiOf(realm.selfUserId),
                        )

                        is FeedItem.Date -> DateDivider(item, onClick = { actions.onDate(item.date) })

                        is FeedItem.Subscription -> SubscriptionDivider(item.isSubscribed)

                        is FeedItem.Recipient -> feedBar(item.conversation, item.date, { item.firstMessageId }, Modifier)
                    }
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
                            LoadingMore(R.string.loading_older)
                        } else {
                            PagingFailed(R.string.older_failed, olderError, actions.loadOlder)
                        }
                    }
                }
            } else if (feed.hasOldest && items.isNotEmpty()) {
                item(key = "oldest") {
                    OldestNote(narrow, realm, feed.isHistoryLimited, found?.onSearch ?: { onNavigate(Screen.Search(search = it)) })
                }
            }
        }
    }

    if (hasTyping && feed.hasNewest) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            TypingNotice(state, Modifier.belowNewest(list, noteRows), end = besideButton + 8.dp)
        }
    }

    if (stuckBar != null) {
        StuckBarView(stuckBar, list) { bar -> feedBar(bar.conversation, bar.date, stuckBar::messageId, Modifier) }
    }

    banner()

    PullNote(
        pull,
        Modifier.align(Alignment.BottomCenter).padding(FloatingMargin).offset {
            IntOffset(0, -(buttonPadding() + buttonRise()).roundToPx())
        },
    )

    JumpButton(
        list,
        narrow.takeIf { found == null },
        state.realm,
        isAtEnd,
        memory,
        reading,
        goingOnChoices,
        goingOn,
        actions,
        onNavigate,
        opened,
        Modifier.align(Alignment.BottomEnd).padding(FloatingMargin).offset { IntOffset(0, -buttonLift().roundToPx()) }
            // Centered over the button to write with, which a conversation doesn't have.
            .widthIn(min = if (isConversation) 0.dp else FloatingButtonSize).wrapContentWidth(),
    )
}

/** Has TalkBack go on to the message that the button went to, and read it. */
@Composable
private fun FollowForTalkBack(row: RowFocus) {
    val accessibility = LocalContext.current.getSystemService<AccessibilityManager>()
    LaunchedEffect(row) {
        if (accessibility?.isTouchExplorationEnabled == true) row.take()
    }
}

/** Records what's read, and ends reading on once you do something else. */
@Composable
private fun WatchReading(reading: ReadingOn, memory: ReadingMemory, isInPlace: Boolean, isPaused: Boolean, isWriting: () -> Boolean) {
    val owner = LocalLifecycleOwner.current
    val paused by rememberUpdatedState(isPaused)
    val writes by rememberUpdatedState(isWriting)
    val place = LocalPlace.current
    if (place != null) {
        LaunchedEffect(place, memory, reading) {
            snapshotFlow { place.isShown }.drop(1).filter { !it }.collect {
                memory.focused = null
                reading.finishJump()
            }
        }
    }
    LaunchedEffect(reading, owner, isInPlace) {
        if (!isInPlace) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { !paused }.first { it }
            reading.onOpened()
            launch { snapshotFlow { writes() }.filter { it }.collect { reading.end() } }
            launch { snapshotFlow { reading.canDropRoom }.filter { it }.collect { reading.dropRoom() } }
            // While only the button marks, more of the message it's at may still come onto the screen, as when it's laid out anew.
            snapshotFlow {
                when {
                    paused || (memory.isPaused && (reading.isGoing || !reading.hasPart)) -> null
                    else -> reading.shown to memory.focused.takeIf { memory.isPaused }
                }
            }.collect { if (it != null) reading.look(only = it.second) }
        }
    }
}

/**
 * Whether the button to write is level with a note's card. It stays there after the note, until one leaves the screen, as it
 * would drop from under a finger otherwise.
 */
@Stable
private class NoteLevel {
    var hasNote by mutableStateOf(false)
        private set

    /** Null until it's known whether the feed opens with a note. */
    private var level by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)

    /** From 0, where the button is without a note, to 1. */
    val part: Float get() = level?.value ?: 0f

    fun onNote(isThere: Boolean) {
        hasNote = isThere
        if (level == null) level = start()
    }

    suspend fun watch(spec: AnimationSpec<Float>, isShown: () -> Boolean): Unit = coroutineScope {
        launch { snapshotFlow { level.takeIf { hasNote } }.collect { it?.animateTo(1f, spec) } }
        snapshotFlow(isShown).drop(1).filter { !it }.collect { if (level != null) level = start() }
    }

    private fun start() = Animatable(if (hasNote) 1f else 0f)
}

/** The room a feed has, in pixels. */
@Stable
private class FeedRoom(val width: Int, height: Int) {
    var height by mutableIntStateOf(height)
}

/** The whole room for a feed. Its [content] isn't composed again for another height, which changes in every frame as the keyboard moves. */
@Composable
private fun BoxWithRoom(content: @Composable BoxScope.(FeedRoom) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val room = remember(constraints.maxWidth) { FeedRoom(constraints.maxWidth, constraints.maxHeight) }
    room.height = constraints.maxHeight
    Box(Modifier.fillMaxSize()) { content(room) }
}

/** Lists learn from each kind how long the next one takes to build ahead. A table takes several times as long as other messages. */
private val FeedItem.kind: Any
    get() = if (this is FeedItem.Posted && message.content.blocks.any { it is Block.Table }) Block.Table::class else this::class

/** The place a [list] is at before it's laid out, for finding it again among other items. */
private class Kept(list: LazyListState, items: List<FeedItem>, before: Int) {
    private val index = list.firstVisibleItemIndex
    private val offset = list.firstVisibleItemScrollOffset
    private val key = items.getOrNull(index - before)?.key

    fun find(items: List<FeedItem>, before: Int): Pair<Int, Int> {
        val now = if (key == null) -1 else items.indexOfFirst { it.key == key }
        return (if (now < 0) index else now + before) to offset
    }
}

/**
 * Has the message with [messageId] move up with the others only as far as it stays in view, as the text box and the
 * keyboard come up below it. The feed has [room] for it, in pixels.
 */
@Composable
private fun KeepInView(list: LazyListState, messageId: Long, room: () -> Int) {
    val now = room()
    SideEffect {
        // Before the list is laid out with less room than it had.
        val row = list.layoutInfo.visibleItemsInfo.find { it.key == messageId } ?: return@SideEffect
        val highest = (now - row.size).coerceAtLeast(0)
        if (row.offset > highest) list.requestScrollToItem(row.index, -highest)
    }
}

/** Opens the text box of a feed of several conversations, which may all be in the channel with [channelId]. */
@Composable
private fun WriteButton(channelId: Int?, onNavigate: (Screen) -> Unit, onClick: () -> Unit) {
    val label = stringResource(R.string.compose_write)
    WithComposeMenu(rememberMorphSpot("write", fabLook()), onNavigate, channelId) { modifier ->
        FloatingActionButton(onClick, modifier) { AppIcon(R.drawable.ic_symbol_edit_square, contentDescription = label) }
    }
}

/** For the saved messages of a feed built ahead. After that there are none. */
private val SAVED_WAIT = 1.seconds

/** Around a button over the messages. */
internal val FloatingMargin = 16.dp

/** Between two of them. */
private val ButtonGap = 12.dp

/** Between that and the end of the newest message. */
private val AboveJumpButton = 19.dp

/** How far up you scroll to go back to something, and not by accident. */
private val ScrollBack = 24.dp

/** The web app's message-fade (zulip.css). */
private const val FADED = 0.4f

/** The conversation of the newest message from the row [from] on. */
private fun List<FeedItem>.nearestConversation(from: Int): Conversation? {
    for (index in from.coerceAtLeast(0)..lastIndex) {
        when (val item = this[index]) {
            is FeedItem.Posted -> return item.message.conversation
            is FeedItem.Outgoing -> return item.message.conversation
            is FeedItem.Date, is FeedItem.Recipient, is FeedItem.Subscription -> Unit
        }
    }
    return null
}

/** Tells the conversation nearest the bottom of the screen, where someone who starts writing most likely means to. */
@Composable
private fun TellNearest(
    list: LazyListState,
    bar: StuckBar?,
    items: List<FeedItem>,
    before: Int,
    onNearest: (Conversation?, isScrolling: Boolean) -> Unit,
) {
    val latestItems by rememberUpdatedState(items)
    val rows by rememberUpdatedState(before)
    LaunchedEffect(list, bar) {
        // From a drag until the list comes to rest. The list also scrolls by itself, to messages that arrive.
        var isScrolling = false
        launch {
            listOfNotNull(list.interactionSource, bar?.interactions).map { it.interactions }.merge()
                .collect { if (it is DragInteraction.Start) isScrolling = true }
        }
        snapshotFlow { latestItems.nearestConversation(list.firstVisibleItemIndex - rows) to list.isScrollInProgress }
            .collect { (nearest, isMoving) ->
                onNearest(nearest, isScrolling)
                if (!isMoving) isScrolling = false
            }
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

/** Opens where [list] is now, which shows the same messages. [hasNewest]: whether the list ends with the newest one. */
private fun Screen.Feed.at(list: LazyListState?, hasNewest: Boolean): Screen.Feed {
    if (list == null) return this
    if (hasNewest && !list.canScrollBackward) return copy(messageId = null, place = null, opensAtNewest = true, pulses = false)
    // By the message at the top, as the one at the bottom may show too little of itself to open there.
    val messageId = list.layoutInfo.visibleItemsInfo.lastOrNull { it.key is Long }?.key as? Long ?: return this
    // The keyboard may still be closing, after renaming it here.
    val place = list.placeOf(messageId)?.copy(height = list.layoutInfo.viewportSize.height)
    return copy(messageId = messageId, place = place, opensAtNewest = false, pulses = false)
}

/** Opens [image], which may be a video, in the media viewer, which pages through the feed's others too. */
private fun openWithOthers(image: Image, items: List<FeedItem>, environment: ContentEnvironment) {
    // The same picture can be in two messages: the one tapped is that very object.
    val message = items.firstNotNullOfOrNull { item ->
        (item as? FeedItem.Posted)?.message?.takeIf { message -> viewerMedia(listOf(message), environment).any { it.first === image } }
    }
    val found = message?.let { viewerMedia(listOf(it), environment) }.orEmpty()
    val viewed = found.firstOrNull { it.first === image } ?: return environment.onOpenInViewer(image.toViewer(environment))
    environment.onOpenInViewer(viewed.second)
}

/** While the server is asked about what's older or newer than the messages shown. */
@Composable
internal fun LoadingMore(@StringRes text: Int) = QuietLine(stringResource(text))

/** What there is to say at an end of the feed. */
@Composable
internal fun QuietLine(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

/** At an end of the feed that isn't the end of the history. It goes on by itself once the connection is back. */
@Composable
internal fun PagingFailed(@StringRes text: Int, error: Throwable, onRetry: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    // The banner about the connection says why, but not why the server refused.
    val reason = (error as? ZulipException)?.message?.let { " $it" }.orEmpty()
    RequestError(stringResource(text) + reason, style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center))
    TextAction(stringResource(R.string.retry), onRetry)
}

/** Below the newest message, where the web app has it too (bookend.hbs). */
@Composable
private fun ArchivedNote() = Text(
    stringResource(R.string.channel_archived),
    Modifier.padding(vertical = ArchivedInset),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

/** Makes one line of text level with the button to write. */
private val ArchivedInset = 20.dp

/** The same place in a channel you aren't subscribed to, whose changes don't come by themselves. */
@Composable
private fun UnsubscribedNote(isLoading: Boolean, actions: FeedActions, color: Color) = NoteWithActions(
    actions.explainUnsubscribed,
    color,
    R.string.feed_not_subscribed,
    R.string.feed_not_subscribed_short,
) { held, areStacked ->
    FilledTonalButton(actions.subscribe, ButtonDefaults.shapes(), held) { Text(stringResource(R.string.subscribe)) }
    val load = stringResource(R.string.feed_load_updates)
    if (areStacked) {
        // With an outline, both have the same edges.
        val colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
        OutlinedButton(actions.loadUpdates, ButtonDefaults.shapes(), held, enabled = !isLoading, colors = colors) { Text(load) }
    } else {
        TextAction(load, actions.loadUpdates, held, enabled = !isLoading)
    }
}

/** The same place where messages stay unread, as the web app's banner over the message box. It's at least [least] high. */
@Composable
private fun UnreadNote(onExplain: () -> Unit, onMarkAllRead: () -> Unit, color: Color, least: Dp) =
    NoteWithActions(onExplain, color, R.string.stays_unread, isOneLine = true, least = least) { held, _ ->
        TextAction(stringResource(R.string.mark_read_confirm), onMarkAllRead, held)
    }

/**
 * On a card of [color], the [buttons] are after the text if [isOneLine] and both fit. Otherwise they're below it, beside each
 * other, or if there's no room for that, stacked and as wide as the text. The text is the [short] one if the other would make the
 * note higher than [HighestNote]. A tap on the card or holding it does [onExplain], and so does holding a button, which takes
 * the modifier for that.
 */
@Composable
private fun NoteWithActions(
    onExplain: () -> Unit,
    color: Color,
    @StringRes text: Int,
    @StringRes short: Int = text,
    isOneLine: Boolean = false,
    least: Dp = 0.dp,
    buttons: @Composable (Modifier, areStacked: Boolean) -> Unit,
) {
    val label = stringResource(R.string.note_explain)
    val said = stringResource(text)
    val held = Modifier.onHold(onHold = onExplain).semantics {
        onLongClick(label) {
            onExplain()
            true
        }
    }
    val inset = TextActionInset
    val labelHeight = MaterialTheme.typography.labelLarge.lineHeight
    // Material's own clickable card can't be held.
    Card(
        Modifier.fillMaxWidth().clip(CardDefaults.shape).holdable(label, onExplain, onClickLabel = label, onClick = onExplain)
            .semantics { contentDescription = said },
        colors = CardDefaults.cardColors(color),
    ) {
        // Without the room for touch around the buttons, so that gaps are as they look. A touch beside a button still counts.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            SubcomposeLayout { constraints ->
                val padding = NotePadding.roundToPx()
                val width = constraints.maxWidth - 2 * padding
                val gap = NoteGap.roundToPx()
                val shift = inset.roundToPx()

                fun textOf(@StringRes option: Int) = subcompose(option) {
                    // The card says it already.
                    Text(
                        stringResource(option),
                        Modifier.clearAndSetSemantics {},
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }.single()

                val long = textOf(text)
                val row = subcompose(BESIDE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(NoteButtonGap)) { buttons(held, false) }
                }.single().measure(Constraints())
                // The last button ends with empty padding, which may reach into the card's.
                val rowWidth = row.width - shift
                val oneLine = long.maxIntrinsicWidth(Constraints.Infinity) + gap + rowWidth - shift
                if (isOneLine && oneLine <= width) {
                    val note = long.measure(Constraints())
                    val height = maxOf(least.roundToPx(), note.height, row.height)
                    return@SubcomposeLayout layout(constraints.maxWidth, height) {
                        note.placeRelative(padding, (height - note.height) / 2)
                        row.placeRelative(padding + note.width + gap - shift, (height - row.height) / 2)
                    }
                }
                val areStacked = rowWidth > width
                val below = if (!areStacked) {
                    row
                } else {
                    subcompose(STACKED) {
                        Column(verticalArrangement = Arrangement.spacedBy(NoteButtonGap)) { buttons(held.fillMaxWidth(), true) }
                    }.single().measure(Constraints.fixedWidth(width))
                }
                // A button without a background is only its label, which is in line with the text and has the same gaps.
                val isLabel = isOneLine && !areStacked
                val out = if (isLabel) ((row.height - labelHeight.roundToPx()) / 2).coerceAtLeast(0) else 0
                val around = 2 * padding + gap + below.height - 2 * out
                val chosen = if (short == text ||
                    long.minIntrinsicHeight(width) + around <= HighestNote.roundToPx()
                ) {
                    long
                } else {
                    textOf(short)
                }
                val note = chosen.measure(Constraints(maxWidth = width))
                layout(constraints.maxWidth, note.height + around) {
                    note.placeRelative(padding, padding)
                    below.placeRelative(if (isLabel) padding - shift else padding, padding + note.height + gap - out)
                }
            }
        }
    }
}

/** The ways the buttons of a note are laid out. */
private const val BESIDE = "beside"
private const val STACKED = "stacked"

/** Around everything on a note's card. */
private val NotePadding = 16.dp

/** Between a note's text and its buttons, or what a button without a background says. */
private val NoteGap = 12.dp

/** Between two buttons. */
private val NoteButtonGap = 8.dp

/** Between a note and the round buttons beside and above it. */
private val NoteToButton = 12.dp

/** From a note to the screen's edge, where the button to write is beside it. */
private val BesideNote = FloatingMargin + FloatingButtonSize + NoteToButton

/** The least height of a note with no button beside it. */
private val LeastNote = 48.dp

/** How high [note] will be in a card of [width], before it has been laid out. Buttons that have to be stacked make it higher. */
@Composable
private fun expectedNoteHeight(note: String?, width: Dp, least: Dp): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val text = when (note) {
        UNREAD_NOTE -> stringResource(R.string.stays_unread)
        UNSUBSCRIBED_NOTE -> stringResource(R.string.feed_not_subscribed)
        ARCHIVED_NOTE -> stringResource(R.string.channel_archived)
        else -> return 0.dp
    }
    val button = stringResource(R.string.mark_read_confirm)
    return remember(measurer, type, density, width, least, note, text, button) {
        with(density) {
            val inner = (width - NotePadding * 2).roundToPx().coerceAtLeast(0)
            val label = measurer.measure(button, type.labelLarge, maxLines = 1).size.width
            val oneLine =
                measurer.measure(text, type.bodySmall, maxLines = 1, softWrap = false).size.width + NoteGap.roundToPx() + label
            val lines = measurer.measure(text, type.bodySmall, constraints = Constraints(maxWidth = inner)).size.height.toDp()
            when {
                note == ARCHIVED_NOTE -> lines + ArchivedInset * 2
                note == UNSUBSCRIBED_NOTE -> NotePadding * 2 + lines + NoteGap + ButtonDefaults.MinHeight
                oneLine <= inner -> least
                else -> NotePadding * 2 + lines + NoteGap + type.labelLarge.lineHeight.toDp()
            }
        }
    }
}

/** What still leaves most of a phone's screen to the messages. */
private val HighestNote = 240.dp

/** The margins of a note at the sides, clear of the button to write. */
private fun Modifier.besideButton(hasButton: Boolean) = padding(start = NoteMargin, end = if (hasButton) BesideNote else NoteMargin)

/** Around a note, the same as below the button to write. */
private val NoteMargin = FloatingMargin

/**
 * Puts a note into the [room] the list keeps free at its end, so that it takes only what it needs more than that, with
 * [above] and [below] free around it. It keeps the room of the [highest] one, which it updates. Without [isShown], it's only that.
 */
private fun Modifier.inRoomBelow(above: Dp, below: Dp, room: () -> Dp, highest: IntArray, isShown: Boolean) =
    layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        highest[0] = maxOf(highest[0], content.height)
        val free = room().roundToPx()
        val under = below.roundToPx()
        val height = (above.roundToPx() + highest[0] + under - free).coerceAtLeast(0)
        layout(content.width, height) { if (isShown) content.place(0, height + free - under - content.height) }
    }

/** The keys of the notes below the newest message, of which one shows at a time. */
private const val ARCHIVED_NOTE = "archived"
private const val UNSUBSCRIBED_NOTE = "unsubscribed"
private const val UNREAD_NOTE = "unread"
private val NOTES = setOf(ARCHIVED_NOTE, UNSUBSCRIBED_NOTE, UNREAD_NOTE)

/**
 * Keeps the rows on screen where they are when others come below them. The list does so itself,
 * but for two things: many rows at once, as after a time without a connection, since it looks
 * through only about 100 either way for the row it's held to; and the line or note below the newest message,
 * which it would hold instead of that message. [before] is how many rows the list has before [items].
 */
@Composable
private fun HoldPlace(list: LazyListState, items: List<FeedItem>, before: Int, viewport: FeedViewport) {
    val previous = remember(list) { arrayOf(items) }
    // Before the new rows are laid out.
    SideEffect {
        val old = previous[0]
        previous[0] = items
        // A message that's opening or closing has its own place.
        if (viewport.holdAmong(items, before) || old === items) return@SideEffect
        val visible = list.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull { it.index == list.firstVisibleItemIndex } ?: return@SideEffect
        // With the line for newer ones or the note at the bottom, the message above them is the one to hold.
        val isAboveLine = first.key in BELOW_NEWEST
        val row = if (isAboveLine) visible.firstOrNull { it.key !in BELOW_NEWEST } ?: return@SideEffect else first
        val index = row.index
        val key = row.key
        if (!isAboveLine && items.getOrNull(index - before)?.key == key) return@SideEffect
        val now = items.indexOfFirst { it.key == key } + before
        // Gone, or nothing came below it.
        if (now < before || (isAboveLine && now == before)) return@SideEffect
        val offset = if (isAboveLine) -row.offset else list.firstVisibleItemScrollOffset
        if (isAboveLine || abs(now - index) >= FAR) list.requestScrollToItem(now, offset)
    }
}

/** The key of the line below the newest message while more load, or if they can't. */
internal const val NEWER_ROW = "newer"

private val BELOW_NEWEST = setOf<Any>(NEWER_ROW, UNSUBSCRIBED_NOTE, UNREAD_NOTE)

/** Fewer rows than a list looks through by itself for the one it's held to. */
private const val FAR = 90

/** How much of a message has to show for it to count as seen where not all of it has to, unless it's all there is. */
private val SeenHeight = 24.dp

/** Reports messages as seen only while the app is really in front. */
@Composable
private fun MarkSeen(
    list: LazyListState,
    viewport: FeedViewport,
    stuckBar: StuckBar?,
    items: List<FeedItem>,
    parts: SeenParts,
    reading: ReadingOn,
    /** While a message's menu covers the feed: hiding the keyboard for it brings more messages into the list. */
    isPaused: Boolean,
    page: ChannelPage?,
    /** What the heights of the rows depend on. */
    layoutKey: String,
    /** What the bars and the button to write with take of the feed's bottom. */
    bottomPadding: () -> Dp,
    actions: FeedActions,
) {
    // Looked up by the visible rows' keys, so a scroll frame doesn't walk the whole window.
    val messages = remember(items) {
        HashMap<Any, Message>(items.size * 2).apply { for (item in items) if (item is FeedItem.Posted) put(item.key, item.message) }
    }
    val latestMessages by rememberUpdatedState(messages)
    val paused by rememberUpdatedState(isPaused)
    val owner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val enough = with(density) { SeenHeight.roundToPx() }
    val latestActions by rememberUpdatedState(actions)
    // While the screen still comes in, so that the room for the note about it goes unseen. The first layout may hold only the
    // link's message, so that it's out of view is known only below, once the screen is in place.
    LaunchedEffect(list, stuckBar) {
        snapshotFlow {
            val first = latestActions.firstToReach()?.takeIf { it != Long.MIN_VALUE }
            val layout = list.layoutInfo
            when {
                latestActions.isFirstInView() != null -> false
                first == null -> null
                layout.reaches(first, latestMessages, layout.viewportEndOffset - (stuckBar?.bottom ?: 0)) -> true
                else -> null
            }
        }.filterNotNull().first().let { if (it) latestActions.onFirstLaidOut(true) }
    }
    LaunchedEffect(list, viewport, stuckBar, page, owner, density, parts, layoutKey, bottomPadding) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow {
                val needsWhole = latestActions.needsWhole()
                // A message that opens or closes comes into view while it's shorter than it will be.
                val isChanging = needsWhole && viewport.isHolding
                // A feed that peeks in during a swipe from the topics isn't open yet.
                val byKey = if (paused || page?.isOpen == false || isChanging) emptyMap() else latestMessages
                val layout = list.layoutInfo
                // What the stuck bar covers isn't seen.
                val top = layout.viewportEndOffset - (stuckBar?.bottom ?: 0)
                val bottom = layout.viewportStartOffset + with(density) { bottomPadding().roundToPx() }
                val first = latestActions.firstToReach()
                if (first != null) {
                    if (!layout.reaches(first, byKey, top)) {
                        return@snapshotFlow Seen(missesFirst = first != Long.MIN_VALUE && layout.visibleItemsInfo.any { it.key in byKey })
                    }
                }
                val seen = layout.visibleItemsInfo.mapNotNull { row ->
                    val message = byKey[row.key]?.takeIf { row.size > 0 } ?: return@mapNotNull null
                    if (message.isRead) {
                        // Marked as unread later, it has to be seen again. Until then the button may still go through its parts.
                        if (!reading.isKept(message.id)) parts.forget(message.id)
                        return@mapNotNull null
                    }
                    val end = row.offset + row.size
                    val isSeen = if (needsWhole) {
                        // Adding the same again changes nothing, so it doesn't matter how often this runs.
                        parts.add(message.id, row.size, layoutKey, from = end - minOf(end, top), to = end - maxOf(row.offset, bottom))
                    } else {
                        // One that came below the newest you were reading peeks out by a few pixels.
                        minOf(end, top) - maxOf(row.offset, layout.viewportStartOffset) >= minOf(row.size, enough)
                    }
                    message.id.takeIf { isSeen }
                }
                Seen(seen, reachesFirst = first != null)
            }.distinctUntilChanged().collect { (ids, reachesFirst, missesFirst) ->
                if (missesFirst && latestActions.isFirstInView() == null) {
                    // Two frames later the feed is where it stays, and the effect above has seen it.
                    repeat(2) { withFrameNanos {} }
                    if (latestActions.isFirstInView() == null) latestActions.onFirstLaidOut(false)
                }
                if (reachesFirst) latestActions.onFirstReached()
                if (ids.isEmpty()) return@collect
                reading.onMarked(ids)
                latestActions.onSeen(ids)
            }
        }
    }
}

/** Whether the top of the message [first] is on the screen, or below it. */
private fun LazyListLayoutInfo.reaches(first: Long, messages: Map<Any, Message>, top: Int) = visibleItemsInfo.any { row ->
    val id = messages[row.key]?.id ?: return@any false
    id < first || (id == first && row.offset + row.size <= top)
}

/** Messages that were seen, and whether [FeedActions.firstToReach] is on the screen or passed by. */
private data class Seen(val ids: List<Long> = emptyList(), val reachesFirst: Boolean = false, val missesFirst: Boolean = false)

/** Once you subscribe to the channel, new messages come by themselves, after one more look for those that came until then. */
@Composable
private fun LoadAtEdges(list: LazyListState, isSubscribed: Boolean, actions: FeedActions) {
    LaunchedEffect(list, isSubscribed) {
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
private fun FollowNewest(
    list: LazyListState,
    heldEnd: HeldEnd,
    items: List<FeedItem>,
    hasNewest: Boolean,
    viewport: FeedViewport,
    arrivals: Arrivals,
) {
    val newest = items.firstOrNull()
    var previous by remember { mutableStateOf(newest) }
    // Rows below where you are that it hasn't gone to yet, as the next came before they showed.
    val behind = remember { intArrayOf(0) }
    LaunchedEffect(newest?.key) {
        val before = previous
        if (newest?.key == before?.key) return@LaunchedEffect
        val arrived = items.indexOfFirst { it.key == before?.key }
        previous = newest
        // Once the server has the message you sent, that's another row in its place, maybe before the list got there.
        val isSent = newest is FeedItem.Outgoing || (before is FeedItem.Outgoing && arrived < 0)
        val behindBefore = behind[0]
        behind[0] = 0
        if (!isSent && (arrived > MANY_AT_ONCE || viewport.isAtBroughtUp)) return@LaunchedEffect
        behind[0] = behindBefore + arrived.coerceAtLeast(0)
        if (newest != null) arrivals.awaitShown(newest.key)
        behind[0] = 0
        // The row about subscribing is no message to go to, so it only comes into view from the very end.
        val isNearEnd = if (newest is FeedItem.Subscription) {
            list.firstVisibleItemIndex <= 1 && list.firstVisibleItemScrollOffset == 0
        } else {
            list.firstVisibleItemIndex - behindBefore <= 3
        }
        // The list holds its place by key, so an item that was at the bottom is now just above it.
        if (hasNewest && (isSent || isNearEnd)) {
            // What came takes the room that a banner has left, before it pushes anything up.
            heldEnd.settleFirst()
            list.animateScrollToItem(0)
        }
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

/**
 * Keeps the newest message where it is at the very end of the feed when a [note] comes below it, goes or changes. The list would
 * keep the end instead, and make room there. [before] is how many rows come before [items].
 */
@Composable
private fun HoldAtNote(list: LazyListState, items: List<FeedItem>, note: String?, before: Int) {
    val previous = remember(list) { arrayOf(note, items.firstOrNull()?.key) }
    // Before the note is laid out.
    SideEffect {
        val newest = items.firstOrNull()?.key
        val isOther = previous[0] != note && previous[1] == newest
        previous[0] = note
        previous[1] = newest
        if (!isOther || list.isScrollInProgress) return@SideEffect
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == newest } ?: return@SideEffect
        if (list.firstVisibleItemIndex <= row.index && row.offset >= 0) list.requestScrollToItem(before, -row.offset)
    }
}

/** Right below the newest row of the [list], which has [noteRows] below it, and nowhere while that's out of view. */
private fun Modifier.belowNewest(list: LazyListState, noteRows: Int) = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val info = list.layoutInfo
        val newest = info.visibleItemsInfo.firstOrNull { it.index == noteRows } ?: return@layout
        // In a list from the bottom up, offsets count up from the padding below.
        content.place(0, info.viewportSize.height - info.beforeContentPadding - newest.offset)
    }
}

@Composable
private fun TypingNotice(state: FeedUiState, modifier: Modifier, end: Dp = 16.dp) {
    val typing = state.typing - state.realm.mutedUserIds
    if (typing.isEmpty()) return
    val names = typing.map(state.realm::userName).sorted()
    Text(
        if (names.size > 3) {
            stringResource(R.string.typing_many)
        } else {
            pluralStringResource(R.plurals.typing, names.size, names.joinToString(", "))
        },
        modifier.fillMaxWidth().padding(start = 16.dp, end = end),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
