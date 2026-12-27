package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canJoin
import dev.ondt.zulix.core.session.canLeave
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.groupsBetween
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.coroutines.flow.StateFlow
import java.text.Collator

/**
 * A user group, from its mention in [conversation], with what the web app's popover says of it (user_group_popover.ts): the groups
 * right in it, and then the people who are in it themselves. Above them you can join it or leave, if you may. A tap on either opens it as the next step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UserGroupSheet(
    groupId: Int,
    conversation: Conversation?,
    realm: RealmState,
    presence: StateFlow<Presence?>,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: MembershipViewModel = hiltViewModel(),
) {
    val group = realm.userGroups[groupId]
    if (group == null) {
        // Deleted while it was open.
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val directory = LocalContentEnvironment.current.directory
    val current = presence.collectAsStateWithLifecycle()
    val presenceOf: (User) -> PresenceStatus? = remember(current) { { current.value?.of(it) } }
    val subgroups = remember(group, realm.userGroups, directory) {
        group.directSubgroupIds.mapNotNull(realm.userGroups::get).sortedWith(compareBy(Collator.getInstance(), directory::groupName))
    }
    val members = remember(group, realm.users) {
        group.members.filter { id -> realm.users[id]?.let { it.isActive && !it.isInaccessible } == true }
    }
    // Only if you can see all of them: a guest may not.
    val count = remember(group, realm.userGroups, realm.users) {
        allMembers(realm.userGroups, group).takeIf { all -> all.all { realm.users[it]?.isInaccessible == false } }?.size
    }
    val name = directory.groupName(group)
    val canJoin = realm.canJoin(group)
    val canLeave = realm.canLeave(group)
    val through = remember(group, realm.userGroups) { groupsBetween(group, realm.selfUserId, realm, directory) }
    val yours = when {
        realm.selfUserId in group.members -> stringResource(R.string.group_you_are_in)
        through.isNotEmpty() -> stringResource(R.string.group_you_are_in_through, through.joinToString())
        else -> null
    }
    DisposableEffect(viewModel, groupId) { onDispose { viewModel.close(group) } }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = name) {
        val environment = LocalContentEnvironment.current
        val goTo = rememberSheetLeaver()
        SheetTitle(AnnotatedString(name), start = { AppIcon(R.drawable.ic_symbol_group) })
        PeopleList(
            members,
            realm,
            presenceOf = presenceOf,
            above = {
                item {
                    Column(Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
                        if (group.description.isNotEmpty()) {
                            Text(group.description, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                        }
                        val isEmpty = subgroups.isEmpty() && members.isEmpty()
                        val notes = listOfNotNull(
                            if (isEmpty) {
                                stringResource(R.string.group_empty)
                            } else {
                                count?.let {
                                    pluralStringResource(R.plurals.group_members, it, it)
                                }
                            },
                            if (group.isDeactivated) stringResource(R.string.group_deactivated) else null,
                        )
                        if (yours !=
                            null
                        ) {
                            Text(yours, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                        notes.forEach {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (canJoin || canLeave) item { MembershipButton(group, realm, isMember = canLeave, viewModel) }
                item {
                    Group {
                        GroupRow(
                            stringResource(R.string.group_settings),
                            onClick = { goTo { onNavigate(Screen.GroupSettings(groupId)) } },
                            icon = R.drawable.ic_symbol_settings,
                            end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
                        )
                    }
                }
                groupItems(subgroups, key = { "group ${it.id}" }) { it, shapes ->
                    val open = { environment.onOpenGroup(it.id, conversation) }
                    val hold = rememberHold(R.string.group_people, open)
                    GroupRow(directory.groupName(it), onClick = open, icon = R.drawable.ic_symbol_group, hold = hold, shapes = shapes)
                }
            },
        ) { environment.onOpenPerson(it, conversation) }
    }
}
