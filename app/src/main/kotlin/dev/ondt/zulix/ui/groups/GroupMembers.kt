package dev.ondt.zulix.ui.groups

import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.canBeSubgroup
import dev.ondt.zulix.core.model.memberCount
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canAddTo
import dev.ondt.zulix.core.session.canLeave
import dev.ondt.zulix.core.session.canManage
import dev.ondt.zulix.core.session.canRemoveFrom
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.FormAction
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestErrorBanner
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupInText
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.members.AddPeopleList
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.members.AddedPeople
import dev.ondt.zulix.ui.members.Member
import dev.ondt.zulix.ui.members.MembersPage
import dev.ondt.zulix.ui.members.members
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.person.LeaveGroupDialog
import dev.ondt.zulix.ui.person.RemoveFromGroupDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Takes people and groups out of a group. */
@HiltViewModel(assistedFactory = GroupMembersViewModel.Factory::class)
class GroupMembersViewModel @AssistedInject constructor(
    @Assisted private val groupId: Int,
    shown: ShownLogin,
    private val unseenFailures: UnseenFailures,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Int): GroupMembersViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** Those that the server is asked to take out, until it has answered. */
    var leaving by mutableStateOf<Set<Added>>(emptySet())
        private set

    /** The list changes once the server says so in an event, so only a failure has to be told. */
    fun remove(member: Added) {
        if (member in leaving) return
        leaving += member
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_remove_from_group)
        request.close()
        request.start {
            try {
                when (member) {
                    is Added.Person -> session.api.setGroupMember(groupId, member.id, isMember = false)
                    is Added.Group -> session.api.removeSubgroup(groupId, member.id)
                    is Added.OfChannel -> Unit
                }
            } finally {
                leaving -= member
            }
        }
    }
}

private val Member.id: Added
    get() = when (this) {
        is Member.Person -> Added.Person(user.id)
        is Member.Group -> Added.Group(group.id)
    }

/** Who is right in a user group, people and other groups (the web app's user_group_edit_members.ts). */
@Composable
fun GroupMembersScreen(
    groupId: Int,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: GroupMembersViewModel = hiltViewModel<GroupMembersViewModel, GroupMembersViewModel.Factory> { it.create(groupId) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val group = realm.userGroups[groupId]
    if (group == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val directory = LocalContentEnvironment.current.directory
    val members by produceState<List<Choice<Member>>?>(null, group, realm.userGroups, realm.users, directory) {
        value = withContext(Dispatchers.Default) {
            realm.members(group.members, group.directSubgroupIds, isYouFirst = true, directory::groupName)
        }
    }
    val total = remember(group, realm.userGroups) { memberCount(realm.userGroups, group) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val canRemove = remember(group, realm.messageRules, realm.selfGroupIds, realm.users) { realm.canRemove(group) }
    MembersPage(
        stringResource(R.string.group_members_of, NAME),
        members,
        realm,
        // Also those who are only in the groups in it.
        count = { pluralStringResource(R.plurals.group_members, total, total) },
        filterHint = stringResource(R.string.group_filter_members),
        onBack,
        canRemove,
        onRemove = { removing = Json.encodeToString(it.id) },
        isRemoving = { it.id in viewModel.leaving },
        titleNames = listOf(groupInText(group)),
        add = if (realm.canAddTo(group)) stringResource(R.string.group_add_members) else null,
        onAdd = { onNavigate(Screen.AddGroupMembers(groupId)) },
    )
    val asked = removing?.let { Json.decodeFromString<Added>(it) } ?: return
    val dismiss = { removing = null }
    val confirm = {
        dismiss()
        viewModel.remove(asked)
    }
    when (asked) {
        Added.Person(realm.selfUserId) -> LeaveGroupDialog(group, realm, dismiss, confirm)

        is Added.Person -> realm.users[asked.id]?.let { RemoveFromGroupDialog(it, group, dismiss, confirm) }

        is Added.Group -> realm.userGroups[asked.id]?.let { subgroup ->
            QuestionDialog(
                Question.REMOVE_SUBGROUP,
                stringResource(R.string.profile_remove_title, NAME, NAME),
                stringResource(R.string.profile_remove),
                confirm,
                dismiss,
                titleNames = listOf(groupInText(subgroup), groupInText(group)),
            ) { Text(stringResource(R.string.group_remove_subgroup_text)) }
        }

        is Added.OfChannel -> Unit
    }
}

/** Whom you may take out of [group]. For a group, the server wants more than for a person. */
private fun RealmState.canRemove(group: UserGroup): (Member) -> Boolean {
    val canManage = canManage(group)
    val canRemove = canRemoveFrom(group)
    val canLeave = canLeave(group)
    return {
        when (it) {
            is Member.Person -> canRemove || (it.user.id == selfUserId && canLeave)
            is Member.Group -> canManage
        }
    }
}

/** Picks whom to add to a group. */
@HiltViewModel(assistedFactory = AddGroupMembersViewModel.Factory::class)
class AddGroupMembersViewModel @AssistedInject constructor(
    @Assisted private val groupId: Int,
    saved: SavedStateHandle,
    shown: ShownLogin,
    failures: UnseenFailures,
    states: HomeStates,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(groupId: Int): AddGroupMembersViewModel
    }

    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val choices = states.picker(login)
    val people = AddedPeople(
        login.account.userId,
        emptyList(),
        saved.get<Bundle>(PICKED)?.getString(PICKED)?.let { Json.decodeFromString<AddedPeople.Saved>(it) },
        keepsGroups = true,
    )

    /** Who is right in the group already. */
    private val present: StateFlow<Set<Int>> = session.state.map { it?.userGroups?.get(groupId)?.members.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, session.state.value?.userGroups?.get(groupId)?.members.orEmpty())

    val adding = failures.request(viewModelScope, session, R.string.unseen_add_to_group)

    /** What was picked when it came to nobody new. */
    private var addedNobody by mutableStateOf<Pair<List<Added>, Set<Int>>?>(null)
    val lacksPeople get() = addedNobody == people.added to people.removed

    init {
        saved.setSavedStateProvider(PICKED) { Bundle().apply { putString(PICKED, Json.encodeToString(people.save())) } }
        people.loadAgain(login)
        viewModelScope.launch { people.follow(realm, present) }
    }

    fun add(added: Added) = people.add(added, login)

    fun retry(channel: Added.OfChannel) = people.load(channel, login)

    /** Without those who came in meanwhile, as the server would refuse all because of them. */
    fun send() {
        adding.reset()
        addedNobody = null
        adding.start {
            people.loadAll(session.api)
            val realm = realm.value ?: return@start
            val group = realm.userGroups[groupId] ?: return@start
            val userIds = withContext(Dispatchers.Default) { people.people(realm, group.members).map { it.user.id } }
            val subgroupIds = people.subgroupIds(realm, group)
            if (userIds.isEmpty() && subgroupIds.isEmpty()) {
                addedNobody = people.added to people.removed
            } else {
                session.api.addToGroup(groupId, userIds, subgroupIds)
            }
        }
    }

    private companion object {
        const val PICKED = "picked"
    }
}

@Composable
fun AddGroupMembersScreen(
    groupId: Int,
    onClose: () -> Unit,
    viewModel: AddGroupMembersViewModel = hiltViewModel<AddGroupMembersViewModel, AddGroupMembersViewModel.Factory> { it.create(groupId) },
) {
    val adding = viewModel.adding
    LaunchedEffect(adding.isDone) {
        if (!adding.isDone) return@LaunchedEffect
        if (viewModel.lacksPeople) adding.reset() else onClose()
    }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val group = realm.userGroups[groupId]
    if (group == null || !realm.canAddTo(group)) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val people = viewModel.people
    val absent = remember(group, realm.userGroups) {
        realm.userGroups.values.filterNot { canBeSubgroup(realm.userGroups, it, group) }.mapTo(HashSet()) { it.id }
    }
    val focusManager = LocalFocusManager.current
    val isBusy = adding.isRunning || (adding.isDone && !viewModel.lacksPeople)
    Scaffold(
        topBar = {
            PageTopBar(stringResource(R.string.group_add_members), onClose, isForm = true) {
                FormAction(
                    stringResource(R.string.channel_add_subscribers_action),
                    {
                        focusManager.clearFocus()
                        viewModel.send()
                    },
                    enabled = !isBusy,
                    isBusy = isBusy,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            AddPeopleList(
                people,
                realm,
                choices,
                stringResource(R.string.new_channel_add),
                { count ->
                    when {
                        people.alreadyIn > 0 -> stringResource(R.string.group_chosen_and_members, count, people.alreadyIn)
                        count == 0 -> null
                        else -> pluralStringResource(R.plurals.reactors_people, count, count)
                    }
                },
                viewModel::add,
                viewModel::retry,
                Modifier.weight(1f),
                present = group.members,
                absentGroups = absent,
            )
            val error = when {
                viewModel.lacksPeople && people.added.isEmpty() -> stringResource(R.string.channel_add_nobody)
                viewModel.lacksPeople -> stringResource(R.string.group_add_all_there)
                else -> adding.error?.let { errorMessage(it) }
            }
            if (error != null) RequestErrorBanner(error)
        }
    }
}
