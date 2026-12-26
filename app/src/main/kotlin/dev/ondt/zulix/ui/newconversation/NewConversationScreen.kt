package dev.ondt.zulix.ui.newconversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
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
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.directCandidates
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.core.session.topicToSend
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.TopicCheckOutput
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberTopicLimit
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.compose.rank
import dev.ondt.zulix.ui.feed.StatusEmoji
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

@HiltViewModel
class NewConversationViewModel @Inject constructor(shown: ShownLogin, states: HomeStates) : ViewModel() {
    private val login = shown.get()
    val realm = login.session.state

    /** Worked out ahead by [HomeStates.keepWarm], so the picker has them from its first frame. */
    val choices: StateFlow<PickerChoices?> = states.picker(login)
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
            users.values.filter { it.isActive && !it.isInaccessible && it.id !in mutedUserIds },
            { it.name },
            { (if (it.isBot) "1" else "0") + it.name.lowercase() },
        ),
    )
}

@Composable
fun NewConversationScreen(
    /** Only people are offered, no channels. */
    isDirect: Boolean,
    onBack: () -> Unit,
    onStart: (Conversation) -> Unit,
    onPickChannel: (Int) -> Unit,
    viewModel: NewConversationViewModel = hiltViewModel(),
) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    realm?.let { NewConversationContent(it, choices, onBack, onStart, onPickChannel, isDirect) }
}

/** Pick people to message them, or a channel for a topic in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConversationContent(
    realm: RealmState,
    /** Null until worked out, and then they're worked out here. */
    choices: PickerChoices?,
    onBack: () -> Unit,
    onStart: (Conversation) -> Unit,
    onPickChannel: (Int) -> Unit,
    isDirect: Boolean = false,
) {
    var pickedIds by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    Scaffold(
        topBar = {
            PageTopBar(stringResource(if (isDirect) R.string.new_direct_message else R.string.new_message), onBack) {
                // In the bar, so that it keeps its place and the keyboard never covers it. A channel is picked with a tap.
                if (pickedIds.isNotEmpty()) {
                    TextAction(
                        stringResource(R.string.new_conversation_start),
                        { onStart(Conversation.Direct.of(pickedIds, realm.selfUserId)) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            RecipientPicker(
                realm,
                pickedIds,
                { pickedIds = it },
                choices ?: remember(realm.users, realm.channels, realm.mutedUserIds) { realm.pickerChoices() },
                { onPickChannel(it.id) },
                isDirect,
            )
        }
    }
}

@Composable
private fun RecipientPicker(
    realm: RealmState,
    pickedIds: List<Int>,
    onPick: (List<Int>) -> Unit,
    choices: PickerChoices,
    onPickChannel: (Channel) -> Unit,
    isDirect: Boolean,
) {
    val field = rememberTextFieldState()
    val query = field.text.toString()
    val focus = remember { FocusRequester() }
    val place = LocalPlace.current
    LaunchedEffect(Unit) {
        place?.untilShown()
        focus.requestFocus()
    }

    val words = remember(query) { filterWords(query) }
    val open = remember(choices, realm.channels, realm.userGroups) { choices.channels.filter { realm.canPostIn(it.value) } }
    val channels = remember(open, words) { open.matching(words) }
    val mayWriteTo = remember(realm.users, realm.userGroups, realm.messageRules, pickedIds) { realm.directCandidates(pickedIds) }
    val people = remember(choices, words, pickedIds, mayWriteTo) {
        choices.people.matching(words).filter { it.value.id !in pickedIds && mayWriteTo?.invoke(it.value.id) != false }
    }

    fun pick(user: User) {
        onPick(pickedIds + user.id)
        field.clearText()
    }

    // Once you've picked someone, this is a direct message to them.
    val shownChannels = if (pickedIds.isEmpty() && !isDirect) channels else emptyList()

    // The best match is at the top, whichever of the two it's in.
    fun List<Choice<*>>.bestFit() = firstOrNull()?.let { fit(it.folded, words) } ?: Int.MAX_VALUE
    val isPeopleFirst = words.isNotEmpty() && people.bestFit() < shownChannels.bestFit()
    val sections = if (isPeopleFirst) listOf(people, shownChannels) else listOf(shownChannels, people)
    val found = sections.flatten().map { it.value }
    val mark = rememberEnterMark(query)
    val marked = found.getOrNull(mark.index)
    val list = rememberFilteredListState(query)
    ShowMarked(mark, list, before = if (sections[0].isNotEmpty() && mark.index >= sections[0].size) 2 else 1)

    Column(Modifier.padding(horizontal = GroupMargin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PickField(
            field,
            stringResource(if (isDirect) R.string.search_filter_people else R.string.new_conversation_filter),
            found,
            mark,
            {
                if (it is Channel) {
                    onPickChannel(it)
                } else if (it is User) {
                    pick(it)
                }
            },
            Modifier.focusRequester(focus),
        )
        if (pickedIds.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pickedIds.forEach { id ->
                    val name = realm.userName(id)
                    val remove = stringResource(R.string.remove_person, name)
                    // As the web app's input_pill.hbs, with the status emoji after the name.
                    InputChip(
                        selected = true,
                        onClick = { onPick(pickedIds - id) },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name)
                                realm.statusEmojiOf(id)?.let { StatusEmojiView(it) }
                            }
                        },
                        shapes = InputChipDefaults.shapes(),
                        // Not "selected" by a tap, but gone.
                        modifier = Modifier.opensHeld(HasSheet.Person(id)).semantics { onClick(remove, null) },
                        trailingIcon = { AppIcon(R.drawable.ic_symbol_close, size = InputChipDefaults.IconSize) },
                    )
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().sliced(rememberSlices(list)), list) {
        fun showChannels() {
            if (shownChannels.isEmpty()) return
            item(key = "channels") { GroupHeading(stringResource(R.string.section_channels)) }
            groupItems(shownChannels, key = { "c${it.value.id}" }) { choice, shapes ->
                val channel = choice.value
                PickerRow(
                    channel.name,
                    { onPickChannel(channel) },
                    HasSheet.InChannel(channel.id),
                    shapes,
                    takesEnter = channel === marked,
                    state = channel.shownVisibility,
                ) {
                    // In line with the people's pictures.
                    Box(Modifier.size(28.dp), Alignment.Center) { ChannelIcon(channel, size = 20.dp) }
                }
            }
        }
        if (!isPeopleFirst) showChannels()
        if (people.isNotEmpty()) {
            item(key = "people") { GroupHeading(stringResource(R.string.new_conversation_people)) }
            groupItems(people, key = { "u${it.value.id}" }) { choice, shapes ->
                val user = choice.value
                PickerRow(user.name, { pick(user) }, user.sheet(), shapes, realm.statusEmojiOf(user.id), takesEnter = user === marked) {
                    Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 28.dp)
                }
            }
        }
        if (isPeopleFirst) showChannels()
        if (found.isEmpty()) {
            item(key = "none") { NoMatches() }
        }
    }
}

/** What each name must contain to match the filter field's [query]. */
internal fun filterWords(query: String): List<String> = query.folded().split(' ').filter { it.isNotEmpty() }

internal fun Choice<*>.matches(words: List<String>) = words.all { it in folded }

/** How well a name that has all of [words] fits them: the one typed in full is before one that starts so, and lower is better. */
internal fun fit(folded: String, words: List<String>): Int {
    val typed = words.joinToString(" ")
    return if (folded == typed) -1 else rank(folded, typed) ?: WITHIN
}

/** That it's only somewhere in a word. */
private const val WITHIN = 2

/** Those with all of [words] in their name, the best first, and otherwise in the order they were. */
internal fun <T> List<Choice<T>>.matching(words: List<String>): List<Choice<T>> =
    if (words.isEmpty()) this else filter { it.matches(words) }.sortedBy { fit(it.folded, words) }

@Composable
internal fun PickerRow(
    name: String,
    onClick: () -> Unit,
    held: HasSheet,
    shapes: ListItemShapes,
    status: StatusEmoji? = null,
    takesEnter: Boolean = false,
    /** Of a channel. */
    state: TopicVisibility? = null,
    icon: @Composable () -> Unit,
) = GroupRow(onClick = onClick, hold = rememberHold(held), shapes = shapes, takesEnter = takesEnter, lead = icon) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NameWithState(AnnotatedString(name), state, Modifier.weight(1f, fill = false))
        // As in the web app's typeahead_list_item.hbs.
        if (status != null) StatusEmojiView(status)
    }
}
