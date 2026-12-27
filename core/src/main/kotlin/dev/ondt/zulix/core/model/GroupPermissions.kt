package dev.ondt.zulix.core.model

/**
 * What a user group lets some people do, in the web app's order, with the [default] of a new group (groups.py
 * GROUP_PERMISSION_SETTINGS), which is null for those that its creator has.
 */
enum class GroupPermission(
    val apiName: String,
    val default: Role?,
    /** Whether guests may have it. */
    val allowsGuests: Boolean = false,
) {
    MANAGE("can_manage_group", null),
    MENTION("can_mention_group", Role.EVERYONE, allowsGuests = true),
    ADD_MEMBERS("can_add_members_group", null),
    REMOVE_MEMBERS("can_remove_members_group", Role.NOBODY),
    JOIN("can_join_group", Role.NOBODY),
    LEAVE("can_leave_group", Role.EVERYONE, allowsGuests = true),
}

operator fun UserGroup.get(permission: GroupPermission): GroupSetting = when (permission) {
    GroupPermission.MANAGE -> rules.canManage
    GroupPermission.MENTION -> canMention
    GroupPermission.ADD_MEMBERS -> rules.canAddMembers
    GroupPermission.REMOVE_MEMBERS -> rules.canRemoveMembers
    GroupPermission.JOIN -> rules.canJoin
    GroupPermission.LEAVE -> rules.canLeave
}

/** A group to create. The server needs at least one of [memberIds] and [subgroupIds]. It sets the [permissions] that aren't there. */
class NewGroup(
    val name: String,
    val description: String,
    val memberIds: Collection<Int>,
    val subgroupIds: Collection<Int>,
    val permissions: Map<GroupPermission, GroupSetting>,
)

/** What to change about a group. What's null, and any of the [permissions] that isn't there, stays. */
class GroupChange(
    val name: String? = null,
    val description: String? = null,
    val permissions: Map<GroupPermission, SettingChange> = emptyMap(),
) {
    val isEmpty: Boolean get() = name == null && description == null && permissions.isEmpty()
}

/** Settings of the organization that name who may do something, in the web app's order (settings_config.ts). */
enum class RealmPermission {
    INVITE,
    CREATE_INVITE_LINKS,
    CREATE_PUBLIC_CHANNELS,
    CREATE_WEB_PUBLIC_CHANNELS,
    CREATE_PRIVATE_CHANNELS,
    ADD_SUBSCRIBERS,
    MENTION_MANY,
    SET_TOPICS_POLICY,
    MANAGE_ALL_GROUPS,
    CREATE_GROUPS,
    AUTHORIZE_DIRECT_MESSAGES,
    START_DIRECT_MESSAGES,
    MOVE_BETWEEN_TOPICS,
    MOVE_BETWEEN_CHANNELS,
    RESOLVE_TOPICS,
    DELETE_ANY_MESSAGE,
    DELETE_OWN_MESSAGES,
    SET_DELETE_POLICY,
    SEE_EVERYONE,
    SUMMARIZE_TOPICS,
    CREATE_INCOMING_BOTS,
    CREATE_BOTS,
    ADD_EMOJI,
    MANAGE_BILLING,
}
