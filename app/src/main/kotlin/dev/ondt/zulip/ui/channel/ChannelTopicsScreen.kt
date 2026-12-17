package dev.ondt.zulip.ui.channel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulip.R
import dev.ondt.zulip.core.api.ApiTopic
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.core.model.Message
import dev.ondt.zulip.core.model.Narrow
import dev.ondt.zulip.core.model.TopicVisibility
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.data.SessionManager
import dev.ondt.zulip.ui.Screen
import dev.ondt.zulip.ui.components.AppIcon
import dev.ondt.zulip.ui.components.AppIconButton
import dev.ondt.zulip.ui.components.EmptyState
import dev.ondt.zulip.ui.components.behindGestureBar
import dev.ondt.zulip.ui.components.bottomBehind
import dev.ondt.zulip.ui.components.errorMessage
import dev.ondt.zulip.ui.home.ConversationListItem
import dev.ondt.zulip.ui.home.ConversationRow
import dev.ondt.zulip.ui.home.key
import dev.ondt.zulip.ui.theme.ZulipTheme
import dev.ondt.zulip.ui.toScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

data class ChannelTopicsUiState(
    val realm: RealmState,
    /** Null while loading. */
    val topics: List<ConversationRow>?,
    val error: Throwable? = null,
)

@HiltViewModel(assistedFactory = ChannelTopicsViewModel.Factory::class)
class ChannelTopicsViewModel @AssistedInject constructor(
    @Assisted private val channelId: Int, sessions: SessionManager,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(channelId: Int): ChannelTopicsViewModel
    }

    private val session = sessions.requireLogin().session
    private val fetched = MutableStateFlow<Result<List<ApiTopic>>?>(null)

    val uiState: StateFlow<ChannelTopicsUiState?> =
        combine(session.state.filterNotNull(), session.messages, fetched) { realm, messages, fetched ->
            ChannelTopicsUiState(realm,
                topics = fetched?.getOrNull()?.let { realm.topicRows(channelId, it, messages) },
                error = fetched?.exceptionOrNull())
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init { load() }

    fun load() {
        fetched.value = null
        viewModelScope.launch {
            fetched.value = try {
                Result.success(session.api.topics(channelId))
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: ZulipException) {
                Result.failure(e)
            }
        }
    }
}

/** The server's topic list, brought up to date with live messages. Muted topics go last. */
internal fun RealmState.topicRows(channelId: Int, fetched: List<ApiTopic>, messages: Map<Long, Message>): List<ConversationRow> {
    val newest = LinkedHashMap<Conversation.Topic, Long>()
    for (topic in fetched) newest[Conversation.Topic(channelId, topic.name)] = topic.maxId
    for (message in messages.values) {
        val topic = message.conversation as? Conversation.Topic ?: continue
        if (topic.channelId == channelId && message.id > (newest[topic] ?: 0)) newest[topic] = message.id
    }
    return newest.entries
        .sortedWith(compareBy<Map.Entry<Conversation.Topic, Long>> { visibility(it.key) == TopicVisibility.MUTED }
            .thenByDescending { it.value })
        .map { (topic, newestId) ->
            ConversationRow(topic, unreads.count(topic), unreads.hasMention(topic),
                isMuted = visibility(topic) == TopicVisibility.MUTED,
                isFollowed = visibility(topic) == TopicVisibility.FOLLOWED,
                lastMessage = messages[newestId])
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTopicsScreen(
    channelId: Int, onBack: () -> Unit, onNavigate: (Screen) -> Unit,
    viewModel: ChannelTopicsViewModel = hiltViewModel<ChannelTopicsViewModel, ChannelTopicsViewModel.Factory>(key = "topics$channelId") { it.create(channelId) },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ChannelTopicsContent(channelId, state, onBack, onNavigate, viewModel::load)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTopicsContent(
    channelId: Int, state: ChannelTopicsUiState?, onBack: () -> Unit, onNavigate: (Screen) -> Unit, onRetry: () -> Unit,
) {
    val channel = state?.realm?.channels?.get(channelId)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(channel?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!channel?.description.isNullOrBlank()) {
                            Text(channel.description, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = ZulipTheme.colors.textMuted)
                        }
                    }
                },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                actions = {
                    AppIconButton(R.drawable.ic_all_messages, stringResource(R.string.channel_feed),
                        { onNavigate(Screen.Feed(Narrow.InChannel(channelId))) })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulipTheme.colors.recipientBar(channel?.color.orEmpty())))
        },
        floatingActionButton = {
            if (channel != null) ExtendedFloatingActionButton(
                text = { Text(stringResource(R.string.new_topic)) },
                icon = { AppIcon(R.drawable.ic_edit) },
                onClick = { onNavigate(Screen.NewConversation(channelId)) },
                containerColor = ZulipTheme.colors.sendButton, contentColor = ZulipTheme.colors.unreadBadgeText)
        },
        containerColor = ZulipTheme.colors.background,
    ) { padding ->
        val bars = padding.behindGestureBar()
        Box(Modifier.padding(bars).fillMaxSize(), contentAlignment = Alignment.Center) {
            val topics = state?.topics
            val error = state?.error
            when {
                error != null -> EmptyState(R.drawable.ic_exclamation_circle, errorMessage(error),
                    action = stringResource(R.string.retry), onAction = onRetry)
                topics == null -> CircularProgressIndicator()
                topics.isEmpty() -> EmptyState(R.drawable.ic_topic_list, stringResource(R.string.topics_empty))
                else -> LazyColumn(Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = padding.bottomBehind(bars) + 88.dp)) {
                    itemsIndexed(topics, key = { _, row -> row.conversation.key() }) { index, row ->
                        ConversationListItem(row, state.realm, hasDivider = index < topics.lastIndex, Modifier.animateItem(), showChannel = false) {
                            onNavigate(row.conversation.toScreen())
                        }
                    }
                }
            }
        }
    }
}
