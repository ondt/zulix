package dev.ondt.zulix.ui.groups

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateGroups
import dev.ondt.zulix.core.session.canJoin
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.CreateButton
import dev.ondt.zulix.ui.home.FilteredPage
import dev.ondt.zulix.ui.home.Join
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.home.rememberJoinWidth
import dev.ondt.zulix.ui.members.byName
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

// The user groups of the organization (the web app's user_group_settings_overlay.hbs), whose tabs are parts of one list and
// pages of their own here.

@HiltViewModel
class UserGroupsViewModel @Inject constructor(shown: ShownLogin, private val unseenFailures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val groups = realm.groups(viewModelScope)
    val filter = ListFilter()

    /** Those you've joined here. They stay where they are, so that nothing moves under your finger. */
    var joined by mutableStateOf<Set<Int>>(emptySet())
        private set

    /** Those that the server is asked to let you join, until it has answered. */
    var joining by mutableStateOf<Set<Int>>(emptySet())
        private set

    fun join(groupId: Int, userId: Int) {
        if (groupId in joining) return
        joining += groupId
        joined += groupId
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_group_membership)
        request.close()
        request.start {
            try {
                session.api.setGroupMember(groupId, userId, isMember = true)
            } finally {
                joining -= groupId
            }
        }
    }
}

/**
 * The groups that people made, by name, with what the filter finds them by: the name and the description. A view model has them, as
 * sorting them takes too long for the frame in which the list comes back.
 */
private fun StateFlow<RealmState?>.groups(scope: CoroutineScope): StateFlow<List<Choice<UserGroup>>> =
    map { it?.userGroups }.distinctUntilChanged { old, new -> old === new }.map { it.orEmpty().values.byName() }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, value?.userGroups.orEmpty().values.byName())

private fun Collection<UserGroup>.byName(): List<Choice<UserGroup>> =
    filterNot { it.isSystemGroup }.byName { it.name }.map { Choice(it, "${it.name} ${it.description}".folded()) }

@Composable
fun UserGroupsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: UserGroupsViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val filter = viewModel.filter
    val all by viewModel.groups.collectAsStateWithLifecycle()
    val words = remember(filter.text) { filterWords(filter.text) }
    val joined = viewModel.joined
    val found = remember(all, words) { all.filter { it.matches(words) }.map { it.value } }
    val (deactivated, active) = remember(found) { found.partition { it.isDeactivated } }
    val (yours, others) = remember(active, realm.selfGroupIds, joined) {
        active.partition { it.id in realm.selfGroupIds && it.id !in joined }
    }
    val join = stringResource(R.string.groups_join)
    val hasJoined = stringResource(R.string.groups_joined)
    val joinWidth = rememberJoinWidth(join, hasJoined)
    FilteredPage(
        filter,
        stringResource(R.string.groups),
        stringResource(R.string.profile_filter_groups),
        onBack,
        action = if (realm.canCreateGroups) {
            { CreateButton(stringResource(R.string.groups_create)) { onNavigate(Screen.CreateGroup) } }
        } else {
            null
        },
    ) {
        section(R.string.groups_yours, yours) { group, shapes -> UserGroupRow(group, shapes) }
        section(R.string.groups_others, others) { group, shapes ->
            val isYours = realm.selfUserId in group.members
            val canJoin = remember(realm, group) { realm.canJoin(group) }
            val end: (@Composable () -> Unit)? = if (canJoin || (isYours && group.id in joined)) {
                {
                    Join(join, hasJoined, isYours, isMarked = false, joinWidth, isEnabled = group.id !in viewModel.joining) {
                        viewModel.join(group.id, realm.selfUserId)
                    }
                }
            } else {
                null
            }
            UserGroupRow(group, shapes, end)
        }
        if (words.isEmpty()) {
            if (active.isEmpty()) {
                emptyItem(isAtTop = true) { EmptyMessage(R.drawable.ic_symbol_group, stringResource(R.string.groups_none)) }
            }
            val links = listOfNotNull(Link.ROLES, Link.DEACTIVATED.takeIf { deactivated.isNotEmpty() })
            groupItems(links, key = { it }, contentType = { "link" }, modifier = { animatedRow() }) { link, shapes ->
                LinkRow(link, deactivated.size.takeIf { link == Link.DEACTIVATED }, shapes) { onNavigate(link.screen) }
            }
        } else {
            section(R.string.groups_deactivated_count, deactivated) { group, shapes -> UserGroupRow(group, shapes) }
            if (found.isEmpty()) emptyItem(isAtTop = true) { NoMatches() }
        }
    }
}

private fun LazyListScope.section(@StringRes title: Int, groups: List<UserGroup>, row: @Composable (UserGroup, ListItemShapes) -> Unit) {
    if (groups.isEmpty()) return
    item(key = title, contentType = "heading") { GroupHeading(stringResource(title, groups.size), Modifier.animateItem()) }
    groupItems(groups, key = { "group ${it.id}" }, contentType = { "group" }, modifier = { animatedRow() }, row = row)
}

private enum class Link(@param:StringRes val title: Int, @param:DrawableRes val icon: Int, val screen: Screen) {
    ROLES(R.string.groups_roles, R.drawable.ic_symbol_shield_person, Screen.Roles),
    DEACTIVATED(R.string.groups_deactivated, R.drawable.ic_symbol_inventory_2, Screen.DeactivatedGroups),
}

@Composable
private fun LinkRow(link: Link, count: Int?, shapes: ListItemShapes, onOpen: () -> Unit) = GroupRow(
    stringResource(link.title),
    icon = link.icon,
    onClick = onOpen,
    shapes = shapes,
    end = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (count != null) Text("$count", style = MaterialTheme.typography.bodyMedium)
            AppIcon(R.drawable.ic_symbol_chevron_right)
        }
    },
)

/** A group with what it's for. A tap opens its sheet, as holding it does. [end] is below the text where that's large. */
@Composable
private fun UserGroupRow(group: UserGroup, shapes: ListItemShapes = groupShapes(), end: (@Composable () -> Unit)? = null) {
    val hold = rememberHold(HasSheet.Group(group.id))
    val isLarge = isLargeFont()
    val endBelow = end.takeIf { isLarge }
    GroupRow(
        onClick = hold?.onHold,
        hold = hold,
        shapes = shapes,
        verticalAlignment = Alignment.CenterVertically,
        lead = { AppIcon(R.drawable.ic_symbol_group) },
        below = if (group.description.isEmpty() && endBelow == null) {
            null
        } else {
            {
                Column {
                    if (group.description.isNotEmpty()) {
                        Text(group.description, color = rowDetailsColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (endBelow != null) Box(Modifier.padding(top = 4.dp)) { endBelow() }
                }
            }
        },
        end = end.takeUnless { isLarge },
    ) {
        Text(
            LocalContentEnvironment.current.directory.groupName(group),
            maxLines = if (isLarge) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@HiltViewModel
class RolesViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    val realm: StateFlow<RealmState?> = shown.get().session.state
    val filter = ListFilter()
}

@HiltViewModel
class DeactivatedGroupsViewModel @Inject constructor(shown: ShownLogin) : ViewModel() {
    val groups = shown.get().session.state.groups(viewModelScope)
    val filter = ListFilter()
}

/** The system's groups, one for each role, from the most powerful one on. */
@Composable
fun RolesScreen(onBack: () -> Unit, viewModel: RolesViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val hasWaitingPeriod = realm.newChannelRules.hasWaitingPeriod
    val roles = remember(realm.userGroups, hasWaitingPeriod) {
        val shown = Role.entries.filter { it != Role.NOBODY && (it != Role.FULL_MEMBERS || hasWaitingPeriod) }
        realm.userGroups.values.filter { it.isSystemGroup && Role.of(it) in shown }.sortedByDescending { Role.of(it) }
    }
    GroupList(viewModel.filter, R.string.groups_roles, R.string.groups_roles_filter, roles, R.string.groups_roles_none, onBack)
}

@Composable
fun DeactivatedGroupsScreen(onBack: () -> Unit, viewModel: DeactivatedGroupsViewModel = hiltViewModel()) {
    val all by viewModel.groups.collectAsStateWithLifecycle()
    val groups = remember(all) { all.map { it.value }.filter { it.isDeactivated } }
    GroupList(
        viewModel.filter,
        R.string.groups_deactivated,
        R.string.profile_filter_groups,
        groups,
        R.string.groups_deactivated_none,
        onBack,
    )
}

@Composable
private fun GroupList(
    filter: ListFilter,
    @StringRes title: Int,
    @StringRes hint: Int,
    groups: List<UserGroup>,
    @StringRes none: Int,
    onBack: () -> Unit,
) {
    val directory = LocalContentEnvironment.current.directory
    val words = remember(filter.text) { filterWords(filter.text) }
    val shown = remember(groups, words, directory) {
        groups.filter { Choice(it, "${directory.groupName(it)} ${it.description}".folded()).matches(words) }
    }
    FilteredPage(filter, stringResource(title), stringResource(hint), onBack) {
        groupItems(shown, key = { it.id }, contentType = { "group" }, modifier = { animatedRow() }) { group, shapes ->
            UserGroupRow(group, shapes)
        }
        if (shown.isEmpty()) {
            emptyItem(isAtTop = words.isNotEmpty()) {
                if (words.isEmpty()) EmptyMessage(R.drawable.ic_symbol_group, stringResource(none)) else NoMatches()
            }
        }
    }
}
