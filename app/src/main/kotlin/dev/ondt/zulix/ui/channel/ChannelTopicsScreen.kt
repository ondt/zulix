package dev.ondt.zulix.ui.channel

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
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
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.ChannelBarTitle
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.RefreshFailed
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.home.ConversationRow
import dev.ondt.zulix.ui.home.TopicSheet
import dev.ondt.zulix.ui.home.key
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.search.SearchHereItem
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes

data class ChannelTopicsUiState(
    val realm: RealmState,
    /** Null while there's nothing to show: no saved list, and no saved messages in the channel. */
    val groups: List<TopicGroup>?,
    /** Whether the channel has topics, though the view may leave out all of them. */
    val hasTopics: Boolean = false,
    val view: TopicView = TopicView(),
    /** The text to find, as [groups] have it. */
    val query: String = "",
    /** Shown as a thin bar: the server's list is on its way where the shown one is incomplete, or you asked again. */
    val isFetching: Boolean = false,
    /** Why the list couldn't be fetched last time. */
    val error: Throwable? = null,
)

/** How fetching the list goes, and whether you asked for that. */
private data class Refresh(val isRunning: Boolean, val isAsked: Boolean, val error: Throwable?)

/** Which topics to show, when it is, and for which time the list was opened. */
private data class Viewed(val view: TopicView, val query: String, val today: LocalDate, val opened: Int)

private const val PAGE = 30

@OptIn(FlowPreview::class)
@HiltViewModel(assistedFactory = ChannelTopicsViewModel.Factory::class)
class ChannelTopicsViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int,
    sessions: SessionManager,
    private val views: TopicViewSettings,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): ChannelTopicsViewModel
    }

    private val login = sessions.requireLogin()
    private val session = login.session

    val status: StateFlow<ConnectionStatus> = session.status

    /** You asked for the list, so it doesn't wait for a connection and shows that it's on its way. */
    private var isAsked by mutableStateOf(false)
    private var isWaiting by mutableStateOf(false)

    /** Only that the server's list is here: the topics themselves are the session's, which keeps them current. */
    private val list = ServerContent(viewModelScope, status) {
        // With topics to show meanwhile, the notice about the connection says that they may be out of date.
        if (!isAsked && status.value != ConnectionStatus.LIVE && session.shownTopics(channelId).first().topics.isNotEmpty()) {
            isWaiting = true
            status.first { it == ConnectionStatus.LIVE }
        }
        isWaiting = false
        session.refreshTopicList(channelId)
    }

    private val refresh = snapshotFlow { Refresh(list.isLoading && !isWaiting, isAsked, list.error) }

    /** The text in the View sheet's field, which isn't kept, as in Recent. */
    val field = TextFieldState()

    /** Counts up when Zulix leaves the screen: nobody looks at the list then, so coming back is opening it again. */
    private val opened = ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }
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
            Triple(realm, rows, shown.isFromHistory)
        }

    // The saved list shows at once, and is fetched again quietly where events may not have kept it current.
    val uiState: StateFlow<ChannelTopicsUiState?> = combine(topics, viewed, refresh) { (realm, rows, isFromHistory), viewed, refresh ->
        if (seenIn != viewed.opened) seen.clear()
        seenIn = viewed.opened
        rows?.let(seen::update)
        ChannelTopicsUiState(
            realm,
            groups = rows?.let { realm.topicGroups(it, viewed.view, viewed.query, seen, viewed.today) },
            hasTopics = !rows.isNullOrEmpty(),
            view = viewed.view,
            query = viewed.query,
            isFetching = refresh.isRunning && (isFromHistory || refresh.isAsked),
            error = refresh.error,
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
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    page: ChannelPage,
    viewModel: ChannelTopicsViewModel =
        hiltViewModel<ChannelTopicsViewModel, ChannelTopicsViewModel.Factory>(key = "topics$channelId") { it.create(channelId) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var menuFor by remember { mutableStateOf<ConversationRow?>(null) }
    val sheet = rememberModalBottomSheetState()
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            page.untilShown()
            // The menu stays open after a choice, and would cover the snackbar.
            launch {
                sheet.hide()
                menuFor = null
            }
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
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
    ChannelTopicsContent(
        channelId, state, listState, onBack, onNavigate, page,
        onRetry = { viewModel.load(asked = true) },
        onView = { isViewOpen = true },
        onResetView = viewModel::resetView,
        onMarkAllRead = viewModel::markAllRead,
        onMarkRead = viewModel::markRead,
        onMenu = { menuFor = it },
        snackbar,
        status,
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
            onDismiss = { menuFor = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelTopicsContent(
    channelId: Int,
    state: ChannelTopicsUiState?,
    listState: LazyListState,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    page: ChannelPage,
    onRetry: () -> Unit,
    onView: () -> Unit,
    onResetView: () -> Unit,
    onMarkAllRead: () -> Unit,
    onMarkRead: (Conversation) -> Unit,
    onMenu: (ConversationRow) -> Unit,
    snackbar: SnackbarHostState,
    status: ConnectionStatus,
) {
    val colors = ZulixTheme.colors
    val shown = shownChannel(channelId, state?.realm, status)
    val channel = shown.channel
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    if (showsInfo && channel != null && state != null) ChannelInfoSheet(channel, state.realm) { showsInfo = false }
    val canPost = state?.realm?.let { realm -> realm.channels[channelId]?.let(realm::canPostIn) } == true
    val isScrolled by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    Scaffold(
        topBar = {
            val container by animateColorAsState(
                if (isScrolled) colors.navigation else colors.background,
                MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "top bar",
            )
            TopAppBar(
                modifier = page.topBar,
                title = {
                    ChannelBarTitle(channel) { withSymbol ->
                        Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (withSymbol) ChannelIcon(channel)
                                Text(
                                    channel?.name.orEmpty(),
                                    Modifier.weight(1f, fill = false),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (channel?.isArchived == true) ArchivedMark(LocalTextStyle.current)
                            }
                            val changes = state?.let { viewChanges(it.view, it.query) }.orEmpty()
                            Text(
                                if (changes.isEmpty()) stringResource(R.string.channel_topics) else changes.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (changes.isEmpty()) colors.textMuted else colors.brandText,
                            )
                        }
                    }
                },
                navigationIcon = {
                    AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp)
                },
                actions = {
                    TopicsMenu(channelId, onView, onMarkAllRead, onNavigate, onShowInfo = { showsInfo = true }.takeIf { channel != null })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = container, scrolledContainerColor = container),
            )
        },
        // Above the button, or above the switch where there's none.
        snackbarHost = { SnackbarHost(snackbar, page.slide.padding(bottom = if (canPost) 0.dp else page.switchTop)) },
        floatingActionButton = {
            // The new topic grows out of it (a container transform).
            if (canPost) {
                val spot = rememberMorphSpot("new topic $channelId", fabLook())
                FloatingActionButton(
                    onClick = { spot.open { onNavigate(Screen.NewConversation(channelId)) } },
                    // The Scaffold leaves the same margin below it as the switch has.
                    page.slide.padding(bottom = page.below(ButtonSize) - FloatingToolbarDefaults.ScreenOffset).morphSpot(spot),
                ) {
                    AppIcon(R.drawable.ic_symbol_edit_square, size = 24.dp, contentDescription = stringResource(R.string.new_topic))
                }
            }
        },
        // The other view shows beside this one during a swipe.
        containerColor = Color.Transparent,
    ) { padding ->
        val bars = padding.behindGestureBar()
        val hasList = state?.groups != null
        val error = state?.error
        Column(page.slide.padding(bars).fillMaxSize()) {
            // Above the list rather than in it: the list holds its place by key, so a row put above
            // the first one shown would stay out of view.
            if (hasList && error != null && !shown.isGone) RefreshFailed(error, onRetry, isRetrying = state.isFetching)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bottom = padding.bottomBehind(bars)
                if (shown.isGone) {
                    EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.channel_gone))
                } else {
                    ChannelTopicsList(
                        state,
                        listState,
                        page,
                        bottom + page.room + noticeRoomOnceShown(status),
                        onNavigate,
                        onRetry,
                        onResetView,
                        onMarkRead,
                        onMenu,
                    )
                }
                if (state?.isFetching == true && hasList) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter), trackColor = ZulixTheme.colors.selected)
                }
                // Above the switch and the button.
                ConnectionNotice(
                    status,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(start = NoticeMargin, end = NoticeMargin, bottom = bottom + page.room),
                )
            }
        }
    }
}

@Composable
private fun ChannelTopicsList(
    state: ChannelTopicsUiState?,
    listState: LazyListState,
    page: ChannelPage,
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

        !state.hasTopics -> EmptyState(R.drawable.ic_symbol_topic, stringResource(R.string.topics_empty))

        groups.isEmpty() -> EmptyState(
            R.drawable.ic_filter_alt,
            stringResource(R.string.topics_no_match),
            action = stringResource(R.string.topics_reset_view),
            onAction = onResetView,
            bottomPadding = bottomPadding,
        )

        else -> {
            val now by produceState(Instant.now()) {
                while (true) {
                    delay(30_000)
                    value = Instant.now()
                }
            }
            val times = rememberTopicTimes(state.realm, now)
            KeepPlace(listState, groups)
            page.WholeAtEnd { !listState.canScrollForward }
            LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding)) {
                for ((section, rows) in groups) {
                    item(key = section, contentType = "heading") {
                        GroupHeading(stringResource(section.title), Modifier.animateItem())
                    }
                    groupItems(
                        rows,
                        key = { it.conversation.key() },
                        contentType = { if (section == TopicSection.NEW) "new" else "read" },
                        modifier = { Modifier.animateItem() },
                    ) { row, shapes ->
                        TopicRow(
                            row,
                            section,
                            state.realm,
                            times,
                            shapes,
                            onClick = { onNavigate(row.conversation.toScreen()) },
                            onMarkRead = { onMarkRead(row.conversation) },
                            onMenu = { onMenu(row) },
                        )
                    }
                }
            }
        }
    }
}

private val TopicSection.title
    get() = when (this) {
        TopicSection.NEW -> R.string.topics_new
        TopicSection.TODAY -> R.string.today
        TopicSection.YESTERDAY -> R.string.yesterday
        TopicSection.LAST_WEEK -> R.string.topics_last_week
        TopicSection.OLDER -> R.string.topics_older
        TopicSection.OTHERS -> R.string.topics_others
    }

/** Of the floating button. */
private val ButtonSize = 56.dp

/** Where a topic is in the list, and what moves it. */
private data class Place(val index: Int, val section: TopicSection, val newestId: Long?)

/**
 * Holds what's on screen in place while topics move. The list itself follows the key of the first row
 * shown, so it would go to the top along with that one when it gets a message; this takes the first one that
 * stayed where it was. Scrolled to the very top, the list stays there instead, so what's new shows.
 */
@Composable
private fun KeepPlace(list: LazyListState, groups: List<TopicGroup>) {
    val places = remember(groups) {
        buildMap<Any, Place> {
            for ((section, rows) in groups) {
                put(section, Place(size, section, null))
                for (row in rows) put(row.conversation.key(), Place(size, section, row.newestId))
            }
        }
    }
    val last = remember { arrayOf(places) }
    val old = last[0]
    if (old === places) return
    last[0] = places
    // As of the last layout, which still has the old rows.
    Snapshot.withoutReadObservation {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) {
            list.requestScrollToItem(0)
            return@withoutReadObservation
        }
        fun stayed(key: Any): Boolean {
            val before = old[key] ?: return false
            val after = places[key] ?: return false
            return before.section == after.section && before.newestId == after.newestId
        }
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.isEmpty() || stayed(visible.first().key)) return@withoutReadObservation
        val anchor = visible.find { stayed(it.key) } ?: return@withoutReadObservation
        list.requestScrollToItem(places.getValue(anchor.key).index, -anchor.offset)
    }
}

/** Like the channel feed's menu, so both views of a channel have the same top bar, but for View. */
@Composable
private fun TopicsMenu(
    channelId: Int,
    onView: () -> Unit,
    onMarkAllRead: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onShowInfo: (() -> Unit)?,
) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true }, iconSize = 24.dp)
        AppMenu(isOpen, { isOpen = false }) {
            val here = Narrow.InChannel(channelId)
            SearchHereItem(here) {
                isOpen = false
                onNavigate(Screen.Search(here))
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recent_view)) },
                leadingIcon = { AppIcon(R.drawable.ic_symbol_tune, tint = ZulixTheme.colors.menuIcon) },
                onClick = {
                    isOpen = false
                    onView()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.mark_all_read)) },
                leadingIcon = { AppIcon(R.drawable.ic_symbol_mark_chat_read, tint = ZulixTheme.colors.menuIcon) },
                onClick = {
                    isOpen = false
                    onMarkAllRead()
                },
            )
            if (onShowInfo != null) {
                ChannelInfoItem {
                    isOpen = false
                    onShowInfo()
                }
            }
        }
    }
}
