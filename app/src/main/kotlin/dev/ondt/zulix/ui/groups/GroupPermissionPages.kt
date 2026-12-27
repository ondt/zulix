package dev.ondt.zulix.ui.groups

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.GroupPermission
import dev.ondt.zulix.core.model.GroupSetting
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.settings.ListPage
import dev.ondt.zulix.ui.whocan.WhoCanPage
import dev.ondt.zulix.ui.whocan.WhoCanRow
import dev.ondt.zulix.ui.whocan.WhoElseCanPage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// The pages with who may do what in a user group: the new one, or the one with the ID they get.

@HiltViewModel(assistedFactory = GroupFormViewModel.Factory::class)
class GroupFormViewModel @AssistedInject constructor(
    @Assisted groupId: Int?,
    shown: ShownLogin,
    newForms: NewGroupForms,
    settingsForms: GroupSettingsForms,
    states: HomeStates,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Int?): GroupFormViewModel
    }

    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val form: GroupForm = if (groupId == null) {
        newForms.of(login.account)
    } else {
        settingsForms.of(login.account, groupId).also { form -> viewModelScope.launch { form.follow(realm) } }
    }

    /** Everyone, worked out ahead. */
    val choices = states.picker(login)
}

@Composable
private fun groupFormViewModel(groupId: Int?): GroupFormViewModel =
    hiltViewModel<GroupFormViewModel, GroupFormViewModel.Factory> { it.create(groupId) }

/** Goes [back][onBack] if there's no group with [groupId] anymore. Null stands for the new one. */
@Composable
private fun isGone(groupId: Int?, realm: RealmState, onBack: () -> Unit): Boolean {
    val isGone = groupId != null && groupId !in realm.userGroups
    LaunchedEffect(isGone) { if (isGone) onBack() }
    return isGone
}

@Composable
fun GroupPermissionsScreen(
    groupId: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: GroupFormViewModel = groupFormViewModel(groupId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(groupId, realm, onBack)) return
    ListPage(stringResource(R.string.group_permissions), onBack, isOfForm = true) {
        item(key = "rows") {
            Group {
                for (permission in GroupPermission.entries) {
                    WhoCanRow(
                        stringResource(permission.title),
                        viewModel.form.setting(permission, realm),
                        permission.allowsGuests,
                        realm,
                        onOpen = { onNavigate(Screen.GroupWhoCan(permission, groupId)) },
                    )
                }
            }
        }
    }
}

@get:StringRes
internal val GroupPermission.title
    get() = when (this) {
        GroupPermission.MANAGE -> R.string.who_can_administer
        GroupPermission.MENTION -> R.string.group_who_can_mention
        GroupPermission.ADD_MEMBERS -> R.string.group_who_can_add
        GroupPermission.REMOVE_MEMBERS -> R.string.group_who_can_remove
        GroupPermission.JOIN -> R.string.group_who_can_join
        GroupPermission.LEAVE -> R.string.group_who_can_leave
    }

/** Chooses who has [permission], or only shows it. */
@Composable
fun GroupWhoCanScreen(
    permission: GroupPermission,
    groupId: Int?,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: GroupFormViewModel = groupFormViewModel(groupId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(groupId, realm, onBack)) return
    val change = { setting: GroupSetting -> viewModel.form.choose(permission, setting, realm) }
    WhoCanPage(
        stringResource(permission.title),
        viewModel.form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        change.takeIf { viewModel.form.canChoose(realm) },
        onAdd = { onNavigate(Screen.GroupWhoElseCan(permission, groupId)) },
        onBack,
        note = { WhoElse(permission) { onNavigate(Screen.GroupWhoCan(it, groupId)) } },
    )
}

/** Who else may do it whatever is chosen (settings_data.ts), as "Nobody" alone would be wrong. */
@Composable
private fun WhoElse(permission: GroupPermission, onOpen: (GroupPermission) -> Unit) = when (permission) {
    GroupPermission.MENTION -> Unit
    GroupPermission.MANAGE -> GroupNote(stringResource(R.string.who_can_note_organization))
    GroupPermission.ADD_MEMBERS, GroupPermission.REMOVE_MEMBERS -> GroupNote(stringResource(R.string.group_who_can_note_both))
    GroupPermission.JOIN -> LinkedNote(R.string.group_who_can_note_join, GroupPermission.ADD_MEMBERS, onOpen)
    GroupPermission.LEAVE -> LinkedNote(R.string.group_who_can_note_leave, GroupPermission.REMOVE_MEMBERS, onOpen)
}

@Composable
private fun LinkedNote(@StringRes text: Int, others: GroupPermission, onOpen: (GroupPermission) -> Unit) =
    GroupNote(stringResource(text), stringResource(others.title)) { onOpen(others) }

/** Adds someone to those who have [permission]. */
@Composable
fun GroupWhoElseCanScreen(
    permission: GroupPermission,
    groupId: Int?,
    onBack: () -> Unit,
    viewModel: GroupFormViewModel = groupFormViewModel(groupId),
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    if (isGone(groupId, realm, onBack)) return
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    WhoElseCanPage(
        viewModel.form.setting(permission, realm),
        permission.allowsGuests,
        realm,
        choices?.people,
        { viewModel.form.choose(permission, it, realm) },
        onBack,
    )
}
