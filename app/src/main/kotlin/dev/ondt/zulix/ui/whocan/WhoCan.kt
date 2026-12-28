package dev.ondt.zulix.ui.whocan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.memberCount
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.LocalPlace
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.ListedPerson
import dev.ondt.zulix.ui.components.ListedPicture
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.settings.ListPage
import dev.ondt.zulix.ui.sliced
import java.text.Collator

// Who may do something, as a role with everyone above it, and other groups and people besides. Any setting that the server has as
// a GroupSetting is chosen with these.

/** The setting for [role] alone. */
internal fun RealmState.settingOf(role: Role): GroupSetting =
    GroupSetting(setOfNotNull(userGroups.values.find { it.isSystemGroup && it.name == role.groupName }?.id))

/** The widest role in it. [Role.NOBODY] if it has only other groups and people, or none. */
internal fun GroupSetting.role(realm: RealmState): Role = groupIds.mapNotNull { Role.of(realm.userGroups[it]) }.minOrNull() ?: Role.NOBODY

/** Without its roles: the groups and people besides. */
private fun GroupSetting.others(realm: RealmState) =
    copy(groupIds = groupIds.filterTo(LinkedHashSet()) { Role.of(realm.userGroups[it]) == null })

private fun GroupSetting.with(role: Role, realm: RealmState): GroupSetting {
    val others = others(realm)
    if (role == Role.NOBODY && others != GroupSetting.NOBODY) return others
    return GroupSetting(realm.settingOf(role).groupIds + others.groupIds, others.userIds)
}

/** Whether [role] has everyone who may have the setting, so that nobody could be added. */
private fun hasAll(role: Role, allowsGuests: Boolean) = role == Role.EVERYONE || (role == Role.MEMBERS && !allowsGuests)

/** Without the groups and people that its role has anyway. */
internal fun GroupSetting.simplified(allowsGuests: Boolean, realm: RealmState): GroupSetting =
    role(realm).let { if (hasAll(it, allowsGuests)) realm.settingOf(it) else this }

/** "Moderators, Kitchen team, You". */
@Composable
internal fun whoCanText(setting: GroupSetting, allowsGuests: Boolean, realm: RealmState): String {
    val directory = LocalContentEnvironment.current.directory
    val you = stringResource(R.string.you)
    return remember(setting, allowsGuests, realm.userGroups, realm.users, directory, you) {
        val role = setting.role(realm)
        val others = if (hasAll(role, allowsGuests)) GroupSetting.NOBODY else setting.others(realm)
        val order = Collator.getInstance()
        val groups = others.groupIds.mapNotNull { realm.userGroups[it]?.let(directory::groupName) }.sortedWith(order)
        val people = others.userIds.map { if (it == realm.selfUserId) you else realm.userName(it) }.sortedWith(order)
        (listOfNotNull(directory.roleName(role).takeIf { role != Role.NOBODY || others == GroupSetting.NOBODY }) + groups + people)
            .joinToString(", ")
    }
}

private fun ContentDirectory.roleName(role: Role) = systemGroupNames[role.groupName] ?: role.groupName

/** A row with who may do what the [title] says. With a [fixedText] it can't be changed, which that says instead. */
@Composable
internal fun WhoCanRow(
    title: String,
    setting: GroupSetting,
    allowsGuests: Boolean,
    realm: RealmState,
    onOpen: () -> Unit,
    fixedText: String? = null,
) {
    val text = whoCanText(setting, allowsGuests, realm)
    GroupRow(
        onClick = onOpen,
        isEnabled = fixedText == null,
        below = {
            if (fixedText != null) {
                // To be read, unlike the rest of a row that's off.
                Text(fixedText, color = rowDetailsColor)
            } else {
                Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
    ) { Text(title) }
}

/**
 * Chooses who may do what the [title] says. A tap on a role only selects it, and going back keeps it. Without [onChange], it only
 * shows who may.
 */
@Composable
internal fun WhoCanPage(
    title: String,
    setting: GroupSetting,
    /** Whether guests may have it, in a role or by themselves. */
    allowsGuests: Boolean,
    realm: RealmState,
    onChange: ((GroupSetting) -> Unit)?,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    note: (@Composable () -> Unit)? = null,
) {
    val role = setting.role(realm)
    val directory = LocalContentEnvironment.current.directory
    val roles = remember(role, allowsGuests, realm.newChannelRules.hasWaitingPeriod) {
        Role.entries.filter {
            when (it) {
                Role.EVERYONE -> allowsGuests
                Role.FULL_MEMBERS -> realm.newChannelRules.hasWaitingPeriod || role == it
                else -> true
            }
        }
    }
    val others = remember(setting, realm.userGroups, realm.users) { realm.groupsAndPeople(setting.others(realm), directory) }
    ListPage(title, onBack, isOfForm = true) {
        val isRoleShown = onChange != null || role != Role.NOBODY || others.isEmpty()
        if (isRoleShown) {
            item(key = "roles", contentType = "roles") {
                Group(if (onChange == null) Modifier else Modifier.selectableGroup()) {
                    if (onChange == null) return@Group GroupRow(directory.roleName(role))
                    for (one in roles) GroupChoice(directory.roleName(one), one == role, { onChange(setting.with(one, realm)) })
                }
            }
        }
        if (note != null) item(key = "note", contentType = "note") { note() }
        if (hasAll(role, allowsGuests) || (onChange == null && others.isEmpty())) return@ListPage
        if (isRoleShown) {
            item(key = "also", contentType = "heading") { GroupHeading(stringResource(R.string.who_can_also), animatedRow()) }
        }
        // The last one adds another.
        groupItems(if (onChange == null) others else others + null, key = ::keyOf, contentType = {
            it?.let { other -> other::class }
        }, modifier = { animatedRow() }) { other, shapes ->
            when (other) {
                is UserGroup -> GroupAndButtons(
                    other,
                    realm,
                    shapes,
                    pictureSize = if (onChange == null) ListedPicture else BesideRadios,
                    buttons = onChange?.let {
                        {
                            RemoveButton(directory.groupName(other)) {
                                it(setting.copy(groupIds = setting.groupIds - other.id).with(role, realm))
                            }
                        }
                    },
                )

                is User -> ListedPerson(
                    other,
                    realm,
                    shapes,
                    pictureSize = if (onChange == null) ListedPicture else BesideRadios,
                    buttons = onChange?.let {
                        { RemoveButton(other.name) { it(setting.copy(userIds = setting.userIds - other.id).with(role, realm)) } }
                    },
                )

                else -> GroupRow(
                    onClick = onAdd,
                    shapes = shapes,
                    lead = { IconInPlace(R.drawable.ic_symbol_add, BesideRadios) },
                ) { Text(stringResource(R.string.who_can_add)) }
            }
        }
    }
}

private fun keyOf(value: Any?) = when (value) {
    is UserGroup -> "g${value.id}"
    is User -> "u${value.id}"
    else -> "add"
}

/** The groups and then the people of [setting], by name. */
private fun RealmState.groupsAndPeople(setting: GroupSetting, directory: ContentDirectory): List<Any> {
    val order = Collator.getInstance()
    return setting.groupIds.mapNotNull(userGroups::get).sortedWith(compareBy(order, directory::groupName)) +
        setting.userIds.mapNotNull(users::get).sortedWith(compareBy(order) { it.name })
}

/** Adds a group or person to the [setting], one with each visit. */
@Composable
internal fun WhoElseCanPage(
    setting: GroupSetting,
    allowsGuests: Boolean,
    realm: RealmState,
    /** By name. Null until worked out. */
    people: List<Choice<User>>?,
    onAdd: (GroupSetting) -> Unit,
    onBack: () -> Unit,
) {
    val directory = LocalContentEnvironment.current.directory
    val offered = remember(people, realm.userGroups, setting, allowsGuests, directory) {
        val groups = realm.userGroups.values.filter { !it.isSystemGroup && !it.isDeactivated && it.id !in setting.groupIds }
            .map { Choice<Any>(it, directory.groupName(it).folded()) }.sortedBy { it.folded }
        groups + people.orEmpty().filter { it.value.id !in setting.userIds && (allowsGuests || !it.value.isGuest) }
    }
    val field = rememberTextFieldState()
    val query = field.text.toString()
    val found = remember(offered, query) { offered.matching(filterWords(query)).map { it.value } }
    val mark = rememberEnterMark(query)
    val marked = found.getOrNull(mark.index)
    val list = rememberFilteredListState(query)
    val focus = rememberOpeningFocus()
    ShowMarked(mark, list)
    val pick = { value: Any ->
        val others = setting.copy(
            groupIds = if (value is UserGroup) setting.groupIds + value.id else setting.groupIds,
            userIds = if (value is User) setting.userIds + value.id else setting.userIds,
        )
        onAdd(others.with(setting.role(realm), realm))
        onBack()
    }
    Scaffold(topBar = { PageTopBar(stringResource(R.string.who_can_add), onBack) }) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            PickField(
                field,
                stringResource(R.string.who_can_filter),
                found,
                mark,
                pick,
                Modifier.padding(horizontal = GroupMargin, vertical = 8.dp).focusRequester(focus),
            )
            LazyColumn(Modifier.fillMaxSize().sliced(rememberSlices(list)), list) {
                groupItems(found, key = ::keyOf, contentType = { it::class }) { value, shapes ->
                    val takesEnter = value === marked
                    when (value) {
                        is UserGroup -> GroupAndButtons(value, realm, shapes, takesEnter, { pick(value) })
                        is User -> ListedPerson(value, realm, shapes, onClick = { pick(value) }, takesEnter = takesEnter)
                    }
                }
                if (found.isEmpty() && people != null) item(key = "none") { NoMatches() }
            }
        }
    }
}

/** For a field that's in use from the start, but not again when you come back to its screen. */
@Composable
internal fun rememberOpeningFocus(): FocusRequester {
    val focus = remember { FocusRequester() }
    var isOpening by rememberSaveable { mutableStateOf(true) }
    val place = LocalPlace.current
    LaunchedEffect(Unit) {
        place?.untilShown()
        if (isOpening) focus.requestFocus()
        isOpening = false
    }
    return focus
}

/** As wide as a radio button, so that all names on the page are in line. */
private val BesideRadios = 24.dp

/** An icon in line with the pictures of people. */
@Composable
internal fun IconInPlace(icon: Int, size: Dp) = Box(Modifier.size(size), Alignment.Center) { AppIcon(icon) }

@Composable
internal fun RemoveButton(name: String, onRemove: () -> Unit) =
    AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.remove_person, name), onRemove)

/** A group with how many are in it. Without [onClick], a tap opens its sheet as holding it does. */
@Composable
internal fun GroupAndButtons(
    group: UserGroup,
    realm: RealmState,
    shapes: ListItemShapes = groupShapes(),
    takesEnter: Boolean = false,
    onClick: (() -> Unit)? = null,
    pictureSize: Dp = ListedPicture,
    modifier: Modifier = Modifier,
    end: (@Composable () -> Unit)? = null,
    buttons: (@Composable () -> Unit)? = null,
) {
    val hold = rememberHold(HasSheet.Group(group.id))
    val count = remember(realm.userGroups, group) { memberCount(realm.userGroups, group) }
    GroupRow(
        modifier,
        onClick = onClick ?: hold?.onHold,
        hold = hold,
        shapes = shapes,
        takesEnter = takesEnter,
        end = end,
        lead = { IconInPlace(R.drawable.ic_symbol_group, pictureSize) },
        below = { Text(pluralStringResource(R.plurals.suggest_group, count, count)) },
        buttons = buttons?.let { { it() } },
    ) { Name(LocalContentEnvironment.current.directory.groupName(group)) }
}

@Composable
private fun Name(text: String, modifier: Modifier = Modifier) = Text(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
