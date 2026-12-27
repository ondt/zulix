package dev.ondt.zulix.ui.groups

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.ChannelChange
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupChange
import dev.ondt.zulix.core.model.GroupPermission
import dev.ondt.zulix.core.model.RealmPermission
import dev.ondt.zulix.core.model.SettingChange
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.AssignedPermission
import dev.ondt.zulix.core.session.AssignedPermissions
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.assignedPermissions
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.channelform.title
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LoadingSpinner
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupInText
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.FilteredPage
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** Takes a permission from a group, by a [change] of the setting that names it. */
internal sealed interface Removal {
    val change: SettingChange

    data class FromChannel(val channelId: Int, val permission: ChannelPermission, override val change: SettingChange) : Removal

    data class FromGroup(val groupId: Int, val permission: GroupPermission, override val change: SettingChange) : Removal
}

@HiltViewModel(assistedFactory = AssignedPermissionsViewModel.Factory::class)
class AssignedPermissionsViewModel @AssistedInject constructor(
    @Assisted private val groupId: Int,
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Int): AssignedPermissionsViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** Null until worked out. */
    val permissions: StateFlow<AssignedPermissions?> = session.state.filterNotNull()
        .distinctUntilChanged { old, new ->
            old.userGroups === new.userGroups && old.channels === new.channels && old.otherChannels === new.otherChannels &&
                old.users === new.users && old.messageRules == new.messageRules && old.newChannelRules == new.newChannelRules &&
                old.inviteRules == new.inviteRules && old.botRules == new.botRules && old.groupsRules == new.groupsRules
        }
        .mapLatest { realm -> realm.userGroups[groupId]?.let(realm::assignedPermissions) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The keys of those that are being removed. */
    internal var removing by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The list changes once the server says so in an event, so only a failure has to be told. */
    internal fun remove(key: String, removal: Removal) {
        if (key in removing) return
        removing += key
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_group_permission)
        request.close()
        request.start {
            try {
                when (removal) {
                    is Removal.FromChannel ->
                        session.api.updateChannel(
                            removal.channelId,
                            ChannelChange(permissions = mapOf(removal.permission to removal.change)),
                        )

                    is Removal.FromGroup ->
                        session.api.updateGroup(removal.groupId, GroupChange(permissions = mapOf(removal.permission to removal.change)))
                }
            } finally {
                removing -= key
            }
        }
    }
}

/**
 * What a group may do in the organization, its channels and other groups (the web app's group_permission_settings.hbs). A cross
 * takes away what you may change.
 */
@Composable
fun AssignedPermissionsScreen(
    groupId: Int,
    onBack: () -> Unit,
    viewModel: AssignedPermissionsViewModel =
        hiltViewModel<AssignedPermissionsViewModel, AssignedPermissionsViewModel.Factory> { it.create(groupId) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val group = realm.userGroups[groupId]
    if (group == null || group.isDeactivated) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val archived = stringResource(R.string.archived_mark)
    val resources = LocalResources.current
    val directory = LocalContentEnvironment.current.directory
    val rows = remember(permissions, directory, resources, archived) { permissions?.rows(resources, archived, directory::groupName) }
    val filter = remember { ListFilter() }
    val words = remember(filter.text) { filterWords(filter.text) }
    val shown = remember(rows, words) { rows?.mapValues { (_, all) -> all.filter { row -> words.all { it in row.folded } } } }
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    FilteredPage(
        filter,
        stringResource(R.string.group_assigned),
        stringResource(R.string.group_assigned_filter),
        onBack,
        instead = if (shown == null) ({ LoadingSpinner(Modifier.fillMaxSize()) }) else null,
    ) {
        for (section in Section.entries) {
            val found = shown?.get(section).orEmpty()
            if (found.isEmpty()) continue
            item(key = section, contentType = "heading") { GroupHeading(stringResource(section.title)) }
            groupItems(found, key = { it.key }, contentType = { "permission" }, modifier = { animatedRow() }) { row, shapes ->
                PermissionRow(row, shapes, isRemoving = row.key in viewModel.removing) { asked = row.key }
            }
            if (section == Section.ORGANIZATION) {
                item(key = "note", contentType = "note") { GroupNote(stringResource(R.string.group_assigned_organization_note)) }
            }
        }
        if (shown?.values.orEmpty().all { it.isEmpty() }) {
            emptyItem(isAtTop = words.isNotEmpty()) {
                if (words.isEmpty()) {
                    EmptyMessage(R.drawable.ic_symbol_shield, stringResource(R.string.group_assigned_none))
                } else {
                    NoMatches()
                }
            }
        }
    }
    // Gone if someone else has removed it, or if you may no longer do that.
    val row = asked?.let { key -> rows?.values?.firstNotNullOfOrNull { all -> all.find { it.key == key } } } ?: return
    val removal = row.removal ?: return
    QuestionDialog(
        Question.REMOVE_GROUP_PERMISSION,
        stringResource(R.string.group_assigned_remove_title, NAME, stringResource(row.title)),
        stringResource(R.string.profile_remove),
        onConfirm = {
            asked = null
            viewModel.remove(row.key, removal)
        },
        onDismiss = { asked = null },
        titleNames = listOf(groupInText(group)),
    ) { row.place?.let { TextWithNames(AnnotatedString(stringResource(R.string.group_assigned_in, NAME)), listOf(it)) } }
}

private enum class Section(@param:StringRes val title: Int) {
    ORGANIZATION(R.string.group_assigned_organization),
    CHANNELS(R.string.group_assigned_channels),
    GROUPS(R.string.group_assigned_groups),
}

private class PermissionLine(
    val key: String,
    @param:StringRes val title: Int,
    /** The channel or group whose permission it is, or null for the organization's. */
    val place: NameInText?,
    val through: UserGroup?,
    val removal: Removal?,
    /** What the filter finds it by. */
    val folded: String,
)

private fun AssignedPermissions.rows(
    resources: Resources,
    archived: String,
    groupName: (UserGroup) -> String,
): Map<Section, List<PermissionLine>> {
    fun <P : Enum<P>> line(
        one: AssignedPermission<P>,
        title: Int,
        where: String,
        place: NameInText?,
        removal: (SettingChange) -> Removal?,
    ) = PermissionLine(
        "$where ${one.permission.name}",
        title,
        place,
        one.through,
        one.removal?.let(removal),
        "${resources.getString(title)} ${place?.text?.text.orEmpty()}".folded(),
    )
    return mapOf(
        Section.ORGANIZATION to realm.map { line(it, it.permission.title, "realm", place = null) { null } },
        Section.CHANNELS to channels.flatMap { (channel, permissions) ->
            val place = channelInText(channel, archived)
            permissions.map { one ->
                line(one, one.permission.title, "channel ${channel.id}", place) { Removal.FromChannel(channel.id, one.permission, it) }
            }
        },
        Section.GROUPS to groups.flatMap { (group, permissions) ->
            val place = NameInText(AnnotatedString(groupName(group)), HasSheet.Group(group.id))
            permissions.map { one ->
                line(one, one.permission.title, "group ${group.id}", place) { Removal.FromGroup(group.id, one.permission, it) }
            }
        },
    )
}

@Composable
private fun PermissionRow(row: PermissionLine, shapes: ListItemShapes, isRemoving: Boolean, onRemove: () -> Unit) {
    val hold = rememberHold(row.place?.held)
    val title = stringResource(row.title)
    GroupRow(
        onClick = hold?.onHold,
        hold = hold,
        shapes = shapes,
        below = if (row.place == null && row.through == null) {
            null
        } else {
            {
                Column {
                    row.place?.let { TextWithNames(AnnotatedString(stringResource(R.string.group_assigned_in, NAME)), listOf(it)) }
                    row.through?.let {
                        TextWithNames(AnnotatedString(stringResource(R.string.group_assigned_through, NAME)), listOf(groupInText(it)))
                    }
                }
            }
        },
        buttons = if (row.removal == null) {
            null
        } else {
            {
                val label = stringResource(R.string.remove_person, title)
                AppIconButton(R.drawable.ic_symbol_close, label, onRemove, enabled = !isRemoving)
            }
        },
    ) { Text(title) }
}

@get:StringRes
private val RealmPermission.title
    get() = when (this) {
        RealmPermission.INVITE -> R.string.realm_can_invite
        RealmPermission.CREATE_INVITE_LINKS -> R.string.realm_can_create_links
        RealmPermission.CREATE_PUBLIC_CHANNELS -> R.string.realm_can_create_public
        RealmPermission.CREATE_WEB_PUBLIC_CHANNELS -> R.string.realm_can_create_web_public
        RealmPermission.CREATE_PRIVATE_CHANNELS -> R.string.realm_can_create_private
        RealmPermission.ADD_SUBSCRIBERS -> R.string.realm_can_add_subscribers
        RealmPermission.MENTION_MANY -> R.string.realm_can_mention_many
        RealmPermission.SET_TOPICS_POLICY -> R.string.realm_can_set_topics_policy
        RealmPermission.MANAGE_ALL_GROUPS -> R.string.realm_can_manage_groups
        RealmPermission.CREATE_GROUPS -> R.string.realm_can_create_groups
        RealmPermission.AUTHORIZE_DIRECT_MESSAGES -> R.string.realm_can_authorize_direct
        RealmPermission.START_DIRECT_MESSAGES -> R.string.realm_can_start_direct
        RealmPermission.MOVE_BETWEEN_TOPICS -> R.string.realm_can_move_topics
        RealmPermission.MOVE_BETWEEN_CHANNELS -> R.string.realm_can_move_channels
        RealmPermission.RESOLVE_TOPICS -> R.string.realm_can_resolve
        RealmPermission.DELETE_ANY_MESSAGE -> R.string.realm_can_delete_any
        RealmPermission.DELETE_OWN_MESSAGES -> R.string.realm_can_delete_own
        RealmPermission.SET_DELETE_POLICY -> R.string.realm_can_set_delete_policy
        RealmPermission.SEE_EVERYONE -> R.string.realm_can_see_everyone
        RealmPermission.SUMMARIZE_TOPICS -> R.string.realm_can_summarize
        RealmPermission.CREATE_INCOMING_BOTS -> R.string.realm_can_create_incoming_bots
        RealmPermission.CREATE_BOTS -> R.string.realm_can_create_bots
        RealmPermission.ADD_EMOJI -> R.string.realm_can_add_emoji
        RealmPermission.MANAGE_BILLING -> R.string.realm_can_manage_billing
    }
