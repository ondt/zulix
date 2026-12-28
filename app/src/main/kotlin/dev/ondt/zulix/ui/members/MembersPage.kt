package dev.ondt.zulix.ui.members

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.ListedPerson
import dev.ondt.zulix.ui.components.ListedPicture
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.FilteredPage
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.whocan.GroupAndButtons
import dev.ondt.zulix.ui.whocan.IconInPlace
import java.text.Collator

// Who is in something: a channel's subscribers, or the people and groups in a user group.

/** One of those in it. */
sealed interface Member {
    data class Person(val user: User) : Member

    data class Group(val group: UserGroup) : Member
}

private val Member.key: String
    get() = when (this) {
        is Member.Person -> "u${user.id}"
        is Member.Group -> "g${group.id}"
    }

/** Those [first] ahead of the others, and all by [name]. With thousands of them, it takes too long for a frame. */
internal fun <T> List<T>.byName(first: (T) -> Boolean = { false }, name: (T) -> String): List<T> {
    val order = Collator.getInstance()
    return map { it to order.getCollationKey(name(it)) }.sortedWith(compareBy({ !first(it.first) }, { it.second })).map { it.first }
}

/**
 * For a [MembersPage]: the groups and then the people, by name. People who were deactivated aren't in it, as in the web app. It
 * takes too long for a frame.
 */
internal fun RealmState.members(
    userIds: Collection<Int>,
    groupIds: Collection<Int> = emptySet(),
    isYouFirst: Boolean = false,
    groupName: (UserGroup) -> String = { it.name },
): List<Choice<Member>> {
    val groups = groupIds.mapNotNull(userGroups::get).filterNot { it.isDeactivated }.byName(name = groupName)
    val people = userIds.mapNotNull(users::get).filter { it.isActive }.byName({ isYouFirst && it.id == selfUserId }) { it.name }
    return groups.map { Choice(Member.Group(it), groupName(it).folded()) } + people.map { Choice(Member.Person(it), it.name.folded()) }
}

/**
 * A page with [members], null while they load, for which [instead] may show why there are none. The caller asks before anyone is
 * taken out ([onRemove]).
 */
@Composable
internal fun MembersPage(
    title: String,
    members: List<Choice<Member>>?,
    realm: RealmState,
    /** "24 subscribers". */
    count: @Composable (Int) -> String,
    filterHint: String,
    onBack: () -> Unit,
    canRemove: (Member) -> Boolean,
    onRemove: (Member) -> Unit,
    /** Those that are being taken out. */
    isRemoving: (Member) -> Boolean,
    /** The names that the [title] has a place for. */
    titleNames: List<NameInText> = emptyList(),
    /** "Add subscribers", if you may. */
    add: String? = null,
    onAdd: () -> Unit = {},
    instead: @Composable () -> Unit = { LoadingSpinner(Modifier.fillMaxSize()) },
) {
    val filter = remember { ListFilter() }
    val query = filter.text
    val shown = remember(members, query) { members.orEmpty().matching(filterWords(query)).map { it.value } }
    val directory = LocalContentEnvironment.current.directory
    FilteredPage(filter, title, filterHint, onBack, titleNames, instead = instead.takeIf { members == null }) {
        if (add != null && query.isEmpty()) {
            groupItems(listOf(add), key = { "add" }, contentType = { "add" }) { label, shapes ->
                GroupRow(onClick = onAdd, shapes = shapes, lead = { IconInPlace(R.drawable.ic_symbol_add, ListedPicture) }) { Text(label) }
            }
        }
        if (shown.isNotEmpty() || query.isEmpty()) {
            item(key = "count", contentType = "heading") {
                val all = count(members.orEmpty().size)
                GroupHeading(if (query.isEmpty()) all else stringResource(R.string.members_matching, shown.size, all))
            }
        }
        groupItems(shown, key = { it.key }, contentType = { it::class }, modifier = { animatedRow() }) { member, shapes ->
            val name = when (member) {
                is Member.Person -> member.user.name
                is Member.Group -> directory.groupName(member.group)
            }
            val cross: @Composable () -> Unit = {
                AppIconButton(
                    R.drawable.ic_symbol_close,
                    stringResource(R.string.remove_person, name),
                    { onRemove(member) },
                    enabled = !isRemoving(member),
                )
            }
            val hasCross = canRemove(member)
            when (member) {
                is Member.Person ->
                    ListedPerson(member.user, realm, shapes, buttons = if (hasCross) ({ cross() }) else null)

                is Member.Group -> GroupAndButtons(member.group, realm, shapes, buttons = cross.takeIf { hasCross })
            }
        }
        if (shown.isEmpty() && query.isNotEmpty()) emptyItem(isAtTop = true) { NoMatches() }
    }
}
