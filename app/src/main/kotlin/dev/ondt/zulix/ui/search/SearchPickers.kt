package dev.ondt.zulix.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.getSelectedDate
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.HasKind
import dev.ondt.zulix.core.model.IsKind
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.feed.CalendarHeight
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.feed.windowHeight
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.newconversation.pickerChoices
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.textFieldColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Ways to narrow a search, without knowing the operators. */
internal enum class NarrowWay { PERSON, CHANNEL, HAS, DATE }

/** Asks for what [way] needs, and gives the terms that say it. */
@Composable
internal fun NarrowPicker(
    way: NarrowWay,
    realm: RealmState,
    viewModel: SearchViewModel,
    onPick: (List<SearchTerm>) -> Unit,
    onDismiss: () -> Unit,
) = when (way) {
    NarrowWay.PERSON -> PickPerson(realm, viewModel, onPick, onDismiss)
    NarrowWay.CHANNEL -> PickChannel(realm, viewModel, onPick, onDismiss)
    NarrowWay.HAS -> PickHas(onPick, onDismiss)
    NarrowWay.DATE -> PickDate({ onPick(listOf(SearchTerm.Date(it))) }, onDismiss)
}

/** A sheet as high as the screen, with a field that filters the list below it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(title: String, hint: String, onDismiss: () -> Unit, content: @Composable (words: List<String>) -> Unit) =
    AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        var query by rememberSaveable { mutableStateOf("") }
        SheetTitle(title)
        OutlinedTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { AppIcon(R.drawable.ic_filter_alt) },
            singleLine = true,
            colors = textFieldColors(),
        )
        content(remember(query) { filterWords(query) })
    }

@Composable
private fun SheetTitle(text: String) = Text(
    text,
    Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleLarge,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun rememberChoices(realm: RealmState, viewModel: SearchViewModel) = viewModel.choices.collectAsStateWithLifecycle().value
    ?: remember(realm.users, realm.channels, realm.mutedUserIds) { realm.pickerChoices() }

/** First who, then what about them. */
@Composable
private fun PickPerson(realm: RealmState, viewModel: SearchViewModel, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    var pickedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val person = pickedId
    if (person == null) {
        val choices = rememberChoices(realm, viewModel)
        FilterSheet(stringResource(R.string.search_person), stringResource(R.string.search_filter_people), onDismiss) { words ->
            val people = remember(choices, words) { choices.people.filter { it.matches(words) }.map { it.value } }
            LazyColumn {
                items(people, key = { it.id }) { user ->
                    PickerRow(user.name, { pickedId = user.id }, realm.statusEmojiOf(user.id)) {
                        Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 28.dp)
                    }
                }
                if (people.isEmpty()) item { NoMatches() }
            }
        }
        return
    }
    val mentions = if (person == realm.selfUserId) SearchTerm.Is(IsKind.MENTIONED) else SearchTerm.Mentions(person)
    ChoiceSheet(
        realm.userName(person),
        listOf(
            Triple(R.string.search_person_sent, R.drawable.ic_symbol_person, SearchTerm.Sender(person)),
            Triple(R.string.search_person_direct, R.drawable.ic_symbol_chat, SearchTerm.Dm(listOf(person))),
            Triple(R.string.search_person_group, R.drawable.ic_symbol_group, SearchTerm.DmIncluding(listOf(person))),
            Triple(R.string.search_person_mentioned, R.drawable.ic_symbol_alternate_email, mentions),
        ),
        onPick,
        onDismiss,
    )
}

/** First the channel, then one of its topics or all of it. */
@Composable
private fun PickChannel(realm: RealmState, viewModel: SearchViewModel, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    var pickedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val channel: Channel? = pickedId?.let(realm::channel)
    if (channel == null) {
        val choices = rememberChoices(realm, viewModel)
        FilterSheet(stringResource(R.string.search_channel_or_topic), stringResource(R.string.search_filter_channels), onDismiss) { words ->
            val channels = remember(choices, words) { choices.channels.filter { it.matches(words) }.map { it.value } }
            LazyColumn {
                items(channels, key = { it.id }) {
                    PickerRow(it.name, { pickedId = it.id }) { ChannelSquare(it, 28.dp, plainSize = 20.dp) }
                }
                if (channels.isEmpty()) item { NoMatches() }
            }
        }
        return
    }
    LaunchedEffect(channel.id) { viewModel.refreshTopics(channel.id) }
    val topics by remember(channel.id) { viewModel.topics(channel.id) }.collectAsStateWithLifecycle(emptyList())
    FilterSheet(channel.name, stringResource(R.string.search_filter_topics), onDismiss) { words ->
        val shown = remember(topics, words) {
            topics.filter { topic -> realm.topicName(topic).folded().let { name -> words.all { it in name } } }
        }
        LazyColumn {
            if (words.isEmpty()) {
                item {
                    PickerRow(stringResource(R.string.search_whole_channel), { onPick(listOf(SearchTerm.InChannel(channel.id))) }) {
                        ChannelSquare(channel, 28.dp, plainSize = 20.dp)
                    }
                }
            }
            items(shown, key = { "t$it" }) { topic ->
                Text(
                    topicNameText(topic, realm),
                    Modifier.fillMaxWidth().clickable { onPick(listOf(SearchTerm.InChannel(channel.id), SearchTerm.Topic(topic))) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp).wrapContentHeight(),
                    fontStyle = Conversation.Topic(channel.id, topic).nameStyle,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NoMatches() = Text(stringResource(R.string.no_matches), Modifier.padding(16.dp), color = ZulixTheme.colors.textMuted)

@Composable
private fun PickHas(onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) = ChoiceSheet(
    stringResource(R.string.search_has_title),
    listOf(
        Triple(R.string.search_has_link, null, SearchTerm.Has(HasKind.LINK)),
        Triple(R.string.search_has_image, null, SearchTerm.Has(HasKind.IMAGE)),
        Triple(R.string.search_has_file, null, SearchTerm.Has(HasKind.ATTACHMENT)),
    ),
    onPick,
    onDismiss,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceSheet(
    title: String,
    choices: List<Triple<Int, Int?, SearchTerm>>,
    onPick: (List<SearchTerm>) -> Unit,
    onDismiss: () -> Unit,
) = AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SheetTitle(title)
        Group { for ((text, icon, term) in choices) GroupRow(stringResource(text), icon = icon, onClick = { onPick(listOf(term)) }) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDate(onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val today = remember { LocalDate.now() }
    val state = rememberDatePickerState(
        initialSelectedDate = today,
        yearRange = FIRST_YEAR..today.year,
        // The calendar doesn't fit on a phone held sideways.
        initialDisplayMode = if (windowHeight() < CalendarHeight) DisplayMode.Input else DisplayMode.Picker,
        selectableDates = remember(today) {
            object : SelectableDates {
                // Midnight in UTC.
                override fun isSelectableDate(utcTimeMillis: Long) =
                    Instant.ofEpochMilli(utcTimeMillis).atOffset(ZoneOffset.UTC).toLocalDate() <= today
                override fun isSelectableYear(year: Int) = year <= today.year
            }
        },
    )
    val day = state.getSelectedDate()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ day?.let(onPick) }, enabled = day != null) { Text(stringResource(R.string.search_date_pick)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state, Modifier.verticalScroll(rememberScrollState())) }
}

/** Zulip began in 2012, but imported messages can be older. */
private const val FIRST_YEAR = 2000
