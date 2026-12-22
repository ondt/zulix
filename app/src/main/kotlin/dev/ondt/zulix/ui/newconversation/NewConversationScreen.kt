package dev.ondt.zulix.ui.newconversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.feed.StatusEmoji
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.home.SectionTitle
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.filledButtonColors
import dev.ondt.zulix.ui.theme.textFieldColors
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class NewConversationViewModel @Inject constructor(sessions: SessionManager, states: HomeStates) : ViewModel() {
    val realm = sessions.requireLogin().session.state

    /** Worked out ahead by [HomeStates.keepWarm], so the picker has them from its first frame. */
    val choices: StateFlow<PickerChoices?> = states.picker(sessions.requireLogin())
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
        people = choices(users.values.filter { it.isActive }, { it.name }, { (if (it.isBot) "1" else "0") + it.name.lowercase() }),
    )
}

@Composable
fun NewConversationScreen(
    channelId: Int?,
    onBack: () -> Unit,
    onStart: (Conversation) -> Unit,
    viewModel: NewConversationViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    realm?.let { NewConversationContent(channelId, it, choices, onBack, onStart) }
}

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
) {
    var channelId by rememberSaveable { mutableStateOf(initialChannelId) }
    val channel = channelId?.let(realm.channels::get)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = if (channel != null) {
                        stringResource(R.string.new_conversation_topic_in, channel.name)
                    } else {
                        stringResource(R.string.new_message)
                    }
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    AppIconButton(
                        R.drawable.ic_arrow_left,
                        stringResource(R.string.back),
                        { if (channelId != null && initialChannelId == null) channelId = null else onBack() },
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = channel?.let { ZulixTheme.colors.recipientBar(it.color) } ?: ZulixTheme.colors.navigation,
                ),
            )
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            if (channel != null) {
                TopicForm(channel, realm, onStart)
            } else {
                RecipientPicker(
                    realm,
                    choices ?: remember(realm.users, realm.channels) { realm.pickerChoices() },
                    { channelId = it.id },
                    onStart,
                )
            }
        }
    }
}

@Composable
private fun TopicForm(channel: Channel, realm: RealmState, onStart: (Conversation) -> Unit) {
    var topic by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val canStart = topic.isNotBlank() || !realm.mandatoryTopics
    fun start() {
        if (canStart) onStart(Conversation.Topic(channel.id, topic.trim()))
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            topic, { if (it.codePointCount(0, it.length) <= realm.maxTopicLength) topic = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.new_conversation_topic)) },
            placeholder = { if (!realm.mandatoryTopics) Text(realm.emptyTopicName, fontStyle = FontStyle.Italic) },
            singleLine = true, colors = textFieldColors(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { start() }),
        )
        Button(::start, enabled = canStart, colors = filledButtonColors()) { Text(stringResource(R.string.new_conversation_start)) }
    }
}

@Composable
private fun RecipientPicker(realm: RealmState, choices: PickerChoices, onPickChannel: (Channel) -> Unit, onStart: (Conversation) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var pickedIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val words = remember(query) { filterWords(query) }
    val channels = remember(choices, words) { choices.channels.filter { it.matches(words) }.map { it.value } }
    val people = remember(choices, words, pickedIds) {
        choices.people.filter { it.value.id !in pickedIds && it.matches(words) }.map { it.value }
    }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = { Text(stringResource(R.string.new_conversation_filter)) },
            leadingIcon = { AppIcon(R.drawable.ic_filter_alt) },
            singleLine = true,
            colors = textFieldColors(),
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
                            AppIcon(R.drawable.ic_close, size = 14.dp, contentDescription = stringResource(R.string.remove_person, name))
                        },
                    )
                }
                TextButton({ onStart(Conversation.Direct.of(pickedIds, realm.selfUserId)) }) {
                    Text(stringResource(R.string.new_conversation_start))
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        // Once you've picked someone, this is a direct message and channels no longer apply.
        if (channels.isNotEmpty() && pickedIds.isEmpty()) {
            item(key = "channels") { SectionTitle(stringResource(R.string.section_channels)) }
            items(channels, key = { "c${it.id}" }) { channel ->
                PickerRow(channel.name, { onPickChannel(channel) }) { ChannelIcon(channel, size = 20.dp) }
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
        if (people.isEmpty() && (channels.isEmpty() || pickedIds.isNotEmpty())) {
            item(key = "none") { Text(stringResource(R.string.no_matches), Modifier.padding(16.dp), color = ZulixTheme.colors.textMuted) }
        }
    }
}

/** What each name must contain to match the filter field's [query]. */
internal fun filterWords(query: String): List<String> = query.folded().split(' ').filter { it.isNotEmpty() }

internal fun Choice<*>.matches(words: List<String>) = words.all { it in folded }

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
