package dev.ondt.zulix.ui.search

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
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
import dev.ondt.zulix.ui.channel.ChannelTitle
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppDatePicker
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.BotMark
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.FirstDay
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NameWithState
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.growingLater
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.feed.LoadingMore
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.recentTime
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.newconversation.pickerChoices
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.use24HourTime
import java.time.Instant
import java.time.LocalDate

/** Ways to narrow a search, without knowing the operators. */
internal enum class NarrowWay {
    PERSON,
    CHANNEL,
    HAS,
    DATE,
    MORE,
}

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
    NarrowWay.MORE -> PickMore(onPick, onDismiss)
}

/** A sheet as high as the screen, or a step of one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(
    title: String,
    onDismiss: () -> Unit,
    picture: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
    SheetTitle(AnnotatedString(title), maxLines = 2, start = picture)
    content()
}

private val FieldPlace = Modifier.padding(horizontal = GroupMargin).padding(bottom = 8.dp)

@Composable
private fun rememberWords(state: TextFieldState): List<String> {
    val text = state.text.toString()
    return remember(text) { filterWords(text) }
}

@Composable
private fun rememberChoices(realm: RealmState, viewModel: SearchViewModel) = viewModel.choices.collectAsStateWithLifecycle().value
    ?: remember(realm.users, realm.channels, realm.mutedUserIds) { realm.pickerChoices() }

/** Those you'd likely want on top, then all of them, or only those that match what's typed in the field with the [hint]. */
@Composable
private fun <T> ChoiceList(
    query: TextFieldState,
    @StringRes hint: Int,
    recent: List<T>,
    all: List<Choice<T>>,
    @StringRes allHeading: Int,
    key: (T) -> Int,
    onPick: (T) -> Unit,
    row: @Composable (T, ListItemShapes, takesEnter: Boolean) -> Unit,
) {
    val typed = query.text.toString()
    val words = rememberWords(query)
    val shown = remember(all, words) { all.matching(words).map { it.value } }
    val mark = rememberEnterMark(typed)
    val list = rememberFilteredListState(typed)
    ShowMarked(mark, list)
    PickField(query, stringResource(hint), shown, mark, onPick, FieldPlace)
    LazyColumn(state = list, contentPadding = PaddingValues(top = 4.dp)) {
        if (words.isEmpty() && recent.isNotEmpty()) {
            item { GroupHeading(stringResource(R.string.search_picker_recent)) }
            groupItems(recent, key = { "recent" + key(it) }) { item, shapes -> row(item, shapes, false) }
            item { GroupHeading(stringResource(allHeading)) }
        }
        groupItems(shown, key = { key(it) }) { item, shapes -> row(item, shapes, item === shown.getOrNull(mark.index)) }
        if (shown.isEmpty()) item { NoMatches() }
    }
}

/** First who, then what about them. */
@Composable
private fun PickPerson(realm: RealmState, viewModel: SearchViewModel, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    var pickedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val query = rememberTextFieldState()
    PickerSheet(stringResource(R.string.search_person), onDismiss) {
        val recent = remember { viewModel.recentPeople(realm) }
        ChoiceList(
            query,
            R.string.search_filter_people,
            recent,
            rememberChoices(realm, viewModel).people,
            R.string.search_picker_everyone,
            key = { it.id },
            onPick = { pickedId = it.id },
        ) { user, shapes, takesEnter ->
            GroupRow(
                onClick = { pickedId = user.id },
                hold = rememberHold(user.sheet()),
                shapes = shapes,
                takesEnter = takesEnter,
                lead = { Avatar(user.avatarUrl?.let { absoluteUrl(it) }, 28.dp) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(user.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    realm.statusEmojiOf(user.id)?.let { StatusEmojiView(it) }
                    if (user.isBot) BotMark()
                }
            }
        }
        pickedId?.let { WhatAboutPerson(it, realm, onPick) { pickedId = null } }
    }
}

@Composable
private fun WhatAboutPerson(person: Int, realm: RealmState, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    val isSelf = person == realm.selfUserId
    PickerSheet(realm.userName(person), onDismiss, { Avatar(realm.users[person]?.avatarUrl?.let { absoluteUrl(it) }, 32.dp) }) {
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
                        R.drawable.ic_symbol_group,
                        SearchTerm.Dm(listOf(person)),
                    ),
                    PickerChoice(R.string.search_person_group, R.drawable.ic_symbol_group, SearchTerm.DmIncluding(listOf(person)))
                        .takeIf { !isSelf },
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickChannel(realm: RealmState, viewModel: SearchViewModel, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    var openedId by rememberSaveable { mutableStateOf<Int?>(null) }
    val query = rememberTextFieldState()
    val channel = openedId?.let(realm::channel)
    PickerSheet(stringResource(R.string.search_channel), onDismiss) {
        val recent = remember { viewModel.recentChannels(realm) }
        ChoiceList(
            query,
            R.string.search_filter_channels,
            recent,
            rememberChoices(realm, viewModel).channels,
            R.string.search_picker_channels,
            key = { it.id },
            onPick = { onPick(listOf(SearchTerm.InChannel(it.id))) },
        ) { choice, shapes, takesEnter ->
            GroupRow(
                onClick = { onPick(listOf(SearchTerm.InChannel(choice.id))) },
                hold = rememberHold(HasSheet.InChannel(choice.id)),
                shapes = shapes,
                takesEnter = takesEnter,
                lead = { ChannelIcon(choice, size = 20.dp) },
                buttons = {
                    VerticalDivider(Modifier.align(Alignment.CenterVertically).height(28.dp))
                    AppIconButton(
                        R.drawable.ic_symbol_chevron_right,
                        stringResource(R.string.search_topics_in, choice.name),
                        { openedId = choice.id },
                    )
                },
            ) { ChannelName(choice, Modifier.padding(vertical = 6.dp)) }
        }
        if (channel != null) {
            val topics by remember(channel.id) { viewModel.topics(channel.id) }.collectAsStateWithLifecycle(null)
            AppBottomSheet({ openedId = null }, rememberFullSheetState(), channel.name, isReady = topics != null) {
                ChannelTitle(channel)
                Topics(channel, topics, realm) { onPick(listOf(SearchTerm.InChannel(channel.id), SearchTerm.Topic(it))) }
            }
        }
    }
}

@Composable
private fun Topics(channel: Channel, topics: SearchViewModel.TopicChoices?, realm: RealmState, onPick: (String) -> Unit) {
    val query = rememberTextFieldState()
    val rest = topics?.rest
    val words = rememberWords(query)
    val choices = remember(topics, realm.emptyTopicName) { topics?.list.orEmpty().map { Choice(it, realm.topicName(it.name).folded()) } }
    val shown = remember(choices, words) { choices.matching(words).map { it.value } }
    val now = remember { Instant.now() }
    val use24Hour = use24HourTime(realm.settings)
    val typed = query.text.toString()
    val mark = rememberEnterMark(typed)
    val list = rememberFilteredListState(typed)
    ShowMarked(mark, list)
    PickField(query, stringResource(R.string.search_filter_topics), shown, mark, { onPick(it.name) }, FieldPlace)
    LazyColumn(Modifier.growingLater(), list, contentPadding = PaddingValues(top = 4.dp)) {
        groupItems(shown, key = { it.name }) { topic, shapes ->
            GroupRow(
                onClick = { onPick(topic.name) },
                hold = rememberHold(HasSheet.Talk(Conversation.Topic(channel.id, topic.name))),
                shapes = shapes,
                takesEnter = topic === shown.getOrNull(mark.index),
                end = topic.lastAt?.let { { Text(recentTime(it, now, use24Hour), style = MaterialTheme.typography.bodySmall) } },
            ) {
                val conversation = Conversation.Topic(channel.id, topic.name)
                NameWithState(
                    topicNameText(topic.name, realm),
                    shownVisibility(conversation, realm),
                    fontStyle = conversation.nameStyle,
                )
            }
        }
        if (shown.isEmpty() && words.isNotEmpty() && topics != null) {
            item {
                if (rest ==
                    null
                ) {
                    NoMatches()
                } else {
                    EmptyMessage(R.drawable.ic_symbol_filter_alt, stringResource(R.string.topics_no_match_yet))
                }
            }
        }
        if (rest != null) item { LoadingMore(rest.text) }
    }
}

private class PickerChoice(@param:StringRes val name: Int, @param:DrawableRes val icon: Int, val term: SearchTerm)

@Composable
private fun Choices(choices: List<PickerChoice>, onPick: (List<SearchTerm>) -> Unit) = Group {
    for (choice in choices) GroupRow(stringResource(choice.name), icon = choice.icon, onClick = { onPick(listOf(choice.term)) })
}

@Composable
private fun ChoiceSheet(@StringRes title: Int, choices: List<PickerChoice>, onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) =
    PickerSheet(stringResource(title), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) { Choices(choices, onPick) }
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
private fun PickMore(onPick: (List<SearchTerm>) -> Unit, onDismiss: () -> Unit) {
    fun choice(@StringRes name: Int, kind: IsKind, isNegated: Boolean = false) =
        PickerChoice(name, kind.icon(isNegated), SearchTerm.Is(kind, isNegated))
    val choices = listOf(
        choice(R.string.search_is_unread, IsKind.UNREAD),
        choice(R.string.search_is_starred, IsKind.STARRED),
        choice(R.string.search_is_mentioned, IsKind.MENTIONED),
        choice(R.string.search_is_followed, IsKind.FOLLOWED),
        choice(R.string.search_is_resolved, IsKind.RESOLVED),
        choice(R.string.search_is_unresolved, IsKind.RESOLVED, isNegated = true),
    )
    ChoiceSheet(R.string.search_more_title, choices, onPick, onDismiss)
}

@Composable
private fun PickDate(onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val today = remember { LocalDate.now() }
    AppDatePicker(
        stringResource(R.string.search_date_title),
        today,
        FirstDay..today,
        stringResource(R.string.search_date_pick),
        onPick,
        onDismiss,
    )
}
