package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/**
 * A group of people that a message can mention, as the server lists it in realm_user_groups.
 * [members] are its direct members; people in its subgroups are members too (see [isUserInGroup]).
 * System groups (role:everyone and the rest) are groups like any other here.
 */
@Serializable
data class UserGroup(
    val id: Int,
    val name: String,
    val members: Set<Int>,
    val directSubgroupIds: Set<Int>,
    /** A deactivated group can't be used any more, but old messages still mention it. */
    val isDeactivated: Boolean = false,
    val isSystemGroup: Boolean = false,
    /** Who may mention it with a notification. Anyone may mention it silently. */
    val canMention: GroupSetting = GroupSetting.NOBODY,
    /** Plain text, and may be empty. */
    val description: String = "",
    val rules: GroupRules = GroupRules(),
)

/** Who may change who's in a [UserGroup]. */
@Serializable
data class GroupRules(
    /** Who may do all of the below, and change the group itself. */
    val canManage: GroupSetting = GroupSetting.NOBODY,
    val canAddMembers: GroupSetting = GroupSetting.NOBODY,
    val canRemoveMembers: GroupSetting = GroupSetting.NOBODY,
    val canJoin: GroupSetting = GroupSetting.NOBODY,
    val canLeave: GroupSetting = GroupSetting.NOBODY,
) {
    internal fun without(userId: Int) = GroupRules(
        canManage = canManage.without(userId),
        canAddMembers = canAddMembers.without(userId),
        canRemoveMembers = canRemoveMembers.without(userId),
        canJoin = canJoin.without(userId),
        canLeave = canLeave.without(userId),
    )
}

/**
 * Whether [userId] is in the group [groupId]: a direct member of it, or of any of its subgroups
 * at any depth. As the web app decides it (user_groups.ts is_user_in_group and
 * get_recursive_subgroups): a deactivated or system group counts like any other, a group we don't
 * know has nobody in it, and if a subgroup anywhere below is unknown, only direct members count.
 * A cycle of subgroups ends where it comes back to a group already seen.
 */
fun isUserInGroup(groups: Map<Int, UserGroup>, groupId: Int, userId: Int): Boolean {
    val group = groups[groupId] ?: return false
    if (userId in group.members) return true
    val subgroups = recursiveSubgroups(groups, group) ?: return false
    return subgroups.any { userId in it.members }
}

/** The IDs of every group [userId] is in, by [isUserInGroup]. */
fun groupIdsOf(groups: Map<Int, UserGroup>, userId: Int): Set<Int> = groups.keys.filterTo(HashSet()) { isUserInGroup(groups, it, userId) }

/** How many people are in [group], by its members and those of its subgroups. */
fun memberCount(groups: Map<Int, UserGroup>, group: UserGroup): Int = allMembers(groups, group).size

/** The members of [group] and of every group below it. */
fun allMembers(groups: Map<Int, UserGroup>, group: UserGroup): Set<Int> =
    recursiveSubgroups(groups, group).orEmpty().flatMapTo(HashSet(group.members)) { it.members }

/** Every group below [group], each once, or null if one of them is unknown. */
private fun recursiveSubgroups(groups: Map<Int, UserGroup>, group: UserGroup): Collection<UserGroup>? {
    val found = LinkedHashMap<Int, UserGroup>()
    val pending = ArrayDeque(group.directSubgroupIds)
    while (pending.isNotEmpty()) {
        val id = pending.removeFirst()
        if (id in found) continue
        val subgroup = groups[id] ?: return null
        found[id] = subgroup
        pending.addAll(subgroup.directSubgroupIds)
    }
    return found.values
}
