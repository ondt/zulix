package dev.ondt.zulix.ui.groups

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.GroupInUseException
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.memberCount
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canManage
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.channel.CreatedBy
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.TextWithLink
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupInText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel(assistedFactory = GroupSettingsViewModel.Factory::class)
class GroupSettingsViewModel @AssistedInject constructor(
    @Assisted private val groupId: Int,
    shown: ShownLogin,
    private val forms: GroupSettingsForms,
    failures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Int): GroupSettingsViewModel
    }

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val form = forms.of(login.account, groupId)
    val saving = failures.request(viewModelScope, session, R.string.unseen_group_settings)

    /** Of deactivating the group. */
    val deactivating = failures.request(viewModelScope, session, R.string.unseen_group_settings)
    val reactivating = failures.request(viewModelScope, session, R.string.unseen_group_settings)

    /** You wanted to save it without a name. */
    var wasNameMissing by mutableStateOf(false)
        private set

    init {
        // For the first frame.
        realm.value?.userGroups?.get(groupId)?.let(form::follow)
        viewModelScope.launch { form.follow(realm) }
    }

    fun hasName(): Boolean = form.name.text.isNotBlank().also { wasNameMissing = !it }

    fun save() {
        saving.reset()
        saving.start {
            val change = session.state.value?.let(form::changes) ?: return@start
            if (!change.isEmpty) session.api.updateGroup(groupId, change)
        }
    }

    fun deactivate() = deactivating.start { session.api.deactivateGroup(groupId) }

    fun reactivate() {
        reactivating.reset()
        reactivating.start { session.api.reactivateGroup(groupId) }
    }

    override fun onCleared() {
        // If it fails after this, it's all still there when the settings open again.
        if (!saving.isRunning) forms.drop(form)
    }
}

/** The settings of a user group (the web app's user_group_settings.hbs), to read only for who may not change them. */
@Composable
fun GroupSettingsScreen(
    groupId: Int,
    onClose: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: GroupSettingsViewModel = hiltViewModel<GroupSettingsViewModel, GroupSettingsViewModel.Factory> { it.create(groupId) },
) {
    LaunchedEffect(viewModel.saving.isDone) { if (viewModel.saving.isDone) onClose() }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val group = realm.userGroups[groupId]
    if (group == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val focusManager = LocalFocusManager.current
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    if (realm.canManage(group)) {
        EditableSettings(group, realm, viewModel, onClose, open)
    } else {
        FormPage(stringResource(R.string.group_settings), action = null, canConfirm = false, isBusy = false, null, {}, onClose) {
            Column {
                val note = if (group.isSystemGroup) R.string.group_settings_role else R.string.group_settings_read_only
                GroupNote(stringResource(note))
                if (group.isDeactivated) GroupNote(stringResource(R.string.group_settings_deactivated))
                Group {
                    val name = LocalContentEnvironment.current.directory.groupName(group)
                    GroupRow(stringResource(R.string.group_name), summary = name)
                    if (group.description.isNotEmpty()) {
                        GroupRow(stringResource(R.string.group_description), summary = group.description)
                    }
                }
                Pages(group, realm, viewModel.form, isEnabled = true, open)
                Facts(group, realm)
            }
        }
    }
}

@Composable
private fun EditableSettings(
    group: UserGroup,
    realm: RealmState,
    viewModel: GroupSettingsViewModel,
    onClose: () -> Unit,
    onNavigate: (Screen) -> Unit,
) {
    val form = viewModel.form
    val saving = viewModel.saving
    val isBusy = saving.isRunning || saving.isDone
    val nameFocus = remember { FocusRequester() }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    // While it's being saved, leaving doesn't stop that.
    val asksFirst = !isBusy && !form.changes(realm).isEmpty
    BackHandler(asksFirst) { asksToLeave = true }
    val problem = if (isBusy) null else nameProblem(form, realm, viewModel.wasNameMissing, ownId = group.id)
    FormPage(
        title = stringResource(R.string.group_settings),
        action = stringResource(R.string.save),
        canConfirm = !isBusy,
        isBusy = isBusy,
        error = saving.error?.let { AnnotatedString(errorMessage(it)) },
        onConfirm = { if (problem == null && viewModel.hasName()) viewModel.save() else nameFocus.requestFocus() },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        if (group.isDeactivated) {
            Text(
                stringResource(R.string.group_settings_deactivated),
                Modifier.padding(horizontal = GroupMargin + 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        NameFields(form, problem, nameFocus, isEnabled = !isBusy)
        Column {
            Pages(group, realm, form, isEnabled = !isBusy, onNavigate)
            if (group.isDeactivated) ReactivateRow(viewModel) else DeactivateRow(group, realm, viewModel, onNavigate)
            Facts(group, realm)
        }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_GROUP_SETTINGS,
            stringResource(R.string.channel_settings_discard),
            stringResource(R.string.discard),
            onConfirm = {
                asksToLeave = false
                onClose()
            },
            onDismiss = { asksToLeave = false },
            isDestructive = true,
        )
    }
}

/** What has a page of its own. */
@Composable
private fun Pages(group: UserGroup, realm: RealmState, form: GroupForm, isEnabled: Boolean, onNavigate: (Screen) -> Unit) = Group {
    val count = remember(group, realm.userGroups) { memberCount(realm.userGroups, group) }
    MembersRow(pluralStringResource(R.plurals.group_members, count, count), isEnabled) { onNavigate(Screen.GroupMembers(group.id)) }
    if (!group.isSystemGroup) {
        PermissionsRow(form, realm, isEnabled) { onNavigate(Screen.GroupPermissions(group.id)) }
    }
    if (!group.isDeactivated) {
        GroupRow(
            stringResource(R.string.group_assigned),
            icon = R.drawable.ic_symbol_shield,
            summary = stringResource(if (group.isSystemGroup) R.string.group_assigned_role_summary else R.string.group_assigned_summary),
            onClick = { onNavigate(Screen.AssignedPermissions(group.id)) },
            isEnabled = isEnabled,
            end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
        )
    }
}

@Composable
private fun DeactivateRow(group: UserGroup, realm: RealmState, viewModel: GroupSettingsViewModel, onNavigate: (Screen) -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val deactivating = viewModel.deactivating
    val close = {
        isAsking = false
        deactivating.reset()
    }
    LaunchedEffect(deactivating.isDone) { if (deactivating.isDone) close() }
    Group {
        GroupRow(
            stringResource(R.string.group_deactivate),
            icon = R.drawable.ic_symbol_group_off,
            onClick = { isAsking = true },
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (!isAsking) return
    QuestionDialog(
        Question.DEACTIVATE_GROUP,
        stringResource(R.string.group_deactivate_title, NAME),
        stringResource(R.string.group_deactivate_action),
        onConfirm = viewModel::deactivate,
        onDismiss = close,
        isDestructive = true,
        isBusy = deactivating.isRunning,
        hasFailed = deactivating.error != null,
        titleNames = listOf(groupInText(group)),
    ) {
        Text(stringResource(R.string.group_deactivate_text))
        val error = deactivating.error ?: return@QuestionDialog
        if (error !is GroupInUseException) return@QuestionDialog RequestError(errorMessage(error))
        val directory = LocalContentEnvironment.current.directory
        val above = error.supergroupIds.mapNotNull(realm.userGroups::get).joinToString(transform = directory::groupName)
        if (above.isNotEmpty()) RequestError(stringResource(R.string.group_deactivate_in_groups, above))
        if (error.hasPermissions || above.isEmpty()) {
            TextWithLink(
                stringResource(R.string.group_deactivate_in_use),
                stringResource(R.string.group_deactivate_in_use_link),
                onOpen = {
                    close()
                    onNavigate(Screen.AssignedPermissions(group.id))
                },
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Loses nothing, so it doesn't ask, as in the web app. */
@Composable
private fun ReactivateRow(viewModel: GroupSettingsViewModel) {
    val reactivating = viewModel.reactivating
    LaunchedEffect(reactivating.isDone) { if (reactivating.isDone) reactivating.reset() }
    Group {
        GroupRow(
            stringResource(R.string.group_reactivate),
            icon = R.drawable.ic_symbol_restart_alt,
            onClick = viewModel::reactivate,
            isEnabled = !reactivating.isRunning,
        )
    }
    reactivating.error?.let { RequestError(errorMessage(it), NoteText) }
}

@Composable
private fun Facts(group: UserGroup, realm: RealmState) = Column(NoteText, Arrangement.spacedBy(4.dp)) {
    CreatedBy(group.creatorId, group.createdAt, realm)
    Text(
        stringResource(R.string.group_id, group.id),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** In line with a [GroupNote]. */
private val NoteText = Modifier.padding(horizontal = GroupMargin + 16.dp).padding(bottom = GroupMargin)
