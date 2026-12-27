package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.GroupRules
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.groupIdsOf
import dev.ondt.zulix.core.model.isUserInGroup
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UserGroupsTest {
    private val me = 5

    private fun group(
        id: Int,
        members: Set<Int> = emptySet(),
        subgroups: Set<Int> = emptySet(),
        deactivated: Boolean = false,
        system: Boolean = false,
    ) = UserGroup(id, "g$id", members, subgroups, deactivated, system)

    private fun groups(vararg groups: UserGroup) = groups.associateBy { it.id }

    // region Membership, as the web app's user_groups.ts is_user_in_group

    @Test fun directMembersAreIn() {
        val groups = groups(group(1, members = setOf(me, 8)), group(2, members = setOf(8)))
        assertTrue(isUserInGroup(groups, 1, me))
        assertFalse(isUserInGroup(groups, 2, me))
        assertEquals(setOf(1), groupIdsOf(groups, me))
    }

    @Test fun membersOfSubgroupsAtAnyDepthAreIn() {
        val groups = groups(
            group(1, subgroups = setOf(2)),
            group(2, members = setOf(8), subgroups = setOf(3, 4)),
            group(3),
            group(4, subgroups = setOf(5)),
            group(5, members = setOf(me)),
            group(6, members = setOf(8), subgroups = setOf(3)),
        )
        assertEquals(setOf(1, 2, 4, 5), groupIdsOf(groups, me))
        assertEquals(setOf(1, 2, 6), groupIdsOf(groups, 8))
    }

    @Test fun cyclesOfSubgroupsEnd() {
        val groups = groups(
            group(1, subgroups = setOf(2)),
            group(2, subgroups = setOf(3)),
            group(3, subgroups = setOf(1)),
            group(4, subgroups = setOf(4)),
            group(5, members = setOf(me), subgroups = setOf(6)),
            group(6, subgroups = setOf(5)),
        )
        assertFalse(isUserInGroup(groups, 1, me))
        assertFalse(isUserInGroup(groups, 4, me))
        assertTrue(isUserInGroup(groups, 6, me))
        assertEquals(setOf(5, 6), groupIdsOf(groups, me))
        // With you in one of them, you're in every group of the cycle.
        val joined = groups + (2 to group(2, members = setOf(me), subgroups = setOf(3)))
        assertEquals(setOf(1, 2, 3, 5, 6), groupIdsOf(joined, me))
    }

    @Test fun deactivatedAndSystemGroupsCountLikeAnyOther() {
        val groups = groups(
            group(1, members = setOf(me), deactivated = true),
            group(2, subgroups = setOf(1)),
            group(3, subgroups = setOf(2), deactivated = true),
            group(4, members = setOf(me), system = true),
            group(5, subgroups = setOf(4), system = true),
        )
        assertEquals(setOf(1, 2, 3, 4, 5), groupIdsOf(groups, me))
    }

    @Test fun anUnknownGroupHasNobodyAndAnUnknownSubgroupLeavesOnlyDirectMembers() {
        val groups = groups(
            group(1, members = setOf(8), subgroups = setOf(2, 99)),
            group(2, members = setOf(me)),
            group(3, members = setOf(me), subgroups = setOf(99)),
            group(4, subgroups = setOf(1)),
        )
        assertFalse(isUserInGroup(groups, 42, me))
        // The web app's get_recursive_subgroups gives up on an unknown subgroup.
        assertFalse(isUserInGroup(groups, 1, me))
        assertFalse(isUserInGroup(groups, 4, me))
        assertTrue(isUserInGroup(groups, 1, 8))
        assertTrue(isUserInGroup(groups, 3, me))
        assertEquals(setOf(2, 3), groupIdsOf(groups, me))
    }

    // endregion

    // region Register and events

    private fun test(moreState: String, body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply { this.moreState = moreState }
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session) { runCurrent() }.body()
    }

    private class Fixture(val server: FakeServer, val session: ZulipSession, val settle: () -> Unit) {
        val state get() = session.state.value!!
        fun push(event: String) {
            server.push(event)
            settle()
        }
    }

    private val registered = ""","realm_user_groups":[
        {"name":"role:members","members":[5,8],"direct_subgroup_ids":[],"id":10,"is_system_group":true,"description":"",
         "creator_id":null,"date_created":null,"can_add_members_group":10,"can_join_group":10,"can_leave_group":10,
         "can_manage_group":10,"can_mention_group":10,"can_remove_members_group":10,"deactivated":false},
        {"name":"backend","members":[8],"direct_subgroup_ids":[12],"id":11,"is_system_group":false,"description":"",
         "creator_id":5,"date_created":1717484476,"can_mention_group":{"direct_members":[5],"direct_subgroups":[]},
         "deactivated":false},
        {"name":"db","members":[5],"direct_subgroup_ids":[],"id":12,"is_system_group":false,"deactivated":true},
        {"name":"design","members":[8],"direct_subgroup_ids":[],"id":13,"is_system_group":false,"deactivated":false}]"""

    @Test fun registerAsksForGroupsAndTheirEvents() = test(registered) {
        val register = server.requests.first { it.first == "POST register" }.second
        assertTrue("\"realm_user_groups\"" in register.getValue("fetch_event_types"))
        assertTrue("\"user_group\"" in register.getValue("event_types"))
        assertTrue("\"include_deactivated_groups\":true" in register.getValue("client_capabilities"))
        assertEquals(setOf(10, 11, 12, 13), state.userGroups.keys)
        val members = GroupSetting(groupIds = setOf(10))
        assertEquals(
            UserGroup(
                10,
                "role:members",
                setOf(5, 8),
                emptySet(),
                isDeactivated = false,
                isSystemGroup = true,
                canMention = members,
                rules = GroupRules(canManage = members, canAddMembers = members, canRemoveMembers = members, canJoin = members, canLeave = members),
            ),
            state.userGroups[10],
        )
        assertEquals(
            UserGroup(
                11, "backend", setOf(8), setOf(12), isDeactivated = false, isSystemGroup = false, canMention = GroupSetting(userIds = setOf(5)),
                creatorId = 5, createdAt = 1717484476,
            ),
            state.userGroups[11],
        )
        assertEquals(UserGroup(12, "db", setOf(5), emptySet(), isDeactivated = true, isSystemGroup = false), state.userGroups[12])
        // You're in db, deactivated or not, so in backend through it.
        assertEquals(setOf(10, 11, 12), state.selfGroupIds)
    }

    @Test fun groupsComeAndGo() = test(registered) {
        push(
            """{"type":"user_group","op":"add","group":{"name":"ops","members":[5],"direct_subgroup_ids":[],"id":14,
            "is_system_group":false,"description":"","creator_id":9,"date_created":1717484476,"can_add_members_group":16,
            "can_join_group":16,"can_leave_group":15,"can_manage_group":16,"can_mention_group":11,"can_remove_members_group":16}}""",
        )
        assertEquals("ops", state.userGroups.getValue(14).name)
        assertTrue(14 in state.selfGroupIds)
        push("""{"type":"user_group","op":"remove","group_id":14}""")
        assertFalse(14 in state.userGroups)
        assertFalse(14 in state.selfGroupIds)
    }

    @Test fun updatesKeepNameAndDeactivation() = test(registered) {
        push("""{"type":"user_group","op":"update","group_id":13,"data":{"name":"product design"}}""")
        push("""{"type":"user_group","op":"update","group_id":13,"data":{"description":"Pixels"}}""")
        push("""{"type":"user_group","op":"update","group_id":12,"data":{"deactivated":false}}""")
        push("""{"type":"user_group","op":"update","group_id":11,"data":{"deactivated":true}}""")
        push("""{"type":"user_group","op":"update","group_id":99,"data":{"name":"nobody knows"}}""")
        assertEquals("product design", state.userGroups.getValue(13).name)
        assertFalse(state.userGroups.getValue(12).isDeactivated)
        assertTrue(state.userGroups.getValue(11).isDeactivated)
        assertEquals(setOf(10, 11, 12), state.selfGroupIds)
    }

    @Test fun membersComeAndGo() = test(registered) {
        push("""{"type":"user_group","op":"add_members","group_id":13,"user_ids":[5,9]}""")
        assertEquals(setOf(8, 5, 9), state.userGroups.getValue(13).members)
        assertTrue(13 in state.selfGroupIds)
        push("""{"type":"user_group","op":"remove_members","group_id":13,"user_ids":[5]}""")
        assertEquals(setOf(8, 9), state.userGroups.getValue(13).members)
        assertFalse(13 in state.selfGroupIds)
        // Leaving db takes you out of backend too.
        push("""{"type":"user_group","op":"remove_members","group_id":12,"user_ids":[5]}""")
        assertEquals(setOf(10), state.selfGroupIds)
        push("""{"type":"user_group","op":"add_members","group_id":99,"user_ids":[5]}""")
        assertEquals(setOf(10), state.selfGroupIds)
    }

    @Test fun subgroupsComeAndGo() = test(registered) {
        push("""{"type":"user_group","op":"add_subgroups","group_id":13,"direct_subgroup_ids":[11]}""")
        assertEquals(setOf(11), state.userGroups.getValue(13).directSubgroupIds)
        assertEquals(setOf(10, 11, 12, 13), state.selfGroupIds)
        push("""{"type":"user_group","op":"remove_subgroups","group_id":11,"direct_subgroup_ids":[12]}""")
        assertEquals(emptySet<Int>(), state.userGroups.getValue(11).directSubgroupIds)
        assertEquals(setOf(10, 12), state.selfGroupIds)
        // A cycle doesn't stop anything.
        push("""{"type":"user_group","op":"add_subgroups","group_id":11,"direct_subgroup_ids":[13,12]}""")
        assertEquals(setOf(10, 11, 12, 13), state.selfGroupIds)
    }

    @Test fun aDeactivatedUserLeavesEveryGroup() = test(registered) {
        push("""{"type":"realm_user","op":"update","person":{"user_id":8,"is_active":false}}""")
        assertTrue(state.userGroups.values.none { 8 in it.members })
        assertEquals(setOf(5), state.userGroups.getValue(10).members)
    }

    // endregion
}
