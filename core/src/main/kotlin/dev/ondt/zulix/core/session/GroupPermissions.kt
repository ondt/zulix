package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup

/*
 * What you may do about who's in user groups and channels, by the web app's rules at 13.5 (settings_data.ts, user_profile.ts). As in
 * MessagePermissions.kt, the server has the last word.
 */

/** Whether you may create user groups (settings_data.ts user_can_create_user_groups). */
val RealmState.canCreateGroups: Boolean get() = groupsRules.isInPlan && allows(groupsRules.canCreate, guests = false)

/**
 * Whether you may change [group] itself, and everything below (can_manage_user_group). Like the rest, it's the same for a
 * deactivated group. Nobody changes system groups.
 */
fun RealmState.canManage(group: UserGroup): Boolean = !group.isSystemGroup &&
    (allows(messageRules.canManageAllGroups, guests = false) || allows(group.rules.canManage, guests = false))

/** Whether you may add others to [group] (can_add_members_to_user_group). */
fun RealmState.canAddTo(group: UserGroup): Boolean =
    !group.isSystemGroup && (allows(group.rules.canAddMembers, guests = false) || canManage(group))

/** Whether you may take others out of [group] (can_remove_members_from_user_group). */
fun RealmState.canRemoveFrom(group: UserGroup): Boolean =
    !group.isSystemGroup && (allows(group.rules.canRemoveMembers, guests = false) || canManage(group))

/** Whether you may join [group], and aren't in it yet by yourself (can_join_user_group). */
fun RealmState.canJoin(group: UserGroup): Boolean =
    selfUserId !in group.members && !group.isSystemGroup && (allows(group.rules.canJoin, guests = false) || canAddTo(group))

/** Whether you may leave [group]. Whoever is in it only through another group can't (can_leave_user_group). */
fun RealmState.canLeave(group: UserGroup): Boolean =
    selfUserId in group.members && !group.isSystemGroup && (allows(group.rules.canLeave) || canRemoveFrom(group))

/** Whether [user] is a bot of yours. */
fun RealmState.isYourBot(user: User): Boolean = user.isBot && user.botOwnerId == selfUserId

/** Whether you may take [user] out of [channel], which they're in. */
fun RealmState.canUnsubscribe(user: User, channel: Channel): Boolean =
    user.id == selfUserId || isYourBot(user) || canUnsubscribeOthers(channel)

/** Whether you may subscribe [user] to [channel], which they aren't in (stream_data.ts can_subscribe_user). */
fun RealmState.canSubscribe(user: User, channel: Channel): Boolean =
    !channel.isArchived && if (user.id == selfUserId) canRead(channel) else canSubscribeOthers(channel)

/** Whether you could join [group] again by yourself right after leaving it. */
fun RealmState.canRejoin(group: UserGroup): Boolean {
    val left = group.copy(members = group.members - selfUserId)
    return withUserGroups(userGroups.put(left.id, left)).canJoin(left)
}
