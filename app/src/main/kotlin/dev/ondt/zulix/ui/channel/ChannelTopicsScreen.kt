package dev.ondt.zulix.ui.channel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateTopics
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.store.ShownTopics
import dev.ondt.zulix.data.AppLifecycle
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.WhileAwake
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BesideButton
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.FirstShown
import dev.ondt.zulix.ui.components.FloatingButtonSize
import dev.ondt.zulix.ui.components.FloatingButtonVisibility
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.RefreshFailed
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.SteadyMotion
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.noticeRoom
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.components.rememberHalfSheetState
import dev.ondt.zulix.ui.components.withoutBottom
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.feed.rememberRealmWithoutChannels
import dev.ondt.zulix.ui.home.ConversationRow
import dev.ondt.zulix.ui.home.TopicSheet
import dev.ondt.zulix.ui.home.countReader
import dev.ondt.zulix.ui.home.key
import dev.ondt.zulix.ui.newconversation.WithComposeMenu
import dev.ondt.zulix.ui.orPlace
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.rememberNow
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class ChannelTopicsUiState(
    val realm: RealmState,
    /** Null while there's nothing to show: no saved list, and no saved messages in the channel. */
    val groups: List<TopicGroup>?,
    /** Whether the channel has topics, though the view may leave out all of them. */
    val hasTopics: Boolean = false,
    val view: TopicView = TopicView(),
    /** The text to find, as [groups] have it. */
    val query: String = "",
    /** How it goes with the topics that [groups] may lack, or null if they have all. */
    val rest: RestOfTopics? = null,
    /** Shown as a thin bar: the [rest] is awaited, you asked again, or it takes long to bring the list up to date. */
    val isFetching: Boolean = false,
    /** Why the list couldn't be fetched last time, unless the notice about the connection says so. */
    val error: Throwable? = null,
)

/** How fetching the list goes, and whether you asked for that. */
private data class Refresh(
    val isRunning: Boolean,
    val isAsked: Boolean,
    val error: Throwable?,
    val status: ConnectionStatus,
    val isLong: Boolean = false,
) {
    /** Whether the connection was lost, and nobody needs to know: the notice says so, or it's back and the list is being fetched again. */
    val isErrorOver get() = error is IOException && (status != ConnectionStatus.LIVE || (isRunning && !isAsked))
}

/** The channel's topics, or null while there are none to show, and whether any message is saved that tells how old they are. */
private data class ListedRows(val realm: RealmState, val rows: List<ConversationRow>?, val shown: ShownTopics, val hasTimes: Boolean)

/** Which topics to show, when it is, and for which time the list was opened. */
private data class Viewed(val view: TopicView, val query: String, val today: LocalDate, val opened: Int)

private const val PAGE = 30

/** A list that's only brought up to date does so quietly for this long. */
private val QUIET = 1.seconds

/** It takes a few seconds without an answer until the connection counts as lost. */
private val UNTIL_LOST = 5.seconds

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = ChannelTopicsViewModel.Factory::class)
class ChannelTopicsViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int,
    /** Whether the list is built ahead, out of sight, so that it can come in at once. */
    @Assisted isAhead: Boolean,
    shownLogin: ShownLogin,
    private val views: TopicViewSettings,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int, isAhead: Boolean): ChannelTopicsViewModel
    }

    private val login = shownLogin.get()
    private val session = login.session

    val status: StateFlow<ConnectionStatus> = session.status

    /** You asked for the list, so it doesn't wait for a connection and shows that it's on its way. */
    private var isAsked by mutableStateOf(false)
    private var isWaiting by mutableStateOf(false)

    private val shown = FirstShown().apply { if (!isAhead) come() }

    /** Once the list shows, it asks the server for what it lacks. */
    fun onShown() = shown.come()

    /** Only how fetching the server's list goes: the topics themselves are the session's, which keeps them current. */
    private val list = ServerContent(viewModelScope, status, initial = Unit) {
        if (!shown.hasCome) {
            isWaiting = true
            shown.await()
        }
        // With topics to show meanwhile, the notice about the connection says that they may be out of date.
        if (!isAsked && status.value != ConnectionStatus.LIVE && session.shownTopics(channelId).first().topics.isNotEmpty()) {
            isWaiting = true
            status.first { it == ConnectionStatus.LIVE }
        }
        isWaiting = false
        session.refreshTopicList(channelId)
    }

    private val refresh =
        combine(snapshotFlow { Triple(list.isLoading && !isWaiting, isAsked, list.error) }, status) { (running, asked, error), status ->
            Refresh(running, asked, error, status)
        }.transformLatest {
            when {
                it.isRunning -> {
                    emit(it)
                    delay(QUIET)
                    emit(it.copy(isLong = true))
                }

                // Whether it's only the connection isn't known at once. What you asked for has its answer.
                it.error is IOException && it.status == ConnectionStatus.LIVE && !it.isAsked -> {
                    emit(it.copy(error = null))
                    delay(UNTIL_LOST)
                    emit(it)
                }

                else -> emit(it)
            }
        }

    /** The text in the View sheet's field, which isn't kept, as in Recent. */
    val field = TextFieldState()

    /** Counts up when Zulix leaves the screen: nobody looks at the list then, so coming back is opening it again. */
    private val opened = AppLifecycle.state.map { it.isAtLeast(Lifecycle.State.STARTED) }
        .distinctUntilChanged().filter { !it }.runningFold(0) { count, _ -> count + 1 }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val viewed = combine(
        views.view(login.account, channelId),
        snapshotFlow { field.text.toString() },
        flow {
            while (true) {
                emit(LocalDate.now())
                // Also after a sleep, or a change of the time zone.
                delay(1.minutes)
            }
        }.distinctUntilChanged(),
        opened,
        ::Viewed,
    )

    /** Only touched while working out the rows, one after another. */
    private val seen = SeenUnread()
    private var seenIn = 0

    private val topics =
        combine(session.state.filterNotNull(), session.store.newest, session.topicPreviews, session.shownTopics(channelId)) {
                realm,
                saved,
                previews,
                shown,
            ->
            val rows = shown.takeUnless { it.isFromHistory && it.topics.isEmpty() }
                ?.let { realm.topicRows(channelId, it.topics, saved.orEmpty(), previews) }
            ListedRows(realm, rows, shown, hasTimes = !saved.isNullOrEmpty())
        }

    // The saved list shows at once, and is fetched again quietly where events may not have kept it current.
    val uiState: StateFlow<ChannelTopicsUiState?> = combine(topics, viewed, refresh) { topics, viewed, refresh ->
        val (realm, rows) = topics
        if (seenIn != viewed.opened || !shown.hasCome) seen.clear()
        seenIn = viewed.opened
        rows?.let(seen::update)
        val error = refresh.error.takeUnless { if (rows == null) refresh.isRunning else refresh.isErrorOver }
        val rest = topics.shown.rest(refresh.status, error.takeUnless { refresh.isRunning })
        ChannelTopicsUiState(
            realm,
            groups = rows?.let { realm.topicGroups(it, viewed.view, viewed.query, seen, viewed.today, topics.hasTimes) },
            hasTopics = !rows.isNullOrEmpty(),
            view = viewed.view,
            query = viewed.query,
            rest = rest,
            isFetching = rest?.isAwaited == true || (refresh.isRunning && (refresh.isAsked || refresh.isLong)),
            error = error,
        )
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // The channel's name and description show from the first frame; the topics are being fetched.
        session.state.value?.let { ChannelTopicsUiState(it, groups = null) },
    )

    /** The list's items on screen. */
    private val visible = MutableStateFlow(0..<PAGE)

    init {
        load()
        // Something events can't fix happened to it, such as a topic's newest message going: again, quietly.
        viewModelScope.launch {
            session.topicList(channelId).map { it?.isStale == true }.distinctUntilChanged().filter { it }.collect { load() }
        }
        // What failed only for want of a connection.
        viewModelScope.launch {
            status.map { it == ConnectionStatus.LIVE }.distinctUntilChanged().drop(1).filter { it }
                .collect { if (list.error is IOException) load() }
        }
        // Topics older than the saved history: fetch their newest messages near what's on screen.
        viewModelScope.launch {
            // Asked again after reconnecting, for what failed before.
            combine(uiState, visible, session.status) { state, visible, status ->
                val rows = state?.groups?.takeIf { status == ConnectionStatus.LIVE }?.items() ?: return@combine emptyMap()
                val near = (visible.first - PAGE / 2).coerceAtLeast(0)..(visible.last + PAGE).coerceAtMost(rows.lastIndex)
                near.mapNotNull { index ->
                    val row = rows[index] ?: return@mapNotNull null
                    val topic = row.conversation as? Conversation.Topic
                    if (row.lastMessage == null && topic != null && row.newestId != null) topic to row.newestId else null
                }.toMap()
            }.distinctUntilChanged().debounce(200).collectLatest { missing ->
                if (missing.isNotEmpty()) {
                    shown.await()
                    try {
                        session.fetchTopicPreviews(missing)
                    } catch (_: IOException) {
                        // The session logs and asks again next time.
                    } catch (_: ZulipException) {
                    }
                }
            }
        }
    }

    fun onVisible(items: IntRange) {
        visible.value = items
    }

    private val _failures = Channel<Exception>(Channel.BUFFERED)

    /** What failed to reach the server, for a snackbar. */
    val failures = _failures.receiveAsFlow()

    fun markAllRead() = tell { session.markAllRead(Narrow.InChannel(channelId)) }

    fun markRead(conversation: Conversation) = session.markConversationRead(conversation)

    /** After a refusal the icon goes back to what it was. */
    fun setVisibility(topic: Conversation.Topic, visibility: TopicVisibility) = tell { session.setTopicVisibility(topic, visibility) }

    private fun tell(request: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                request()
            } catch (e: IOException) {
                _failures.send(e)
            } catch (e: ZulipException) {
                _failures.send(e)
            }
        }
    }

    fun link(topic: Conversation.Topic, newestId: Long?): String =
        topicLink(login.account.realmUrl, channelId, session.state.value?.channel(channelId)?.name, topic.topic, newestId)

    fun changeView(change: (TopicView) -> TopicView) = views.change(login.account, channelId, change)

    fun resetView() {
        field.clearText()
        changeView { TopicView() }
    }

    /** Fetches the list again: quietly, unless you [asked]. */
    fun load(asked: Boolean = false) {
        isAsked = asked
        list.load()
    }
}

/** What's at each place of the list: a heading (null), then its rows. */
private fun List<TopicGroup>.items(): List<ConversationRow?> = flatMap { listOf(null) + it.rows }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTopicsScreen(
    channelId: Int,
    onNavigate: (Screen) -> Unit,
    page: ChannelPage,
    viewModel: ChannelTopicsViewModel =
        hiltViewModel<ChannelTopicsViewModel, ChannelTopicsViewModel.Factory>(key = "topics$channelId") {
            it.create(channelId, isAhead = !page.isShown)
        },
) {
    // The same that the channel's sheet has.
    val actions: ChannelSheetViewModel = hiltViewModel()
    if (page.isShown) SideEffect(viewModel::onShown)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var menuFor by remember { mutableStateOf<ConversationRow?>(null) }
    val sheet = rememberHalfSheetState()
    val place = LocalPlace.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            page.untilShown()
            place?.untilShown()
            // The menu stays open after a choice, and would cover the snackbar.
            launch {
                sheet.hide()
                menuFor = null
            }
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
    val reader = countReader()
    val listState = rememberLazyListState()
    LaunchedEffect(viewModel, listState) {
        snapshotFlow {
            val items = listState.layoutInfo.visibleItemsInfo
            if (items.isEmpty()) 0..0 else items.first().index..items.last().index
        }.collect(viewModel::onVisible)
    }
    LaunchedEffect(viewModel, listState) {
        // Another view shows other topics, from the top.
        snapshotFlow { state?.takeIf { it.groups != null }?.let { it.view to it.query } }.filterNotNull().drop(1)
            .collect { listState.scrollToItem(0) }
    }
    var isViewOpen by rememberSaveable { mutableStateOf(false) }
    val filters = state?.let { viewChanges(it.view, it.query) }.orEmpty().joinToString(", ")
    val onView = remember { { isViewOpen = true } }
    SideEffect {
        page.filters = filters
        page.onView = onView
        page.onMarkAllRead = viewModel::markAllRead
    }
    ChannelTopicsContent(
        channelId, page, state, listState, onNavigate,
        onRetry = { viewModel.load(asked = true) },
        onResetView = viewModel::resetView,
        onMarkRead = reader::read,
        onMenu = { menuFor = it },
        snackbar,
        status,
        onSubscribe = { state?.realm?.channel(channelId)?.let(actions::subscribe) },
    )
    val ui = state ?: return
    if (isViewOpen) TopicViewSheet(ui.view, viewModel) { isViewOpen = false }
    menuFor?.let { row ->
        val topic = row.conversation as Conversation.Topic
        TopicSheet(
            topic,
            ui.realm,
            viewModel.link(topic, row.newestId),
            sheet,
            viewModel::setVisibility,
            onMarkRead = { viewModel.markRead(topic) },
            onNavigate,
            onDismiss = { menuFor = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelTopicsContent(
    channelId: Int,
    page: ChannelPage,
    state: ChannelTopicsUiState?,
    listState: LazyListState,
    onNavigate: (Screen) -> Unit,
    onRetry: () -> Unit,
    onResetView: () -> Unit,
    onMarkRead: (Conversation) -> Unit,
    onMenu: (ConversationRow) -> Unit,
    snackbar: SnackbarHostState,
    status: ConnectionStatus,
    onSubscribe: () -> Unit,
) {
    val shown = shownChannel(channelId, state?.realm, status)
    val canStart = state?.realm?.let { realm ->
        realm.channels[channelId]?.let { !it.isGeneralChatOnly && realm.canPostIn(it) && realm.canCreateTopics(it) }
    } == true
    val hasBanner = !shown.isGone && state?.realm?.let { realm ->
        realm.otherChannels[channelId]?.let { !it.isArchived && realm.canRead(it) }
    } == true
    // How much of it is above the edge that the button and the snackbar keep clear of.
    val bannerHeight = remember { mutableIntStateOf(0) }
    // Folded away while you scroll down, and back as you scroll up or once you're at the top.
    var isUnfolded by rememberSaveable { mutableStateOf(true) }
    val unfold = remember { { isUnfolded = true } }
    val fold = remember { { isUnfolded = false } }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }.collect { if (it) unfold() }
    }
    val buttonWidth = remember { mutableIntStateOf(0) }
    Scaffold(
        Modifier.floatingToolbarVerticalNestedScroll(isUnfolded, unfold, fold),
        snackbarHost = { SnackbarHost(snackbar, Modifier.offset { IntOffset(0, -bannerHeight.intValue) }) },
        floatingActionButton = {
            // It comes once you've subscribed. The new topic grows out of it (a container transform).
            FloatingButtonVisibility(canStart) {
                val spot = rememberMorphSpot("new topic $channelId", fabLook())
                val label = stringResource(R.string.new_topic)
                Box(with(page.button) { Modifier.button() }) {
                    WithComposeMenu(spot, onNavigate, channelId) { modifier ->
                        SmallExtendedFloatingActionButton(
                            text = { Text(label) },
                            // Material leaves the text out for TalkBack.
                            icon = { AppIcon(R.drawable.ic_symbol_edit_square, contentDescription = label) },
                            onClick = { spot.open { onNavigate(Screen.NewTopic(channelId)) } },
                            modifier.onSizeChanged { buttonWidth.intValue = it.width },
                            // Out of the way of the rows' ends, while you're looking for one.
                            expanded = isUnfolded && !isLargeFont(),
                        )
                    }
                }
            }
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val belowList = bars.calculateBottomPadding()
        val hasList = state?.groups != null
        val error = state?.error?.takeIf { hasList && !shown.isGone }
        // A frame later than the rows, which hold what's on screen in place on their own when they change.
        val failure by produceState(error, error) { value = error }
        val failureHeight = remember { intArrayOf(0) }
        Column(Modifier.padding(bars.withoutBottom()).fillMaxSize()) {
            // Above the list rather than in it: the list holds its place by key, so a row put above
            // the first one shown would stay out of view.
            Box(
                Modifier.onSizeChanged {
                    listState.holdBelow(it.height - failureHeight[0])
                    failureHeight[0] = it.height
                },
            ) { failure?.let { RefreshFailed(it, onRetry, isRetrying = state?.isFetching == true) } }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bottom = padding.bottomBehind(bars)
                if (shown.isGone) {
                    EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.channel_gone))
                } else {
                    ChannelTopicsList(
                        page,
                        state,
                        listState,
                        when {
                            hasBanner -> maxOf(ListEnd, noticeRoomOnceShown(status))
                            canStart -> bottom + noticeRoom(hasButton = true)
                            else -> bottom + maxOf(ListEnd, noticeRoomOnceShown(status))
                        },
                        onNavigate,
                        onRetry,
                        onResetView,
                        onMarkRead,
                        onMenu,
                    )
                }
                if (state?.isFetching == true && hasList) {
                    WhileAwake { LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter)) }
                }
                ConnectionNotice(
                    status,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(start = NoticeMargin, bottom = NoticeMargin + if (hasBanner) 0.dp else bottom)
                        .leaveAtEnd {
                            val button = buttonWidth.intValue + (BesideButton - FloatingButtonSize).roundToPx()
                            if (canStart) button else NoticeMargin.roundToPx()
                        },
                )
            }
            BannerPlace(hasBanner, belowList, padding.calculateBottomPadding(), { bannerHeight.intValue = it }, onSubscribe)
        }
    }
}

/**
 * Below the list, whose room the banner takes rather than lie over it, down to the screen's edge. Without one it's as high as [least].
 * [onHeight] gets how much of it is above [bar], the system's.
 */
@Composable
private fun BannerPlace(hasBanner: Boolean, least: Dp, bar: Dp, onHeight: (Int) -> Unit, onSubscribe: () -> Unit) {
    val covered = with(LocalDensity.current) { bar.roundToPx() }
    Box(Modifier.heightIn(min = least)) {
        AnimatedVisibility(
            hasBanner,
            // It leaves over the screen's edge, also once less than [least] of it is left.
            Modifier.align(Alignment.BottomStart).onSizeChanged { onHeight((it.height - covered).coerceAtLeast(0)) },
            enter = expandVertically(SteadyMotion.defaultSpatialSpec(), Alignment.Top),
            exit = shrinkVertically(SteadyMotion.defaultSpatialSpec(), Alignment.Top),
        ) { SubscribeBanner(bar, onSubscribe) }
    }
}

/** Padding whose [room], in pixels, is read only in layout, as it changes with each frame while the button does. */
private fun Modifier.leaveAtEnd(room: Density.() -> Int) = layout { measurable, constraints ->
    val end = room()
    val placeable = measurable.measure(constraints.offset(horizontal = -end))
    layout(placeable.width + end, placeable.height) { placeable.placeRelative(0, 0) }
}

@Composable
private fun ChannelTopicsList(
    page: ChannelPage,
    state: ChannelTopicsUiState?,
    listState: LazyListState,
    bottomPadding: Dp,
    onNavigate: (Screen) -> Unit,
    onRetry: () -> Unit,
    onResetView: () -> Unit,
    onMarkRead: (Conversation) -> Unit,
    onMenu: (ConversationRow) -> Unit,
) {
    val groups = state?.groups
    val error = state?.error
    when {
        state == null || groups == null -> if (error != null) {
            EmptyState(
                R.drawable.ic_symbol_error,
                errorMessage(error),
                action = stringResource(R.string.retry),
                onAction = onRetry,
                bottomPadding = bottomPadding,
            )
        } else {
            LoadingSpinner()
        }

        !state.hasTopics -> EmptyState(
            R.drawable.ic_symbol_topic,
            stringResource(R.string.topics_empty),
            bottomPadding = bottomPadding,
        )

        groups.isEmpty() -> EmptyState(
            R.drawable.ic_symbol_filter_alt,
            stringResource(if (state.rest == null) R.string.topics_no_match else R.string.topics_no_match_yet),
            text = state.rest?.let { stringResource(it.text) },
            action = stringResource(R.string.topics_reset_view),
            onAction = onResetView,
            bottomPadding = bottomPadding,
            isAtTop = true,
        )

        else -> {
            val now by rememberNow()
            val times = rememberTopicTimes(state.realm, now)
            val realm = rememberRealmWithoutChannels(state.realm)
            val check by hiltViewModel<ResolvedCheckViewModel>().place.collectAsStateWithLifecycle()
            // Once the line about the rest was there, its room stays: at the end of the list, the rows would move down into it.
            var restHeight by remember { mutableIntStateOf(0) }
            SteadyColumn(
                Modifier.fillMaxSize(),
                listState,
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding),
                rememberSlices(listState, page.orPlace),
            ) {
                for ((section, rows) in groups) {
                    item(key = section, contentType = "heading") {
                        GroupHeading(stringResource(section.title), animatedRow(), isProminent = section == TopicSection.NEW)
                    }
                    groupItems(
                        rows,
                        key = { it.conversation.key() },
                        contentType = { if (section == TopicSection.NEW) "new" else "read" },
                        modifier = { animatedRow() },
                    ) { row, shapes ->
                        TopicRow(
                            row,
                            section,
                            realm,
                            times,
                            check,
                            shapes,
                            onClick = { onNavigate(row.conversation.toScreen(isFromList = true)) },
                            onMarkRead = { onMarkRead(row.conversation) },
                            onMenu = { onMenu(row) },
                        )
                    }
                }
                if (state.rest != null || restHeight > 0) {
                    item(key = "rest", contentType = "rest") {
                        val asTall = with(LocalDensity.current) { restHeight.toDp() }
                        Box(Modifier.onSizeChanged { restHeight = it.height }.heightIn(min = asTall), Alignment.Center) {
                            state.rest?.let { LoadingMore(it.text) }
                        }
                    }
                }
            }
        }
    }
}

/** Below the last topic where there is no button. */
private val ListEnd = 16.dp

private val TopicSection.title
    get() = when (this) {
        TopicSection.NEW -> R.string.topics_new
        TopicSection.TODAY -> R.string.today
        TopicSection.YESTERDAY -> R.string.yesterday
        TopicSection.LAST_WEEK -> R.string.topics_last_week
        TopicSection.OLDER -> R.string.topics_older
        TopicSection.OTHERS -> R.string.topics_others
    }

/** Keeps the rows where they are as what's above the list gets taller by [change] pixels. At its very top, the list stays there. */
private fun LazyListState.holdBelow(change: Int) {
    if (change == 0 || (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0)) return
    requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset + change)
}
