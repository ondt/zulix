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
    /** Null for a system group, or if whoever it was is gone. */
    val creatorId: Int? = null,
    /** In seconds since 1970, or null if it isn't known. */
    val createdAt: Long? = null,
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

/** What the organization lets people do with groups, and the rest of its settings that only matter for what a group may do. */
@Serializable
data class GroupsRules(
    val canCreate: GroupSetting = GroupSetting.NOBODY,
    /** Some plans of Zulip Cloud have no groups. */
    val isInPlan: Boolean = true,
    val canManageBilling: GroupSetting = GroupSetting.NOBODY,
    val canSummarizeTopics: GroupSetting = GroupSetting.NOBODY,
    val canAddEmoji: GroupSetting = GroupSetting.NOBODY,
)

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

/** Whether the group with [id] is anywhere below [group]. */
fun isBelow(groups: Map<Int, UserGroup>, id: Int, group: UserGroup): Boolean =
    recursiveSubgroups(groups, group).orEmpty().any { it.id == id }

/**
 * Whether [candidate] can become a direct subgroup of [group] (user_groups.ts check_group_can_be_subgroup). Groups never contain
 * themselves, at any depth.
 */
fun canBeSubgroup(groups: Map<Int, UserGroup>, candidate: UserGroup, group: UserGroup): Boolean =
    !candidate.isDeactivated && candidate.id != group.id && candidate.id !in group.directSubgroupIds &&
        !isBelow(groups, group.id, candidate)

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
