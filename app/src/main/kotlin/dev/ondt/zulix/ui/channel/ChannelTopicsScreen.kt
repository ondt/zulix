package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.RESOLVED_TOPIC_PREFIX
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.store.ListedTopic
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.RefreshFailed
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.fabLook
import dev.ondt.zulix.ui.home.ConversationRow
import dev.ondt.zulix.ui.home.ListTime
import dev.ondt.zulix.ui.home.MentionMarker
import dev.ondt.zulix.ui.home.VisibilityMark
import dev.ondt.zulix.ui.home.key
import dev.ondt.zulix.ui.home.messagePreview
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.morphSpot
import dev.ondt.zulix.ui.rememberMorphSpot
import dev.ondt.zulix.ui.search.SearchMessagesButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

data class ChannelTopicsUiState(
    val realm: RealmState,
    /** Null while there's nothing to show: no saved list, and no saved messages in the channel. */
    val topics: List<ConversationRow>?,
    /** Shown as a thin bar: the server's list is on its way where the shown one is incomplete, or you asked again. */
    val isFetching: Boolean = false,
    /** Why the list couldn't be fetched last time. */
    val error: Throwable? = null,
)

/** How fetching the list goes, and whether you asked for that. */
private data class Refresh(val isRunning: Boolean, val isAsked: Boolean, val error: Throwable?)

private const val PAGE = 30

@OptIn(FlowPreview::class)
@HiltViewModel(assistedFactory = ChannelTopicsViewModel.Factory::class)
class ChannelTopicsViewModel @AssistedInject constructor(@Assisted private val channelId: Int, sessions: SessionManager) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): ChannelTopicsViewModel
    }

    private val session = sessions.requireLogin().session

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

    // The saved list shows at once, and is fetched again quietly where events may not have kept it current.
    val uiState: StateFlow<ChannelTopicsUiState?> =
        combine(session.state.filterNotNull(), session.store.newest, session.topicPreviews, session.shownTopics(channelId), refresh) {
                realm,
                saved,
                previews,
                shown,
                refresh,
            ->
            ChannelTopicsUiState(
                realm,
                topics = shown.takeUnless { it.isFromHistory && it.topics.isEmpty() }
                    ?.let { realm.topicRows(channelId, it.topics, saved.orEmpty(), previews) },
                isFetching = refresh.isRunning && (shown.isFromHistory || refresh.isAsked),
                error = refresh.error,
            )
        }.flowOn(Dispatchers.Default).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            // The channel's name and description show from the first frame; the topics are being fetched.
            session.state.value?.let { ChannelTopicsUiState(it, topics = null) },
        )

    /** The rows on screen. */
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
                val rows = state?.topics?.takeIf { status == ConnectionStatus.LIVE } ?: return@combine emptyMap()
                val near = (visible.first - PAGE / 2).coerceAtLeast(0)..(visible.last + PAGE).coerceAtMost(rows.lastIndex)
                near.mapNotNull { index ->
                    val row = rows[index]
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

    fun onVisible(rows: IntRange) {
        visible.value = rows
    }

    private val _failures = Channel<Exception>(Channel.BUFFERED)

    /** What failed to reach the server, for a snackbar. */
    val failures = _failures.receiveAsFlow()

    fun markAllRead() {
        viewModelScope.launch {
            try {
                session.markAllRead(Narrow.InChannel(channelId))
            } catch (e: IOException) {
                _failures.send(e)
            } catch (e: ZulipException) {
                _failures.send(e)
            }
        }
    }

    /** Fetches the list again: quietly, unless you [asked]. */
    fun load(asked: Boolean = false) {
        isAsked = asked
        list.load()
    }
}

/**
 * The server's topic list as saved and kept current, brought up to date with what the store
 * has, with each topic's newest message from the store. Where that one can't be read,
 * [previews] has the newest one that can. Muted topics go last.
 */
internal fun RealmState.topicRows(
    channelId: Int,
    fetched: List<ListedTopic>,
    saved: Map<Conversation, Message>,
    previews: Map<Long, Long> = emptyMap(),
): List<ConversationRow> {
    val newest = LinkedHashMap<Conversation.Topic, Long>()
    for (topic in fetched) newest[Conversation.Topic(channelId, topic.name)] = topic.maxId
    fun bump(message: Message) {
        val topic = message.conversation as? Conversation.Topic ?: return
        if (topic.channelId == channelId && message.id > (newest[topic] ?: 0)) newest[topic] = message.id
    }
    saved.values.forEach(::bump)
    return newest.entries
        .sortedWith(
            compareBy<Map.Entry<Conversation.Topic, Long>> { visibility(it.key) == TopicVisibility.MUTED }
                .thenByDescending { it.value },
        )
        .map { (topic, newestId) ->
            // Only a message still in this topic: one moved away since the list was fetched is another's.
            fun known(id: Long) = saved[topic]?.takeIf { it.id >= id }
            ConversationRow(
                topic,
                unreads.count(topic),
                unreads.hasMention(topic),
                isMuted = visibility(topic) == TopicVisibility.MUTED,
                visibility = visibility(topic),
                lastMessage = (known(newestId) ?: previews[newestId]?.let(::known))?.let(::withSender),
                newestId = newestId,
            )
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTopicsScreen(
    channelId: Int,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onShowFeed: () -> Unit,
    viewModel: ChannelTopicsViewModel =
        hiltViewModel<ChannelTopicsViewModel, ChannelTopicsViewModel.Factory>(key = "topics$channelId") { it.create(channelId) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { error ->
            launch { snackbar.showSnackbar(resources.errorMessage(error)) }
        }
    }
    ChannelTopicsContent(
        channelId, state, onBack, onNavigate, onShowFeed, { viewModel.load(asked = true) }, viewModel::onVisible,
        viewModel::markAllRead, snackbar, status,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTopicsContent(
    channelId: Int,
    state: ChannelTopicsUiState?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onShowFeed: () -> Unit,
    onRetry: () -> Unit,
    onVisible: (IntRange) -> Unit = {},
    onMarkAllRead: () -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    status: ConnectionStatus = ConnectionStatus.LIVE,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        snapshotFlow {
            val items = listState.layoutInfo.visibleItemsInfo
            if (items.isEmpty()) 0..0 else items.first().index..items.last().index
        }.collect(onVisible)
    }
    val shown = shownChannel(channelId, state?.realm, status)
    val channel = shown.channel
    var showsInfo by rememberSaveable { mutableStateOf(false) }
    if (showsInfo && channel != null && state != null) ChannelInfoSheet(channel, state.realm) { showsInfo = false }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(channel?.name.orEmpty(), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (channel?.isArchived == true) ArchivedMark(LocalTextStyle.current)
                        }
                        Text(
                            stringResource(R.string.channel_topics),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZulixTheme.colors.textMuted,
                        )
                    }
                },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                actions = {
                    SearchMessagesButton { onNavigate(Screen.Search(Narrow.InChannel(channelId))) }
                    // Switches to the channel's feed in place (ChannelScreen), from the same spot as the
                    // feed's button back: both bars end with search, this, more options.
                    AppIconButton(R.drawable.ic_all_messages, stringResource(R.string.show_channel_feed), onShowFeed)
                    TopicsMenu(onMarkAllRead, onShowInfo = { showsInfo = true }.takeIf { channel != null })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.recipientBar(channel?.color.orEmpty())),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            // The new topic grows out of it (a container transform).
            if (state?.realm?.let { realm -> realm.channels[channelId]?.let(realm::canPostIn) } == true) {
                val spot = rememberMorphSpot("new topic $channelId", fabLook(extended = true))
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.new_topic)) },
                    icon = { AppIcon(R.drawable.ic_edit) },
                    onClick = { spot.open { onNavigate(Screen.NewConversation(channelId)) } },
                    modifier = Modifier.morphSpot(spot),
                )
            }
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        val bars = padding.behindGestureBar()
        val topics = state?.topics
        val error = state?.error
        Column(Modifier.padding(bars).fillMaxSize()) {
            // Above the list rather than in it: the list holds its place by key, so a row put above
            // the first one shown would stay out of view.
            if (topics != null && error != null && !shown.isGone) RefreshFailed(error, onRetry, isRetrying = state.isFetching)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bottom = padding.bottomBehind(bars)
                if (shown.isGone) {
                    EmptyState(R.drawable.ic_exclamation_circle, stringResource(R.string.channel_gone))
                } else {
                    ChannelTopicsList(state, listState, bottom + ButtonRoom + noticeRoomOnceShown(status), onNavigate, onRetry)
                }
                if (state?.isFetching == true && topics != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
                // Above the button, which is too wide to have it beside.
                ConnectionNotice(
                    status,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(start = NoticeMargin, end = NoticeMargin, bottom = bottom + ButtonRoom),
                )
            }
        }
    }
}

@Composable
private fun ChannelTopicsList(
    state: ChannelTopicsUiState?,
    listState: LazyListState,
    bottomPadding: Dp,
    onNavigate: (Screen) -> Unit,
    onRetry: () -> Unit,
) {
    val topics = state?.topics
    val error = state?.error
    when {
        state == null || topics == null -> if (error != null) {
            EmptyState(
                R.drawable.ic_exclamation_circle,
                errorMessage(error),
                action = stringResource(R.string.retry),
                onAction = onRetry,
                bottomPadding = bottomPadding,
            )
        } else {
            LoadingSpinner()
        }

        topics.isEmpty() -> EmptyState(R.drawable.ic_topic_list, stringResource(R.string.topics_empty))

        else -> {
            KeepTopInView(listState, topics.first().conversation.key())
            LazyColumn(
                Modifier.fillMaxSize(),
                listState,
                contentPadding = PaddingValues(bottom = bottomPadding),
            ) {
                items(topics, key = { it.conversation.key() }) { row ->
                    TopicRow(row, state.realm, Modifier.animateItem()) {
                        onNavigate(row.conversation.toScreen())
                    }
                }
            }
        }
    }
}

/**
 * A topic is what several people talk about, so its name leads and the last sender's picture is
 * small, by the message. Topics older than the saved history show only the name until their newest
 * message is fetched, with its line kept free.
 */
@Composable
private fun TopicRow(row: ConversationRow, realm: RealmState, modifier: Modifier, onClick: () -> Unit) {
    val colors = ZulixTheme.colors
    val topic = row.conversation as Conversation.Topic
    val rowAlpha = if (row.isMuted) 0.6f else 1f
    Column(modifier.background(colors.row).clickable(onClick = onClick)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).alpha(rowAlpha),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row {
                val style = MaterialTheme.typography.bodyLarge
                TopicName(topic, realm, style, isUnread = row.unread > 0, Modifier.weight(1f).padding(end = 8.dp))
                // On the name's first line.
                Row(
                    Modifier.heightIn(min = with(LocalDensity.current) { style.lineHeight.toDp() }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (row.hasMention) MentionMarker()
                    VisibilityMark(row.visibility, rowAlpha)
                    val badge = realm.channels[topic.channelId]?.let { colors.inboxBadge(it.color) } ?: colors.listBadge
                    UnreadCount(row.unread, if (row.isMuted) colors.mutedBadge else badge)
                }
            }
            Row(Modifier.heightIn(min = PictureSize), verticalAlignment = Alignment.CenterVertically) {
                val message = row.lastMessage
                if (message != null) Avatar(message.senderAvatarUrl?.let { absoluteUrl(it) }, PictureSize, Modifier.padding(end = 8.dp))
                InlineText(
                    message?.let { messagePreview(it, realm) }.orEmpty(),
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium.copy(color = colors.textMuted),
                )
                row.lastMessageAt?.let { ListTime(it, realm) }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.divider)
    }
}

/** A resolved topic's check is Zulix's icon instead of the character its name starts with. */
@Composable
private fun TopicName(topic: Conversation.Topic, realm: RealmState, style: TextStyle, isUnread: Boolean, modifier: Modifier) {
    val spokenCheck = RESOLVED_TOPIC_PREFIX.trim()
    Text(
        buildAnnotatedString {
            if (topic.isResolved) {
                appendInlineContent(CHECK, spokenCheck)
                append(realm.topicName(topic.topic.removePrefix(RESOLVED_TOPIC_PREFIX)))
            } else {
                append(realm.topicName(topic.topic))
            }
        },
        modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = style,
        fontStyle = topic.nameStyle,
        fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
        inlineContent = if (topic.isResolved) ResolvedCheck else emptyMap(),
    )
}

private const val CHECK = "check"

/** 14sp wide with a 6sp gap, so that it grows with the name. */
private val ResolvedCheck = mapOf(
    CHECK to InlineTextContent(Placeholder(20.sp, 14.sp, PlaceholderVerticalAlign.TextCenter)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            AppIcon(R.drawable.ic_check, size = with(LocalDensity.current) { 14.sp.toDp() }, tint = ZulixTheme.colors.textMuted)
        }
    },
)

/** The last sender's, as big as the pictures in Recent. */
private val PictureSize = 20.dp

/** The floating button with its margins. */
private val ButtonRoom = 88.dp

/**
 * Scrolled to the very top, the list stays there when another topic comes first, such as when the
 * server's list replaces the saved history's. Elsewhere it holds its place by key.
 */
@Composable
private fun KeepTopInView(list: LazyListState, firstKey: Any) {
    val shownFirst = remember { arrayOf(firstKey) }
    if (shownFirst[0] != firstKey) {
        shownFirst[0] = firstKey
        // As of the last layout, which still has the old first row.
        val wasAtTop = Snapshot.withoutReadObservation { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 }
        if (wasAtTop) list.requestScrollToItem(0)
    }
}

/** Like the channel feed's menu, so both views of a channel have the same top bar. */
@Composable
private fun TopicsMenu(onMarkAllRead: () -> Unit, onShowInfo: (() -> Unit)?) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_more_vertical, stringResource(R.string.more_options), { isOpen = true })
        DropdownMenu(isOpen, { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.mark_all_read)) },
                leadingIcon = { AppIcon(R.drawable.ic_mark_as_read, tint = ZulixTheme.colors.menuIcon) },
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
