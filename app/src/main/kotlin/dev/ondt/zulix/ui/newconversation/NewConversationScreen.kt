package dev.ondt.zulix.ui.newconversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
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
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.PendingQuote
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TopicCheckTransformation
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.feed.StatusEmoji
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.home.DirectAvatar
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.RecentBase
import dev.ondt.zulix.ui.home.SectionTitle
import dev.ondt.zulix.ui.home.conversationNameText
import dev.ondt.zulix.ui.home.nameStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

@HiltViewModel(assistedFactory = NewConversationViewModel.Factory::class)
class NewConversationViewModel @AssistedInject constructor(
    @Assisted screen: Screen.NewConversation,
    sessions: SessionManager,
    states: HomeStates,
    private val drafts: DraftStore,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.NewConversation): NewConversationViewModel
    }

    private val login = sessions.requireLogin()
    private val session = login.session
    val realm = session.state

    /** Worked out ahead by [HomeStates.keepWarm], so the picker has them from its first frame. */
    val choices: StateFlow<PickerChoices?> = states.picker(login)

    private val forward = screen.forward

    /**
     * For forwarding: where you may want it, newest first, without the conversation it's from. Null
     * until worked out. As it was when the screen opened, so nothing moves from under your finger.
     */
    val recent: StateFlow<List<Choice<Conversation>>?> = flow {
        emit(if (forward == null) emptyList() else states.recentBase(login).filterNotNull().first().choices(except = forward.conversation))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The Markdown of the message to forward, fetched while you choose where. */
    private var source: String? = null

    init {
        if (forward != null) {
            viewModelScope.launch { source = ignoringFailure { session.api.messageSource(forward.id) } }
        }
    }

    /** For forwarding: the channel's topics, newest first. */
    fun topics(channelId: Int): Flow<List<Choice<String>>> = combine(
        session.shownTopics(channelId),
        realm.filterNotNull().map { it.emptyTopicName }.distinctUntilChanged(),
    ) { shown, emptyName -> shown.topics.map { Choice(it.name, it.name.ifEmpty { emptyName }.folded()) } }
        .flowOn(Dispatchers.Default)

    suspend fun refreshTopics(channelId: Int) {
        ignoringFailure { session.refreshTopicList(channelId, learn = false) }
    }

    /** The conversation chosen writes the forwarded message, and says so if it can't be fetched. */
    fun onStart(conversation: Conversation) {
        if (forward != null) drafts.quoteLater(conversation, PendingQuote(forward, isForward = true, source))
    }

    private suspend fun <T> ignoringFailure(request: suspend () -> T): T? = try {
        request()
    } catch (_: IOException) {
        null
    } catch (_: ZulipException) {
        null
    }
}

/** The conversations to forward to, with the channel's and the topic's name or the people's to match. */
private fun RecentBase.choices(except: Conversation): List<Choice<Conversation>> = conversations.mapNotNull { recent ->
    val conversation = recent.conversation
    val name = when (conversation) {
        is Conversation.Topic -> {
            val channel = realm.channels[conversation.channelId]?.takeIf(realm::canPostIn) ?: return@mapNotNull null
            "${channel.name} ${realm.topicName(conversation.topic)}"
        }

        is Conversation.Direct -> realm.directName(conversation)
    }
    if (conversation == except) null else Choice(conversation, name.folded())
}

/** A channel or person the picker lists, with the name the filter field matches. */
class Choice<T>(val value: T, val folded: String)

/** Everyone and every channel the recipient picker lists, in its order. */
class PickerChoices(val channels: List<Choice<Channel>>, val people: List<Choice<User>>)

/** Folding thousands of names and sorting them takes a while, so screens get these from [HomeStates.picker]. */
fun RealmState.pickerChoices(): PickerChoices {
    fun <T> choices(values: Collection<T>, name: (T) -> String, sortKey: (T) -> String) =
        values.map { Choice(it, name(it).folded()) to sortKey(it) }.sortedBy { it.second }.map { it.first }
    return PickerChoices(
        channels = choices(channels.values.filter { !it.isArchived }, { it.name }, { it.name.lowercase() }),
        people = choices(
            users.values.filter { it.isActive && it.id !in mutedUserIds },
            { it.name },
            { (if (it.isBot) "1" else "0") + it.name.lowercase() },
        ),
    )
}

@Composable
fun NewConversationScreen(
    screen: Screen.NewConversation,
    onBack: () -> Unit,
    onStart: (Conversation) -> Unit,
    viewModel: NewConversationViewModel =
        hiltViewModel<NewConversationViewModel, NewConversationViewModel.Factory> { it.create(screen) },
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val start = { conversation: Conversation ->
        viewModel.onStart(conversation)
        onStart(conversation)
    }
    // Recent conversations come first, and would push down what's there already.
    if (screen.forward != null && recent == null) return
    val forwarding = remember(screen, recent, viewModel) {
        screen.forward?.let { Forwarding(it.conversation, recent.orEmpty(), viewModel::topics, viewModel::refreshTopics) }
    }
    realm?.let { NewConversationContent(screen.channelId, it, choices, onBack, start, forwarding) }
}

/** What choosing where to forward a message offers besides people and channels: where it's likely to go. */
class Forwarding(
    val from: Conversation,
    val recent: List<Choice<Conversation>>,
    val topics: (channelId: Int) -> Flow<List<Choice<String>>>,
    val refreshTopics: suspend (channelId: Int) -> Unit,
)

/** Pick people to message them, or a channel and then name a topic. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConversationContent(
    initialChannelId: Int?,
    realm: RealmState,
    /** Null until worked out, and then they're worked out here. */
    choices: PickerChoices?,
    onBack: () -> Unit,
    onStart: (Conversation) -> Unit,
    /** Null for a new conversation. */
    forwarding: Forwarding? = null,
) {
    var channelId by rememberSaveable { mutableStateOf(initialChannelId) }
    // Back to choosing if it's archived meanwhile, as in the web app.
    val channel = channelId?.let(realm.channels::get)?.takeIf { !it.isArchived }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = when {
                        channel == null -> stringResource(if (forwarding == null) R.string.new_message else R.string.forward_title)
                        forwarding == null -> stringResource(R.string.new_conversation_topic_in, channel.name)
                        else -> stringResource(R.string.forward_to, channel.name)
                    }
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    AppIconButton(
                        R.drawable.ic_symbol_arrow_back,
                        stringResource(R.string.back),
                        { if (channelId != null && initialChannelId == null) channelId = null else onBack() },
                    )
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            if (channel != null) {
                TopicForm(channel, realm, onStart, forwarding)
            } else {
                RecipientPicker(
                    realm,
                    choices ?: remember(realm.users, realm.channels, realm.mutedUserIds) { realm.pickerChoices() },
                    {
                        if (forwarding != null && it.isGeneralChatOnly && realm.canPostIn(it)) {
                            onStart(Conversation.Topic(it.id, ""))
                        } else {
                            channelId = it.id
                        }
                    },
                    onStart,
                    forwarding,
                )
            }
        }
    }
}

@Composable
private fun TopicForm(channel: Channel, realm: RealmState, onStart: (Conversation) -> Unit, forwarding: Forwarding?) {
    // As in the web app, a forwarded message starts with the topic it's from. Selected, so typing replaces it.
    val suggested = (forwarding?.from as? Conversation.Topic)?.topic.orEmpty()
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(suggested, TextRange(0, suggested.length)))
    }
    val topic = field.text
    val canPost = realm.canPostIn(channel)
    val canStart = canPost && (topic.isNotBlank() || !realm.mandatoryTopics)
    fun start() {
        if (canStart) onStart(Conversation.Topic(channel.id, topic.trim()))
    }
    // Until you type, all of them.
    val topics = forwarding?.let { topicChoices(channel, it, if (topic == suggested) "" else topic) }.orEmpty().takeIf { canPost }.orEmpty()
    // The field scrolls too: beside the keyboard in landscape there's no room for both.
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "form") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    field, { if (it.text.codePointCount(0, it.text.length) <= realm.maxTopicLength) field = it },
                    Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(stringResource(R.string.new_conversation_topic)) },
                    placeholder = { if (!realm.mandatoryTopics) Text(realm.emptyTopicName, fontStyle = FontStyle.Italic) },
                    singleLine = true, visualTransformation = TopicCheckTransformation,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { start() }),
                )
                if (!canPost) {
                    Text(
                        stringResource(R.string.cannot_post),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                MainButton(
                    stringResource(if (forwarding == null) R.string.new_conversation_start else R.string.forward_continue),
                    ::start,
                    enabled = canStart,
                )
            }
        }
        if (topics.isNotEmpty()) item(key = "topics") { SectionTitle(stringResource(R.string.forward_topics)) }
        items(topics, key = { "t$it" }) { name ->
            val conversation = Conversation.Topic(channel.id, name)
            Text(
                topicNameText(name, realm),
                Modifier.fillMaxWidth().clickable { onStart(conversation) }
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp).wrapContentHeight(),
                fontStyle = conversation.nameStyle,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The names of the channel's topics that match [query], to forward to with a tap. */
@Composable
private fun topicChoices(channel: Channel, forwarding: Forwarding, query: String): List<String> {
    LaunchedEffect(channel.id) { forwarding.refreshTopics(channel.id) }
    val topics by remember(channel.id) { forwarding.topics(channel.id) }.collectAsStateWithLifecycle(emptyList())
    val words = remember(query) { filterWords(query) }
    return remember(topics, words) { topics.filter { it.matches(words) }.map { it.value } }
}

@Composable
private fun RecipientPicker(
    realm: RealmState,
    choices: PickerChoices,
    onPickChannel: (Channel) -> Unit,
    onStart: (Conversation) -> Unit,
    forwarding: Forwarding?,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var pickedIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val words = remember(query) { filterWords(query) }
    val recent = remember(forwarding, words) {
        forwarding?.recent.orEmpty().asSequence().filter { it.matches(words) }.take(MAX_RECENT).map { it.value }.toList()
    }
    val channels = remember(choices, words) { choices.channels.filter { it.matches(words) }.map { it.value } }
    val people = remember(choices, words, pickedIds) {
        choices.people.filter { it.value.id !in pickedIds && it.matches(words) }.map { it.value }
    }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = {
                Text(
                    stringResource(if (forwarding == null) R.string.new_conversation_filter else R.string.forward_filter),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { AppIcon(R.drawable.ic_symbol_filter_alt) },
            singleLine = true,
        )
        if (pickedIds.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                pickedIds.forEach { id ->
                    val name = realm.userName(id)
                    // As the web app's input_pill.hbs, with the status emoji after the name.
                    InputChip(
                        selected = true,
                        onClick = { pickedIds = pickedIds - id },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name)
                                realm.statusEmojiOf(id)?.let { StatusEmojiView(it) }
                            }
                        },
                        trailingIcon = {
                            AppIcon(
                                R.drawable.ic_symbol_close,
                                size = InputChipDefaults.IconSize,
                                contentDescription = stringResource(R.string.remove_person, name),
                            )
                        },
                        colors = InputChipDefaults.inputChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                            selectedTrailingIconColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }
                TextAction(
                    stringResource(if (forwarding == null) R.string.new_conversation_start else R.string.forward_continue),
                    { onStart(Conversation.Direct.of(pickedIds, realm.selfUserId)) },
                )
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        // Once you've picked someone, this is a direct message to them, and the others no longer apply.
        if (recent.isNotEmpty() && pickedIds.isEmpty()) {
            item(key = "recent") { SectionTitle(stringResource(R.string.forward_recent)) }
            items(recent, key = { "r$it" }) { RecentRow(it, realm) { onStart(it) } }
        }
        if (channels.isNotEmpty() && pickedIds.isEmpty()) {
            item(key = "channels") { SectionTitle(stringResource(R.string.section_channels)) }
            items(channels, key = { "c${it.id}" }) { channel ->
                PickerRow(channel.name, { onPickChannel(channel) }) { ChannelSquare(channel, 28.dp, plainSize = 20.dp) }
            }
        }
        if (people.isNotEmpty()) {
            item(key = "people") { SectionTitle(stringResource(R.string.new_conversation_people)) }
            items(people, key = { "u${it.id}" }) { user ->
                PickerRow(user.name, {
                    pickedIds = pickedIds + user.id
                    query = ""
                }, realm.statusEmojiOf(user.id)) {
                    Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 28.dp)
                }
            }
        }
        if (people.isEmpty() && ((channels.isEmpty() && recent.isEmpty()) || pickedIds.isNotEmpty())) {
            item(key = "none") {
                Text(stringResource(R.string.no_matches), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Enough for where you usually write, with the channels still in sight. */
private const val MAX_RECENT = 5

/** What each name must contain to match the filter field's [query]. */
internal fun filterWords(query: String): List<String> = query.folded().split(' ').filter { it.isNotEmpty() }

internal fun Choice<*>.matches(words: List<String>) = words.all { it in folded }

@Composable
private fun RecentRow(conversation: Conversation, realm: RealmState, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val channel = (conversation as? Conversation.Topic)?.let { realm.channel(it.channelId) }
    Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
        when (conversation) {
            is Conversation.Topic -> ChannelSquare(channel, 28.dp, plainSize = 20.dp)
            is Conversation.Direct -> DirectAvatar(conversation, realm, 28)
        }
    }
    Column {
        Text(
            conversationNameText(conversation, realm),
            fontStyle = conversation.nameStyle,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (conversation is Conversation.Topic) {
            Text(
                channel?.name.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun PickerRow(name: String, onClick: () -> Unit, status: StatusEmoji? = null, icon: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    icon()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // As in the web app's typeahead_list_item.hbs.
        if (status != null) CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge) { StatusEmojiView(status) }
    }
}
