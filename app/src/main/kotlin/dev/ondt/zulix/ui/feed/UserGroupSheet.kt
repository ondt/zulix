package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.Presence
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.coroutines.flow.Flow
import java.text.Collator

/**
 * A user group, from its mention in [conversation], with what the web app's popover says of it (user_group_popover.ts): the groups
 * right in it, and then the people who are in it themselves. A tap on either opens it as the next step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UserGroupSheet(
    groupId: Int,
    conversation: Conversation?,
    realm: RealmState,
    presence: Flow<Presence?>,
    onDismiss: () -> Unit,
) {
    val group = realm.userGroups[groupId]
    if (group == null) {
        // Deleted while it was open.
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val directory = LocalContentEnvironment.current.directory
    val current = presence.collectAsStateWithLifecycle(null)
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
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = name) {
        val environment = LocalContentEnvironment.current
        SheetTitle(AnnotatedString(name), start = { AppIcon(R.drawable.ic_symbol_group) })
        PeopleList(
            members,
            realm,
            presenceOf = presenceOf,
            above = {
                item {
                    Column(Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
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
                        notes.forEach {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(subgroups, key = { "group ${it.id}" }) {
                    val open = { environment.onOpenGroup(it.id, conversation) }
                    val hold = rememberHold(R.string.group_people, open)
                    PlainRow(directory.groupName(it), open, icon = R.drawable.ic_symbol_group, hold = hold)
                }
            },
        ) { environment.onOpenPerson(it, conversation) }
    }
}
