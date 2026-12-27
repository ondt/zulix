package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.GroupPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.RealmPermission
import dev.ondt.zulix.core.model.Role
import dev.ondt.zulix.core.model.SettingChange
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.get
import dev.ondt.zulix.core.model.isBelow

/*
 * What a user group may do because settings name it, as the web app lists it in a group's permissions (user_group_edit.ts,
 * group_permission_settings.ts get_assigned_permission_object).
 */

/** A [permission] that a group has. */
data class AssignedPermission<P>(
    val permission: P,
    /** The group that the setting names, if this one only has the permission as a subgroup of it. */
    val through: UserGroup?,
    /** What takes it from the group, or null if you may not do that, or it has it [through] another. */
    val removal: SettingChange?,
)

class AssignedPermissions(
    /** Only administrators may change these. */
    val realm: List<AssignedPermission<RealmPermission>>,
    /** By name, as the next one. */
    val channels: List<Pair<Channel, List<AssignedPermission<ChannelPermission>>>>,
    val groups: List<Pair<UserGroup, List<AssignedPermission<GroupPermission>>>>,
) {
    val isEmpty get() = realm.isEmpty() && channels.isEmpty() && groups.isEmpty()
}

/** All that [group] may do. With many channels and groups, it takes too long for a frame. */
fun RealmState.assignedPermissions(group: UserGroup): AssignedPermissions {
    val above = userGroups.values.filter { it.id != group.id && isBelow(userGroups, group.id, it) }.associateBy { it.id }
    val nobody = GroupSetting(setOfNotNull(userGroups.values.find { it.isSystemGroup && it.name == Role.NOBODY.groupName }?.id))

    fun <P> assigned(permission: P, setting: GroupSetting, canChange: () -> Boolean): AssignedPermission<P>? {
        if (group.id !in setting.groupIds) {
            return setting.groupIds.firstNotNullOfOrNull(above::get)?.let { AssignedPermission(permission, it, removal = null) }
        }
        val left = setting.copy(groupIds = setting.groupIds - group.id).takeUnless { it == GroupSetting.NOBODY } ?: nobody
        return AssignedPermission(permission, through = null, SettingChange(setting, left).takeIf { canChange() })
    }

    val names = String.CASE_INSENSITIVE_ORDER
    return AssignedPermissions(
        RealmPermission.entries.mapNotNull { permission ->
            settingOf(permission)?.let { assigned(permission, it) { false } }
        },
        (channels.values + otherChannels.values).sortedWith(compareBy(names, Channel::name)).map { channel ->
            channel to CHANNEL_ORDER.mapNotNull { assigned(it, channel.rules[it]) { canChoose(it, channel) } }
        }.filter { (_, permissions) -> permissions.isNotEmpty() },
        userGroups.values.filter { !it.isSystemGroup && !it.isDeactivated }.sortedWith(compareBy(names, UserGroup::name)).map { other ->
            other to GroupPermission.entries.mapNotNull { assigned(it, other[it]) { canManage(other) } }
        }.filter { (_, permissions) -> permissions.isNotEmpty() },
    )
}

/** The web app's (stream_group_permission_settings). */
private val CHANNEL_ORDER = listOf(
    ChannelPermission.SUBSCRIBE,
    ChannelPermission.ADD_SUBSCRIBERS,
    ChannelPermission.REMOVE_SUBSCRIBERS,
    ChannelPermission.POST,
    ChannelPermission.START_TOPICS,
    ChannelPermission.MOVE_WITHIN,
    ChannelPermission.MOVE_OUT,
    ChannelPermission.RESOLVE_TOPICS,
    ChannelPermission.DELETE_ANY,
    ChannelPermission.DELETE_OWN,
    ChannelPermission.ADMINISTER,
)

/** Null if the server doesn't have it. */
private fun RealmState.settingOf(permission: RealmPermission): GroupSetting? = when (permission) {
    RealmPermission.INVITE -> inviteRules.canInviteByEmail
    RealmPermission.CREATE_INVITE_LINKS -> inviteRules.canCreateLinks
    RealmPermission.CREATE_PUBLIC_CHANNELS -> newChannelRules.canCreatePublic
    RealmPermission.CREATE_WEB_PUBLIC_CHANNELS -> newChannelRules.canCreateWebPublic
    RealmPermission.CREATE_PRIVATE_CHANNELS -> newChannelRules.canCreatePrivate
    RealmPermission.ADD_SUBSCRIBERS -> messageRules.canAddSubscribers
    RealmPermission.MENTION_MANY -> messageRules.canMentionMany
    RealmPermission.SET_TOPICS_POLICY -> newChannelRules.canSetTopicsPolicy
    RealmPermission.MANAGE_ALL_GROUPS -> messageRules.canManageAllGroups
    RealmPermission.CREATE_GROUPS -> groupsRules.canCreate
    RealmPermission.AUTHORIZE_DIRECT_MESSAGES -> messageRules.directMessagePermission
    RealmPermission.START_DIRECT_MESSAGES -> messageRules.directMessageInitiators
    RealmPermission.MOVE_BETWEEN_TOPICS -> messageRules.canMoveBetweenTopics
    RealmPermission.MOVE_BETWEEN_CHANNELS -> messageRules.canMoveBetweenChannels
    RealmPermission.RESOLVE_TOPICS -> messageRules.canResolveTopics
    RealmPermission.DELETE_ANY_MESSAGE -> messageRules.canDeleteAny
    RealmPermission.DELETE_OWN_MESSAGES -> messageRules.canDeleteOwn
    RealmPermission.SET_DELETE_POLICY -> newChannelRules.canSetDeletePolicy
    RealmPermission.SEE_EVERYONE -> inviteRules.canSeeEveryone
    RealmPermission.SUMMARIZE_TOPICS -> groupsRules.canSummarizeTopics
    RealmPermission.CREATE_INCOMING_BOTS -> botRules.canCreateIncoming
    RealmPermission.CREATE_BOTS -> botRules.canCreate
    RealmPermission.ADD_EMOJI -> groupsRules.canAddEmoji
    RealmPermission.MANAGE_BILLING -> groupsRules.canManageBilling
}
