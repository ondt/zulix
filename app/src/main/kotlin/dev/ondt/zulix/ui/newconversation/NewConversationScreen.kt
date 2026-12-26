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
import androidx.compose.ui.res.pluralStringResource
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
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canPostIn
import dev.ondt.zulix.core.session.canWriteIn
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
import dev.ondt.zulix.ui.content.LocalContentEnvironment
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
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@HiltViewModel
class NewConversationViewModel @Inject constructor(shown: ShownLogin, states: HomeStates, layouts: NewMessageLayouts) : ViewModel() {
    private val login = shown.get()
    val realm = login.session.state
    val layout = layouts.chosen.value

    /**
     * Everyone and every channel, in the parts and the order that the [layout] has. Worked out ahead by [HomeStates.keepWarm], so
     * the picker has them from its first frame. The order stays as it was on opening, whatever arrives in the meantime.
     */
    val recipients: StateFlow<List<List<Choice<Any>>>?> = when (layout) {
        NewMessageLayout.ONE_LIST -> {
            val opened = states.recipients(login).value
            flow {
                val lastUse = opened?.lastUse ?: lastUseNow()
                emitAll(states.picker(login).filterNotNull().map { listOf(it.byLastUse(lastUse).list) })
            }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), opened?.let { listOf(it.list) })
        }

        NewMessageLayout.SECTIONS -> {
            val choices = states.picker(login)
            fun PickerChoices.sections() = listOf(channels, people)
            choices.filterNotNull().map { it.sections() }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), choices.value?.sections())
        }
    }

    private suspend fun lastUseNow(): LastUse {
        val state = realm.filterNotNull().first()
        val store = login.session.store
        // Nobody waits longer for the saved messages: without them everyone is there all the same, only less well sorted.
        val newest = withTimeoutOrNull(SAVED_WAIT) { store.newest.filterNotNull().first() }
        return state.lastUse(newest.orEmpty(), store.senders.value)
    }
}

private val SAVED_WAIT = 300.milliseconds

/** A channel or person the picker lists, with the name the filter field matches. */
class Choice<out T>(val value: T, val folded: String)

/** Everyone and every channel the pickers list, by name. */
class PickerChoices(val channels: List<Choice<Channel>>, val people: List<Choice<User>>) {
    /** Both as one list, for those you haven't used yet: channels as the web app suggests them (typeahead_helper.ts compare_by_activity). */
    val unused: List<Choice<Any>> =
        channels.sortedWith(compareBy({ !it.value.isPinned }, { !it.value.isRecentlyActive }, { it.value.isMuted })) + people
}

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

/** A user group whose members a direct message can go to, with its [name] as shown. [added] are those not chosen yet. */
internal data class GroupToAdd(val group: UserGroup, val name: String, val added: List<Int>)

/**
 * The groups found by [words] whose active members can be added to those [picked], without you. As in the web app
 * (composebox_typeahead.ts filter_groups_for_dm), only small ones, and only those with nobody you may not see.
 */
internal fun RealmState.groupsToAdd(words: List<String>, picked: Collection<Int>, nameOf: (UserGroup) -> String): List<GroupToAdd> {
    if (words.isEmpty()) return emptyList()
    val found = userGroups.values.filter { !it.isDeactivated && !it.isSystemGroup }.map { Choice(it, nameOf(it).folded()) }
    return found.sortedBy { it.folded }.matching(words).mapNotNull { choice ->
        val everyone = allMembers(userGroups, choice.value)
        if (everyone.any { id -> users[id]?.isInaccessible != false }) return@mapNotNull null
        val members = everyone.filter { users[it]?.isActive == true }
        val added = members - picked.toSet() - selfUserId
        if (members.size > MAX_GROUP || added.isEmpty()) return@mapNotNull null
        // One of them you may write to is enough, as when picking them one by one.
        if (!canWriteIn(Conversation.Direct.of(picked + added, selfUserId))) return@mapNotNull null
        GroupToAdd(choice.value, nameOf(choice.value), added)
    }
}

/** As in the web app. */
private const val MAX_GROUP = 20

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
    val recipients by viewModel.recipients.collectAsStateWithLifecycle()
    realm?.let { NewConversationContent(it, viewModel.layout, recipients, onBack, onStart, onPickChannel, isDirect) }
}

/** Pick people to message them, or a channel for a topic in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConversationContent(
    realm: RealmState,
    layout: NewMessageLayout,
    /** The parts of the [layout]. Null until worked out. */
    recipients: List<List<Choice<Any>>>?,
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
                layout,
                recipients,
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
    layout: NewMessageLayout,
    recipients: List<List<Choice<Any>>>?,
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
    // Once you've picked someone, this is a direct message to them.
    val hasChannels = pickedIds.isEmpty() && !isDirect
    val offered = remember(recipients, realm.channels, realm.userGroups, hasChannels) {
        recipients.orEmpty().map { part ->
            part.filter { choice -> (choice.value as? Channel)?.let { hasChannels && realm.canPostIn(it) } ?: true }
        }
    }
    val mayWriteTo = remember(realm.users, realm.userGroups, realm.messageRules, pickedIds) { realm.directCandidates(pickedIds) }

    val directory = LocalContentEnvironment.current.directory
    val groups = remember(realm.userGroups, realm.users, realm.messageRules, words, pickedIds) {
        realm.groupsToAdd(words, pickedIds, directory::groupName).map { Choice(it, it.name.folded()) }
    }

    fun pick(ids: List<Int>) {
        onPick(pickedIds + ids)
        field.clearText()
    }

    val hasTitles = layout == NewMessageLayout.SECTIONS
    val sections = remember(offered, groups, hasTitles, words, pickedIds, mayWriteTo) {
        fun mayAdd(value: Any) = value !is User || (value.id !in pickedIds && mayWriteTo?.invoke(value.id) != false)
        val parts = if (hasTitles) offered + listOf(groups) else listOf(offered.flatten() + groups)
        // The best match is at the top, whichever of them it's in. Those that match as well stay in their order.
        parts.map { part -> part.matching(words).filter { mayAdd(it.value) } }.filter { it.isNotEmpty() }
            .sortedBy { if (words.isEmpty()) 0 else fit(it.first().folded, words) }
            .map { part -> part.map { it.value } }
    }
    val found = remember(sections) { sections.flatten() }
    val mark = rememberEnterMark(query)
    val marked = found.getOrNull(mark.index)
    val list = rememberFilteredListState(query)
    // The titles above it.
    val ends = sections.runningFold(0) { end, section -> end + section.size }.drop(1)
    ShowMarked(mark, list, before = if (hasTitles) 1 + ends.dropLast(1).count { it <= mark.index } else 0)

    Column(Modifier.padding(horizontal = GroupMargin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PickField(
            field,
            stringResource(if (isDirect) R.string.search_filter_people else R.string.new_conversation_filter),
            found,
            mark,
            {
                when (it) {
                    is Channel -> onPickChannel(it)
                    is User -> pick(listOf(it.id))
                    is GroupToAdd -> pick(it.added)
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
        for (section in sections) {
            if (hasTitles) {
                val title = when (section.first()) {
                    is Channel -> R.string.section_channels
                    is User -> R.string.new_conversation_people
                    else -> R.string.new_conversation_groups
                }
                item(key = title) { GroupHeading(stringResource(title)) }
            }
            groupItems(section, key = ::pickerKey, contentType = { it::class }) { row, shapes ->
                val takesEnter = row === marked
                when (row) {
                    is Channel -> PickerRow(
                        row.name,
                        { onPickChannel(row) },
                        HasSheet.InChannel(row.id),
                        shapes,
                        takesEnter = takesEnter,
                        state = row.shownVisibility,
                    ) {
                        // In line with the people's pictures.
                        Box(Modifier.size(28.dp), Alignment.Center) { ChannelIcon(row, size = 20.dp) }
                    }

                    is User -> PickerRow(
                        row.name,
                        { pick(listOf(row.id)) },
                        row.sheet(),
                        shapes,
                        realm.statusEmojiOf(row.id),
                        takesEnter,
                        isBot = row.isBot,
                    ) { Avatar(row.avatarUrl?.let { absoluteUrl(it) }, 28.dp) }

                    is GroupToAdd -> GroupRow(
                        onClick = { pick(row.added) },
                        hold = rememberHold(HasSheet.Group(row.group.id)),
                        shapes = shapes,
                        takesEnter = takesEnter,
                        lead = { Box(Modifier.size(28.dp), Alignment.Center) { AppIcon(R.drawable.ic_symbol_group) } },
                        below = { Text(pluralStringResource(R.plurals.send_to_adds, row.added.size, row.added.size)) },
                    ) { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
        if (found.isEmpty() && recipients != null) {
            item(key = "none") { NoMatches() }
        }
    }
}

private fun pickerKey(row: Any): String = when (row) {
    is Channel -> "c${row.id}"
    is User -> "u${row.id}"
    is GroupToAdd -> "g${row.group.id}"
    else -> "$row"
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
    if (words.isEmpty()) this else filter { it.matches(words) }.groupBy { fit(it.folded, words) }.toSortedMap().values.flatten()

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
    isBot: Boolean = false,
    icon: @Composable () -> Unit,
) = GroupRow(onClick = onClick, hold = rememberHold(held), shapes = shapes, takesEnter = takesEnter, lead = icon) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NameWithState(AnnotatedString(name), state, Modifier.weight(1f, fill = false))
        // As in the web app's typeahead_list_item.hbs.
        if (status != null) StatusEmojiView(status)
        if (isBot) {
            AppIcon(
                R.drawable.ic_bot,
                Modifier.padding(start = 6.dp),
                16.dp,
                ZulixTheme.colors.botIcon,
                stringResource(R.string.bot),
            )
        }
    }
}
