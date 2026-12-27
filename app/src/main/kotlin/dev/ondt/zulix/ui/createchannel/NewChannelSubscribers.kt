package dev.ondt.zulix.ui.createchannel

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.whocan.GroupAndButtons
import dev.ondt.zulix.ui.whocan.PersonAndButtons
import dev.ondt.zulix.ui.whocan.PictureSize
import dev.ondt.zulix.ui.whocan.RemoveButton
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The page of the form for a new channel with its subscribers. Whom the field finds is above them, and is added with a tap. */
@Composable
fun NewChannelSubscribersScreen(onBack: () -> Unit, viewModel: NewChannelViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val form = viewModel.form
    val directory = LocalContentEnvironment.current.directory
    val field = rememberTextFieldState()
    val query = field.text.toString()
    val words = remember(query) { filterWords(query) }

    val subscribers = form.subscribers.orEmpty()
    val left = remember(subscribers, words) { subscribers.matching(words).map { it.value } }
    // What stands for many people, and is taken out as a whole.
    val sources = form.added.filter { it !is Added.Person }
    val offered by produceState<List<Choice<Any>>?>(null, choices, subscribers, sources, realm.userGroups, realm.otherChannels, directory) {
        val known = choices ?: return@produceState
        value = withContext(Dispatchers.Default) { offered(realm, known, subscribers, sources, directory::groupName) }
    }
    val found = remember(offered, words) {
        offered?.takeUnless { words.isEmpty() }?.matching(words)?.map { it.value }.orEmpty()
    }

    val mark = rememberEnterMark(query)
    val marked = found.getOrNull(mark.index)
    val list = rememberFilteredListState(query)
    val focus = rememberOpeningFocus()
    ShowMarked(mark, list)
    val pick = { value: Any ->
        viewModel.add(
            when (value) {
                is UserGroup -> Added.Group(value.id)
                is Channel -> Added.OfChannel(value.id)
                else -> Added.Person((value as User).id)
            },
        )
        field.clearText()
    }
    Scaffold(topBar = { PageTopBar(stringResource(R.string.new_channel_subscribers), onBack) }) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            PickField(
                field,
                stringResource(R.string.new_channel_add),
                found,
                mark,
                pick,
                Modifier.padding(horizontal = GroupMargin, vertical = 8.dp).focusRequester(focus),
                icon = R.drawable.ic_symbol_add,
            )
            SteadyColumn(Modifier.fillMaxSize(), list, PaddingValues()) {
                groupItems(found, key = { "found ${keyOf(it)}" }, contentType = { it::class }) { value, shapes ->
                    FoundRow(value, realm, shapes, takesEnter = value === marked) { pick(value) }
                }
                if (words.isEmpty()) {
                    groupItems(sources, key = ::keyOf, contentType = { "source" }, modifier = { animatedRow() }) { source, shapes ->
                        SourceRow(source, form, realm, shapes, viewModel::retry)
                    }
                }
                if (left.isNotEmpty() || (words.isEmpty() && form.subscribers != null)) {
                    item(key = "count", contentType = "heading") {
                        val count = subscribers.size
                        GroupHeading(pluralStringResource(R.plurals.channel_subscribers, count, count), animatedRow())
                    }
                }
                groupItems(left, key = { it.user.id }, contentType = { "subscriber" }, modifier = { animatedRow() }) { one, shapes ->
                    PersonAndButtons(one.user, realm, shapes, one.from?.let { { From(it, realm) } }) {
                        RemoveButton(one.user.name) { form.remove(one.user, realm) }
                    }
                }
                if (found.isEmpty() && left.isEmpty() && words.isNotEmpty() && offered != null) item(key = "none") { NoMatches() }
            }
        }
    }
}

/** What someone was added with. */
@Composable
private fun From(source: Added, realm: RealmState) {
    val channel = (source as? Added.OfChannel)?.let { realm.channel(it.id) }
    val group = (source as? Added.Group)?.let { realm.userGroups[it.id] }?.let(LocalContentEnvironment.current.directory::groupName)
    val (before, after) = stringResource(R.string.new_channel_from, CHANNEL_SYMBOL).split(CHANNEL_SYMBOL, limit = 2)
    if (channel == null) return Text(before + group.orEmpty() + after, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row {
        Text(before, Modifier.alignByBaseline(), maxLines = 1)
        PathText(channel, end = null, Modifier.weight(1f, fill = false).alignByBaseline(), maxLines = 1, state = channel.shownVisibility)
        Text(after, Modifier.alignByBaseline(), maxLines = 1)
    }
}

/** Everyone, every group and every channel that would add someone. */
private fun offered(
    realm: RealmState,
    choices: PickerChoices,
    subscribers: List<Choice<Subscriber>>,
    sources: List<Added>,
    groupName: (UserGroup) -> String,
): List<Choice<Any>> {
    val ids = subscribers.mapTo(HashSet()) { it.value.user.id }
    val people = choices.people.filter { it.value.id !in ids }
    val groups = realm.userGroups.values.filter { group ->
        val role = Role.of(group)
        when {
            group.isDeactivated || Added.Group(group.id) in sources -> false

            // Others, such as everyone on the internet, stand for nobody.
            group.isSystemGroup ->
                role != null && role != Role.NOBODY &&
                    (role != Role.FULL_MEMBERS || realm.newChannelRules.hasWaitingPeriod)

            else -> true
        }
    }.map { Choice(it, groupName(it).folded()) }.sortedBy { it.folded }
    val others =
        realm.otherChannels.values.filter { !it.isArchived && realm.canRead(it) }.map { Choice(it, it.name.folded()) }.sortedBy {
            it.folded
        }
    val channels = (choices.channels + others).filter { Added.OfChannel(it.value.id) !in sources }
    return people + groups + channels
}

private fun keyOf(value: Any): String = when (value) {
    is User -> "u${value.id}"
    is UserGroup -> "g${value.id}"
    is Channel -> "c${value.id}"
    is Added.Group -> "g${value.id}"
    is Added.OfChannel -> "c${value.id}"
    else -> "$value"
}

@Composable
private fun FoundRow(value: Any, realm: RealmState, shapes: ListItemShapes, takesEnter: Boolean, onPick: () -> Unit) = when (value) {
    is UserGroup -> GroupAndButtons(value, realm, shapes, takesEnter, onPick)

    is Channel -> ChannelRow(
        value,
        value.subscriberCount?.let { pluralStringResource(R.plurals.new_channel_of_channel, it, it) },
        shapes,
        takesEnter,
        onPick,
    )

    else -> {
        val user = value as User
        PickerRow(user.name, onPick, user.sheet(), shapes, takesEnter = takesEnter, isBot = user.isBot) {
            Avatar(user.avatarUrl?.let { absoluteUrl(it) }, PictureSize)
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    about: String?,
    shapes: ListItemShapes,
    takesEnter: Boolean = false,
    onClick: (() -> Unit)? = null,
    buttons: (@Composable () -> Unit)? = null,
) {
    val hold = rememberHold(HasSheet.InChannel(channel.id))
    GroupRow(
        onClick = onClick ?: hold?.onHold,
        hold = hold,
        shapes = shapes,
        takesEnter = takesEnter,
        lead = { Box(Modifier.size(PictureSize), Alignment.Center) { ChannelIcon(channel, size = 20.dp) } },
        below = about?.let { { Text(it) } },
        buttons = buttons?.let { { it() } },
    ) { ChannelName(channel) }
}

/** A group or channel that was added. */
@Composable
private fun SourceRow(source: Added, form: NewChannelForm, realm: RealmState, shapes: ListItemShapes, onRetry: (Added.OfChannel) -> Unit) {
    val directory = LocalContentEnvironment.current.directory
    when (source) {
        is Added.Group -> {
            val group = realm.userGroups[source.id] ?: return
            GroupAndButtons(group, realm, shapes) { RemoveButton(directory.groupName(group)) { form.remove(source, realm) } }
        }

        is Added.OfChannel -> {
            val channel = realm.channel(source.id) ?: return
            val hasFailed = form.hasFailed(source)
            val about = when {
                hasFailed -> stringResource(R.string.new_channel_of_channel_failed)
                !form.isLoaded(source) -> stringResource(R.string.new_channel_of_channel_loading)
                else -> form.people(source, realm).size.let { pluralStringResource(R.plurals.new_channel_of_channel, it, it) }
            }
            ChannelRow(channel, about, shapes) {
                if (hasFailed) TextAction(stringResource(R.string.retry), { onRetry(source) })
                RemoveButton(channel.name) { form.remove(source, realm) }
            }
        }

        is Added.Person -> Unit
    }
}
