package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.store.ListedTopic
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.RestOfTopics
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ConnectionNotice
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.FieldTopBar
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.NoticeMargin
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.markReadAction
import dev.ondt.zulix.ui.components.noticeRoomOnceShown
import dev.ondt.zulix.ui.components.pickFrom
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.takesEnter
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.compose.marked
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

// Topics by their name in every channel you're in, as the web app's left sidebar finds them with "Search all topics"
// (topic_list.ts). It finds names, never messages: those are for the search.

/** From how many characters on, as the web app's TOPIC_SEARCH_HINT_MIN_LENGTH. Fewer would list nearly everything. */
internal const val TOPIC_SEARCH_MIN = 2

/** What's found for the [query], and what's still missing. */
class FoundTopics(val query: String, val topics: List<Conversation.Topic>, val rest: RestOfTopics?)

@HiltViewModel(assistedFactory = AllTopicsViewModel.Factory::class)
class AllTopicsViewModel @AssistedInject constructor(@Assisted screen: Screen.AllTopics, shown: ShownLogin) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.AllTopics): AllTopicsViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val status: StateFlow<ConnectionStatus> = session.status

    val filter = ListFilter().apply {
        field.setTextAndPlaceCursorAtEnd(screen.text)
        isEditing = true
    }

    /**
     * Null until the saved lists are read. The topics known by then come first, the best match and then the newest at the top.
     * Those that the server adds for the same text come below them, so that nothing moves that you may be about to tap. It's
     * asked only while something is typed here and the screen shows.
     */
    val found: StateFlow<FoundTopics?> = channelFlow {
        val rest = MutableStateFlow<RestOfTopics?>(RestOfTopics.LOADING)
        val query = snapshotFlow { filter.text }
        launch { query.map { it.length >= TOPIC_SEARCH_MIN }.distinctUntilChanged().collectLatest { if (it) fetch(rest) } }
        var last = FoundTopics("", emptyList(), null)
        val index = TopicIndex()
        combine(session.allTopics().conflate().map(index::of), query, rest, ::Triple).conflate().collect { (all, text, missing) ->
            last = last.next(all, text, missing)
            send(last)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun fetch(rest: MutableStateFlow<RestOfTopics?>) {
        status.collectLatest { status ->
            rest.value = when (status) {
                ConnectionStatus.RECONNECTING -> RestOfTopics.RECONNECTING

                ConnectionStatus.WAITING_FOR_NETWORK -> RestOfTopics.OFFLINE

                else -> {
                    rest.value = RestOfTopics.LOADING
                    try {
                        session.refreshAllTopicLists()
                        null
                    } catch (_: IOException) {
                        RestOfTopics.FAILED
                    } catch (_: ZulipException) {
                        RestOfTopics.FAILED
                    }
                }
            }
        }
    }
}

/** The names to search in, worked out again only for channels whose list is another one. */
private class TopicIndex {
    private class Entry(val topics: List<ListedTopic>, val choices: List<Choice<Pair<Conversation.Topic, Long>>>)

    private val entries = HashMap<Int, Entry>()

    /** The newest first. */
    fun of(all: Map<Int, List<ListedTopic>>): List<Choice<Pair<Conversation.Topic, Long>>> {
        entries.keys.retainAll(all.keys)
        for ((channelId, topics) in all) {
            if (entries[channelId]?.topics === topics) continue
            entries[channelId] =
                Entry(topics, topics.map { Choice(Conversation.Topic(channelId, it.name) to it.maxId, it.name.folded()) })
        }
        return entries.values.flatMap { it.choices }.sortedByDescending { it.value.second }
    }
}

private fun FoundTopics.next(all: List<Choice<Pair<Conversation.Topic, Long>>>, text: String, rest: RestOfTopics?): FoundTopics {
    if (text.length < TOPIC_SEARCH_MIN) return FoundTopics(text, emptyList(), null)
    val words = filterWords(text)
    val matching = all.filter { it.matches(words) }.matching(words).map { it.value.first }
    if (text != query) return FoundTopics(text, matching, rest)
    val still = matching.toHashSet()
    val shown = topics.filter { it in still }
    return FoundTopics(text, shown + (matching - shown.toHashSet()), rest)
}

@Composable
fun AllTopicsScreen(
    screen: Screen.AllTopics,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: AllTopicsViewModel = hiltViewModel<AllTopicsViewModel, AllTopicsViewModel.Factory> { it.create(screen) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val status by viewModel.status.collectAsStateWithLifecycle()
    val found by viewModel.found.collectAsStateWithLifecycle()
    val query = found?.query.orEmpty()
    val topics = found?.topics.orEmpty()
    val focusManager = LocalFocusManager.current
    val open = { topic: Conversation.Topic ->
        focusManager.clearFocus()
        onNavigate(topic.toScreen(isFromList = true))
    }
    val reader = countReader()
    val mark = rememberEnterMark(query)
    val list = rememberLazyListState()
    ShowMarked(mark, list)
    // The list is built again only for what it's given, not for a state it reads.
    val shown = found
    val marked = topics.getOrNull(mark.index)
    Scaffold(
        topBar = {
            val focus = remember { FocusRequester() }
            // Opened with something typed, the keyboard would only cover what that finds.
            LaunchedEffect(focus) { if (viewModel.filter.text.isEmpty()) focus.requestFocus() }
            FieldTopBar {
                PillField(
                    viewModel.filter.field,
                    stringResource(R.string.topics_search),
                    stringResource(R.string.recent_clear_filter),
                    isActive = true,
                    Modifier.weight(1f).focusRequester(focus).takesEnter(topics, mark, open),
                    onKeyboardAction = { if (!mark.pickFrom(topics, open)) focusManager.clearFocus() },
                ) { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) }
            }
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val bottom = padding.bottomBehind(bars)
        Box(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize()) {
            FilteredColumn(
                query,
                viewModel.filter,
                Modifier.fillMaxSize().imePadding(),
                list,
                PaddingValues(top = 4.dp, bottom = bottom + noticeRoomOnceShown(status)),
            ) {
                if (shown == null) return@FilteredColumn
                groupItems(topics, key = { it.key() }, contentType = { "topic" }, modifier = { animatedRow() }) { topic, shapes ->
                    TopicRow(topic, realm, query, shapes, takesEnter = topic == marked, { reader.read(topic) }) { open(topic) }
                }
                when {
                    query.length < TOPIC_SEARCH_MIN -> emptyItem(isAtTop = true) {
                        EmptyMessage(
                            R.drawable.ic_symbol_topic,
                            stringResource(R.string.topics_search),
                            text = stringResource(R.string.topics_search_text),
                        )
                    }

                    shown.rest != null -> item(key = "rest", contentType = "rest") {
                        GroupNote(stringResource(shown.rest.text), animatedRow().padding(top = 8.dp))
                    }

                    topics.isEmpty() -> emptyItem(isAtTop = true) { NoMatches() }
                }
            }
            ConnectionNotice(
                status,
                Modifier.align(Alignment.BottomCenter).padding(start = NoticeMargin, end = NoticeMargin, bottom = bottom + NoticeMargin),
            )
        }
    }
}

/** As in the suggestions after #: the channel's icon in a column of its own, then "channel > topic" on one line. */
@Composable
private fun TopicRow(
    topic: Conversation.Topic,
    realm: RealmState,
    query: String,
    shapes: ListItemShapes,
    takesEnter: Boolean,
    onMarkRead: () -> Unit,
    onOpen: () -> Unit,
) = MutedRow(realm.isMuted(topic)) {
    val channel = realm.channel(topic.channelId)
    val unread = realm.unreads.count(topic)
    val hold = rememberHold(HasSheet.Talk(topic))
    GroupRow(
        Modifier.markReadAction(onMarkRead.takeIf { unread > 0 }),
        onClick = onOpen,
        hold = hold,
        shapes = shapes,
        takesEnter = takesEnter,
        lead = { Box(Modifier.size(24.dp), Alignment.Center) { ChannelIcon(channel, size = 20.dp) } },
        end = if (unread == 0) {
            null
        } else {
            {
                MentionAndCount(realm.unreads.hasMention(topic)) {
                    UnreadCount(unread, isMuted = it, onMarkRead = onMarkRead) { hold?.onHold?.invoke() }
                }
            }
        },
    ) {
        val name = topicNameText(topic.topic, realm)
        PathText(
            channel,
            if (topic.topic.isEmpty()) name else name.marked(query),
            maxLines = 1,
            endStyle = topic.nameStyle,
            // Leaves room for the topic.
            maxChannelWidth = 130.dp,
            hasSymbol = false,
            state = shownVisibility(topic, realm),
        )
    }
}
