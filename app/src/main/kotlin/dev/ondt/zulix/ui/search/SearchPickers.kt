package dev.ondt.zulix.ui.search

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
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
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.SearchTerm
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PillField
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.feed.CalendarHeight
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.feed.windowHeight
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.recentTime
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.newconversation.pickerChoices
import dev.ondt.zulix.ui.use24HourTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Ways to narrow a search, without knowing the operators. */
internal enum class NarrowWay {
    PERSON,
    CHANNEL,
    HAS,
    DATE,
    MORE,
    ;

    companion object {
        /** Those that make sense in [scope]: a conversation is in one place, and a direct one has its people. */
        fun within(scope: Narrow?): List<NarrowWay> = entries.filter {
            when (it) {
                PERSON -> (scope as? Narrow.InConversation)?.conversation !is Conversation.Direct
                CHANNEL -> scope == null
                else -> true
            }
        }
    }
}

/** Asks for what [way] needs, and gives the terms that say it. */
@Composable
internal fun NarrowPicker(
    way: NarrowWay,
    scope: Narrow?,
    realm: RealmState,
    viewModel: SearchViewModel,
    onPick: (List<SearchTerm>) -> Unit,
    onDismiss: () -> Unit,
) = when (way) {
    NarrowWay.PERSON -> PickPerson(isScoped = scope != null, realm, viewModel, onPick, onDismiss)
    NarrowWay.CHANNEL -> PickChannel(realm, viewModel, onPick, onDismiss)
    NarrowWay.HAS -> PickHas(onPick, onDismiss)
    NarrowWay.DATE -> PickDate({ onPick(listOf(SearchTerm.Date(it))) }, onDismiss)
    NarrowWay.MORE -> PickMore(isOneConversation = scope is Narrow.InConversation, onPick, onDismiss)
}

/** A sheet as high as the screen. Material's back closes the whole of it, except where [onBack] goes a step back instead. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(onDismiss: () -> Unit, onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BackHandler(onBack != null) { onBack?.invoke() }
        content()
    }

@Composable
private fun SheetTitle(text: String, onBack: (() -> Unit)? = null, picture: (@Composable () -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = if (onBack == null) 24.dp else 4.dp, end = 24.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onBack != null) AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack, iconSize = 24.dp)
    if (picture != null) Box(Modifier.padding(start = if (onBack == null) 0.dp else 4.dp, end = 12.dp)) { picture() }
    Text(
        text,
        Modifier.weight(1f).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Filters the list below it. */
@Composable
private fun FilterField(state: TextFieldState, hint: String) {
    var isFocused by remember { mutableStateOf(false) }
    PillField(
        state,
        hint,
        stringResource(R.string.recent_clear_filter),
        isActive = isFocused || state.text.isNotEmpty(),
        Modifier.fillMaxWidth().padding(horizontal = GroupMargin).padding(bottom = 8.dp).onFocusChanged { isFocused = it.isFocused },
    ) { AppIcon(R.drawable.ic_filter_alt, size = 24.dp) }
}

@Composable
private fun rememberWords(state: TextFieldState): List<String> {
    val text = state.text.toString()
    return remember(text) { filterWords(text) }
}

@Composable
private fun rememberChoices(realm: RealmState, viewModel: SearchViewModel) = viewModel.choices.collectAsStateWithLifecycle().value
    ?: remember(realm.users, realm.channels, realm.mutedUserIds) { realm.pickerChoices() }

/** Those you'd likely want on top, then all of them, or only those that match what's typed. */
@Composable
private fun <T> ChoiceList(
    recent: List<T>,
    all: List<Choice<T>>,
    words: List<String>,
    @StringRes allHeading: Int,
    key: (T) -> Int,
    row: @Composable (T, ListItemShapes) -> Unit,
) {
    val shown = remember(all, words) { all.filter { it.matches(words) }.map { it.value } }
    LazyColumn(contentPadding = PaddingValues(top = 4.dp)) {
        if (words.isEmpty() && recent.isNotEmpty()) {
            item { GroupHeading(stringResource(R.string.search_picker_recent)) }
            groupItems(recent, key = { "recent" + key(it) }, row = row)
            item { GroupHeading(stringResource(allHeading)) }
        }
        groupItems(shown, key = { key(it) }, row = row)
        if (shown.isEmpty()) item { NoMatches() }
    }
}

/** First who, then what about them. */
@Composable
private fun PickPerson(
    /** The search is in one place already, where there are no direct messages. */
    isScoped: Boolean,
    realm: RealmState,
    viewModel: SearchViewModel,
    onPick: (List<SearchTerm>) -> Unit,
    onDismiss: () -> Unit,
) {
    var pickedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val query = rememberTextFieldState()
    val person = pickedId
    val back = { pickedId = null }
    PickerSheet(onDismiss, back.takeIf { person != null }) {
        if (person == null) {
            SheetTitle(stringResource(R.string.search_person))
            FilterField(query, stringResource(R.string.search_filter_people))
            val recent = remember { viewModel.recentPeople(realm) }
            ChoiceList(
                recent,
                rememberChoices(realm, viewModel).people,
                rememberWords(query),
                R.string.search_picker_everyone,
                key = { it.id },
            ) { user, shapes ->
                GroupRow(
                    onClick = { pickedId = user.id },
                    shapes = shapes,
                    lead = { Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 28.dp) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(user.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        realm.statusEmojiOf(user.id)?.let { StatusEmojiView(it) }
                    }
                }
            }
            return@PickerSheet
        }
        val isSelf = person == realm.selfUserId
        SheetTitle(realm.userName(person), back) { Avatar(realm.users[person]?.avatarUrl?.let { absoluteUrl(it) }, 32.dp) }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Choices(
                listOfNotNull(
                    PickerChoice(
                        if (isSelf) R.string.search_self_sent else R.string.search_person_sent,
                        R.drawable.ic_symbol_person,
                        SearchTerm.Sender(person),
                    ),
                    PickerChoice(
                        if (isSelf) R.string.search_self_direct else R.string.search_person_direct,
                        R.drawable.ic_symbol_chat,
                        SearchTerm.Dm(listOf(person)),
                    ).takeIf { !isScoped },
                    PickerChoice(R.string.search_person_group, R.drawable.ic_symbol_group, SearchTerm.DmIncluding(listOf(person)))
                        .takeIf { !isScoped && !isSelf },
                    PickerChoice(
                        if (isSelf) R.string.search_self_mentioned else R.string.search_person_mentioned,
                        R.drawable.ic_symbol_alternate_email,
                        if (isSelf) SearchTerm.Is(IsKind.MENTIONED) else SearchTerm.Mentions(person),
                    ),
                ),
                onPick,
            )
        }
    }
}

/** A tap on a channel takes all of it, and the arrow beside it opens its topics. */
@Composable
private fun PickChannel(realm: RealmState, viewModel: SearchViewModel, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val query = rememberTextFieldState()
    val channel = openedId?.let(realm::channel)
    val back = { openedId = null }
    PickerSheet(onDismiss, back.takeIf { channel != null }) {
        if (channel != null) {
            Topics(channel, realm, viewModel, back) { onPick(listOf(SearchTerm.InChannel(channel.id), SearchTerm.Topic(it))) }
            return@PickerSheet
        }
        SheetTitle(stringResource(R.string.search_channel))
        FilterField(query, stringResource(R.string.search_filter_channels))
        val recent = remember { viewModel.recentChannels(realm) }
        ChoiceList(
            recent,
            rememberChoices(realm, viewModel).channels,
            rememberWords(query),
            R.string.search_picker_channels,
            key = { it.id },
        ) { choice, shapes ->
            GroupRow(
                onClick = { onPick(listOf(SearchTerm.InChannel(choice.id))) },
                shapes = shapes,
                lead = { ChannelSquare(choice, 28.dp, plainSize = 22.dp) },
                buttons = {
                    VerticalDivider(
                        Modifier.align(Alignment.CenterVertically).height(28.dp),
                        color = MaterialTheme.colorScheme.outline,
                    )
                    AppIconButton(
                        R.drawable.ic_chevron_right,
                        stringResource(R.string.search_topics_in, choice.name),
                        { openedId = choice.id },
                    )
                },
            ) { Text(choice.name, Modifier.padding(vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun Topics(channel: Channel, realm: RealmState, viewModel: SearchViewModel, onBack: () -> Unit, onPick: (String) -> Unit) {
    val query = rememberTextFieldState()
    LaunchedEffect(channel.id) { viewModel.refreshTopics(channel.id) }
    val topics by remember(channel.id) { viewModel.topics(channel.id) }.collectAsStateWithLifecycle(emptyList())
    val words = rememberWords(query)
    val shown = remember(topics, words) {
        topics.filter { topic -> realm.topicName(topic.name).folded().let { name -> words.all { it in name } } }
    }
    val now = remember { Instant.now() }
    val use24Hour = use24HourTime(realm.settings)
    SheetTitle(channel.name, onBack) { ChannelSquare(channel, 32.dp, plainSize = 24.dp) }
    FilterField(query, stringResource(R.string.search_filter_topics))
    LazyColumn(contentPadding = PaddingValues(top = 4.dp)) {
        groupItems(shown, key = { it.name }) { topic, shapes ->
            GroupRow(
                onClick = { onPick(topic.name) },
                shapes = shapes,
                end = topic.lastAt?.let { { Text(recentTime(it, now, use24Hour), style = MaterialTheme.typography.bodySmall) } },
            ) {
                Text(
                    topicNameText(topic.name, realm),
                    fontStyle = Conversation.Topic(channel.id, topic.name).nameStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (shown.isEmpty() && words.isNotEmpty()) item { NoMatches() }
    }
}

@Composable
private fun NoMatches() = GroupNote(stringResource(R.string.no_matches))

private class PickerChoice(@param:StringRes val name: Int, @param:DrawableRes val icon: Int, val term: SearchTerm)

@Composable
private fun Choices(choices: List<PickerChoice>, onPick: (List<SearchTerm>) -> Unit) = Group {
    for (choice in choices) GroupRow(stringResource(choice.name), icon = choice.icon, onClick = { onPick(listOf(choice.term)) })
}

@Composable
private fun ChoiceSheet(@StringRes title: Int, choices: List<PickerChoice>, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) =
    PickerSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SheetTitle(stringResource(title))
            Choices(choices, onPick)
        }
    }

@Composable
private fun PickHas(onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) = ChoiceSheet(
    R.string.search_has,
    listOf(
        PickerChoice(R.string.search_has_link, HasKind.LINK.icon, SearchTerm.Has(HasKind.LINK)),
        PickerChoice(R.string.search_has_image, HasKind.IMAGE.icon, SearchTerm.Has(HasKind.IMAGE)),
        PickerChoice(R.string.search_has_file, HasKind.ATTACHMENT.icon, SearchTerm.Has(HasKind.ATTACHMENT)),
        PickerChoice(R.string.search_has_reaction, HasKind.REACTION.icon, SearchTerm.Has(HasKind.REACTION)),
    ),
    onPick,
    onDismiss,
)

@Composable
private fun PickMore(isOneConversation: Boolean, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    fun choice(@StringRes name: Int, kind: IsKind, isNegated: Boolean = false) =
        PickerChoice(name, kind.icon(isNegated), SearchTerm.Is(kind, isNegated))
    val ofMessages = listOf(
        choice(R.string.search_is_unread, IsKind.UNREAD),
        choice(R.string.search_is_starred, IsKind.STARRED),
        choice(R.string.search_is_mentioned, IsKind.MENTIONED),
    )
    val ofTopics = listOf(
        choice(R.string.search_is_followed, IsKind.FOLLOWED),
        choice(R.string.search_is_resolved, IsKind.RESOLVED),
        choice(R.string.search_is_unresolved, IsKind.RESOLVED, isNegated = true),
    )
    ChoiceSheet(R.string.search_more_title, if (isOneConversation) ofMessages else ofMessages + ofTopics, onPick, onDismiss)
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
    ) {
        DatePicker(
            state,
            Modifier.verticalScroll(rememberScrollState()),
            title = {
                Text(stringResource(R.string.search_date_title), Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp))
            },
        )
    }
}

/** Zulip began in 2012, but imported messages can be older. */
private const val FIRST_YEAR = 2000
