package dev.ondt.zulix.ui.members

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.components.CHANNEL_SYMBOL
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.ListedChannel
import dev.ondt.zulix.ui.components.ListedPerson
import dev.ondt.zulix.ui.components.ListedPicture
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PeopleCount
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.formWidth
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupSideMargin
import dev.ondt.zulix.ui.components.groupTextMargin
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerChoices
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.whocan.GroupAndButtons
import dev.ondt.zulix.ui.whocan.RemoveButton
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The rest of a page below its top bar: a field that finds people, groups and channels, and below it whom they come to
 * ([AddedPeople.people]). What the field finds is above them, and is added with a tap.
 */
@Composable
internal fun AddPeopleList(
    form: AddedPeople,
    realm: RealmState,
    /** Everyone and every channel, by name. Null until worked out. */
    choices: PickerChoices?,
    hint: String,
    /** Above the people it comes to. Null leaves it out while there are none. */
    heading: @Composable (count: Int) -> String?,
    onAdd: (Added) -> Unit,
    onRetry: (Added.OfChannel) -> Unit,
    modifier: Modifier = Modifier,
    /** Who is in it already, so that the field doesn't find them. */
    present: Set<Int> = emptySet(),
    /** The same, or groups that can't be added. */
    absentGroups: Set<Int> = emptySet(),
    /** Says at the end of the heading how many of the added ones are in it already. */
    @StringRes alreadyIn: Int? = null,
    /** What else there is to choose, below the field while nothing is typed. */
    options: (@Composable () -> Unit)? = null,
) {
    val directory = LocalContentEnvironment.current.directory
    val field = rememberTextFieldState()
    val query = field.text.toString()
    val words = remember(query) { filterWords(query) }

    val people = form.people.orEmpty()
    val left = remember(people, words) { people.matching(words).map { it.value } }
    // What stands for many people, and is taken out as a whole.
    val sources = form.added.filter { it !is Added.Person }
    val offered by produceState<List<Choice<Any>>?>(
        null,
        choices,
        people,
        present,
        absentGroups,
        sources,
        realm.userGroups,
        realm.otherChannels,
        directory,
    ) {
        val known = choices ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val ids = people.mapTo(HashSet(present)) { it.value.user.id }
            offered(realm, known, ids, sources, directory::groupName)
                .filter { choice -> (choice.value as? UserGroup)?.id !in absentGroups }
        }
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
        onAdd(
            when (value) {
                is UserGroup -> Added.Group(value.id)
                is Channel -> Added.OfChannel(value.id)
                else -> Added.Person((value as User).id)
            },
        )
        field.clearText()
    }
    Column(modifier.formWidth()) {
        PickField(
            field,
            hint,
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
                if (options != null) item(key = "options", contentType = "options") { options() }
                groupItems(sources, key = ::keyOf, contentType = { "source" }, modifier = { animatedRow() }) { source, shapes ->
                    SourceRow(source, form, realm, shapes, onRetry)
                }
            }
            if (left.isNotEmpty() || (words.isEmpty() && form.people != null)) {
                item(key = "count", contentType = "heading") {
                    heading(people.size)?.let { text ->
                        GroupHeading(text, animatedRow()) {
                            if (alreadyIn != null && form.alreadyIn > 0) {
                                Text(
                                    stringResource(alreadyIn, form.alreadyIn),
                                    Modifier.padding(start = 8.dp, end = groupTextMargin - groupSideMargin),
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
            groupItems(left, key = { it.user.id }, contentType = { "person" }, modifier = { animatedRow() }) { one, shapes ->
                ListedPerson(
                    one.user,
                    realm,
                    shapes,
                    below = one.from?.let { { From(it, realm) } },
                    buttons = { RemoveButton(one.user.name) { form.remove(one.user, realm) } },
                )
            }
            if (found.isEmpty() && left.isEmpty() && words.isNotEmpty() && offered != null) item(key = "none") { NoMatches() }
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

/** Everyone but those [present], every group and every channel that would add someone. */
private fun offered(
    realm: RealmState,
    choices: PickerChoices,
    present: Set<Int>,
    sources: List<Added>,
    groupName: (UserGroup) -> String,
): List<Choice<Any>> {
    val people = choices.people.filter { it.value.id !in present }
    val groups = realm.userGroups.values.filter { group ->
        val role = Role.of(group)
        when {
            group.isDeactivated || Added.Group(group.id) in sources -> false

            // Others, such as everyone on the internet, stand for nobody.
            group.isSystemGroup ->
                role != null && role != Role.NOBODY && (role != Role.FULL_MEMBERS || realm.newChannelRules.hasWaitingPeriod)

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

    is Channel -> ListedChannel(
        value,
        shapes,
        onClick = onPick,
        takesEnter = takesEnter,
        iconRoom = ListedPicture,
        below = value.subscriberCount?.let { { PeopleCount(R.plurals.new_channel_of_channel, it) } },
    )

    else -> ListedPerson(value as User, realm, shapes, onClick = onPick, takesEnter = takesEnter)
}

/** A group or channel that was added. */
@Composable
private fun SourceRow(source: Added, form: AddedPeople, realm: RealmState, shapes: ListItemShapes, onRetry: (Added.OfChannel) -> Unit) {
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
                hasFailed -> R.string.new_channel_of_channel_failed
                !form.isLoaded(source) -> R.string.new_channel_of_channel_loading
                else -> null
            }
            ListedChannel(
                channel,
                shapes,
                iconRoom = ListedPicture,
                below = {
                    if (about != null) {
                        Text(stringResource(about))
                    } else {
                        PeopleCount(R.plurals.new_channel_of_channel, form.people(source, realm).size)
                    }
                },
                buttons = {
                    if (hasFailed) TextAction(stringResource(R.string.retry), { onRetry(source) })
                    RemoveButton(channel.name) { form.remove(source, realm) }
                },
            )
        }

        is Added.Person -> Unit
    }
}
