package dev.ondt.zulix.ui.groups

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.ActivityRetainedSavedState
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.core.model.GroupChange
import dev.ondt.zulix.core.model.GroupPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.model.NewGroup
import dev.ondt.zulix.core.model.SettingChange
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.canBeSubgroup
import dev.ondt.zulix.core.model.get
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canManage
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.ui.components.AccountForms
import dev.ondt.zulix.ui.components.FollowingField
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.members.AddedPeople
import dev.ondt.zulix.ui.whocan.settingOf
import dev.ondt.zulix.ui.whocan.simplified
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** What's chosen for a user group, a new one or one that exists, on all pages that ask for it. */
@Stable
interface GroupForm {
    val name: TextFieldState
    val description: TextFieldState

    fun setting(permission: GroupPermission, realm: RealmState): GroupSetting

    fun choose(permission: GroupPermission, setting: GroupSetting, realm: RealmState)

    /** Whether you may [choose] any of them. */
    fun canChoose(realm: RealmState): Boolean

    /** How many of the permissions were changed. */
    fun countChanged(realm: RealmState): Int
}

/**
 * What's filled in for a new group. It outlives the pages of the form: [NewGroupForms] has it.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class NewGroupForm internal constructor(private val selfUserId: Int, saved: Saved?) : GroupForm {
    @Serializable
    class Saved(
        val name: String,
        val description: String,
        val permissions: Map<GroupPermission, GroupSetting>,
        val members: AddedPeople.Saved,
    )

    override val name = TextFieldState(saved?.name.orEmpty())
    override val description = TextFieldState(saved?.description.orEmpty())

    /** Only those you changed, so that the server sets the rest. */
    private var permissions by mutableStateOf(saved?.permissions.orEmpty())

    val members = AddedPeople(selfUserId, listOf(Added.Person(selfUserId)), saved?.members, keepsGroups = true)

    /** Whether leaving it would lose anything that takes effort. */
    val hasWork: Boolean
        get() = name.text.isNotBlank() || description.text.isNotBlank() || permissions.isNotEmpty() || members.hasChanged

    internal fun save() = Saved(name.text.toString(), description.text.toString(), permissions, members.save())

    override fun setting(permission: GroupPermission, realm: RealmState) = permissions[permission] ?: default(permission, realm)

    private fun default(permission: GroupPermission, realm: RealmState) =
        permission.default?.let(realm::settingOf) ?: GroupSetting(userIds = setOf(selfUserId))

    override fun choose(permission: GroupPermission, setting: GroupSetting, realm: RealmState) {
        permissions = if (setting == default(permission, realm)) permissions - permission else permissions + (permission to setting)
    }

    override fun canChoose(realm: RealmState) = true

    override fun countChanged(realm: RealmState) = permissions.size

    internal fun group(realm: RealmState, memberIds: List<Int>, subgroupIds: List<Int>) = NewGroup(
        name.text.trim().toString(),
        description.text.trim().toString(),
        memberIds,
        subgroupIds,
        permissions.mapValues { (permission, setting) -> setting.simplified(permission.allowsGuests, realm) },
    )
}

/** Those of the added groups that can still be in [group], or in a new one without it. */
internal fun AddedPeople.subgroupIds(realm: RealmState, group: UserGroup? = null): List<Int> = groupIds.filter { id ->
    val added = realm.userGroups[id] ?: return@filter false
    if (group == null) !added.isDeactivated else canBeSubgroup(realm.userGroups, added, group)
}

@ActivityRetainedScoped
class NewGroupForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) :
    AccountForms<NewGroupForm, NewGroupForm.Saved>(
        saved,
        "new groups",
        NewGroupForm.Saved.serializer(),
        make = { userId, _, form -> NewGroupForm(userId, form) },
        save = NewGroupForm::save,
    )

/**
 * What you changed about a group but haven't saved, on all pages of its settings. The rest is as the group has it, so it follows
 * whatever others change meanwhile. A field that you haven't typed in follows too.
 *
 * What's typed stays in the app: never put it in a log.
 */
@Stable
class GroupSettingsForm internal constructor(private val groupId: Int, saved: Saved?) : GroupForm {
    @Serializable
    class Saved(
        val name: FollowingField.Saved?,
        val description: FollowingField.Saved?,
        val permissions: Map<GroupPermission, GroupSetting>,
    )

    private val nameField = FollowingField(saved?.name)
    private val descriptionField = FollowingField(saved?.description)
    override val name get() = nameField.state
    override val description get() = descriptionField.state

    /** Only those you changed. */
    private var permissions by mutableStateOf(saved?.permissions.orEmpty())

    internal fun save() = Saved(nameField.save(), descriptionField.save(), permissions)

    /** Puts what the group has into the fields. */
    internal fun follow(group: UserGroup) = Snapshot.withMutableSnapshot {
        nameField.follow(group.name)
        descriptionField.follow(group.description)
    }

    internal suspend fun follow(states: Flow<RealmState?>) = states.mapNotNull { it?.group() }.distinctUntilChanged().collect(::follow)

    private fun RealmState.group() = userGroups[groupId]

    override fun setting(permission: GroupPermission, realm: RealmState): GroupSetting =
        permissions[permission] ?: realm.group()?.get(permission) ?: GroupSetting.NOBODY

    override fun choose(permission: GroupPermission, setting: GroupSetting, realm: RealmState) {
        val now = realm.group()?.get(permission)
        permissions = if (setting == now) permissions - permission else permissions + (permission to setting)
    }

    override fun canChoose(realm: RealmState) = realm.group()?.let(realm::canManage) == true

    override fun countChanged(realm: RealmState) = changes(realm).permissions.size

    /** What's left to save, after whatever others changed. */
    internal fun changes(realm: RealmState): GroupChange {
        val group = realm.group()?.takeIf(realm::canManage) ?: return GroupChange()
        return GroupChange(
            name = name.text.trim().toString().takeIf { nameField.isChanged && it != group.name },
            description = description.text.trim().toString().takeIf { descriptionField.isChanged && it != group.description },
            permissions = permissions.mapValues { (permission, setting) -> setting.simplified(permission.allowsGuests, realm) }
                .filter { (permission, setting) -> setting != group[permission] }
                .mapValues { (permission, setting) -> SettingChange(group[permission], setting) },
        )
    }
}

@ActivityRetainedScoped
class GroupSettingsForms @Inject constructor(@ActivityRetainedSavedState saved: SavedStateHandle) :
    AccountForms<GroupSettingsForm, GroupSettingsForm.Saved>(
        saved,
        "group settings",
        GroupSettingsForm.Saved.serializer(),
        make = { _, kind, form -> GroupSettingsForm(kind.toInt(), form) },
        save = GroupSettingsForm::save,
    ) {
    fun of(account: Account, groupId: Int) = of(account, "$groupId")
}
