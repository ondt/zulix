package dev.ondt.zulix.ui.groups

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.allMembers
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateGroups
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.home.HomeStates
import dev.ondt.zulix.ui.members.AddPeopleList
import dev.ondt.zulix.ui.members.Added
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/** The form's first page, which it ends with. */
@HiltViewModel
class CreateGroupViewModel @Inject constructor(shown: ShownLogin, private val forms: NewGroupForms, failures: UnseenFailures) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val form = forms.of(login.account)
    private val members = form.members
    val creating = failures.request(viewModelScope, session, R.string.unseen_new_group)

    /** The new group's ID. */
    var created by mutableStateOf<Int?>(null)
        private set

    /** You wanted to create it without a name. */
    var wasNameMissing by mutableStateOf(false)
        private set

    /** What was added when you wanted to create it for nobody. */
    private var addedNobody by mutableStateOf<Pair<List<Added>, Set<Int>>?>(null)
    val lacksMembers get() = addedNobody == members.added to members.removed

    init {
        // Not saved with the rest, once Android has stopped the app in between.
        members.loadAgain(login)
        viewModelScope.launch { members.follow(realm) }
    }

    fun hasName(): Boolean = form.name.text.isNotBlank().also { wasNameMissing = !it }

    fun create() {
        creating.reset()
        addedNobody = null
        creating.start {
            members.loadAll(session.api)
            val realm = session.state.value ?: return@start
            val userIds = withContext(Dispatchers.Default) { members.people(realm).map { it.user.id } }
            val subgroupIds = members.subgroupIds(realm)
            if (userIds.isEmpty() && subgroupIds.isEmpty()) {
                addedNobody = members.added to members.removed
                return@start
            }
            val id = session.api.createGroup(form.group(realm, userIds, subgroupIds))
            forms.drop(form)
            // Its event comes at about the same time.
            withTimeoutOrNull(5.seconds) { session.state.first { it?.userGroups?.containsKey(id) == true } }
            created = id
        }
    }

    override fun onCleared() {
        // If it fails after this, it's all still there when the form opens again.
        if (!creating.isRunning) forms.drop(form)
    }
}

/** The form for a new user group, which only needs a name (the web app's user_group_create.ts). [onCreated] gets the new group's ID. */
@Composable
fun CreateGroupScreen(
    onClose: () -> Unit,
    onCreated: (Int) -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: CreateGroupViewModel = hiltViewModel(),
) {
    LaunchedEffect(viewModel.created) { viewModel.created?.let(onCreated) }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val creating = viewModel.creating
    val isBusy = creating.isRunning || viewModel.created != null
    if (!realm.canCreateGroups && !isBusy) {
        // From a link.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val focusManager = LocalFocusManager.current
    val nameFocus = rememberOpeningFocus()
    val open = { to: Screen ->
        focusManager.clearFocus()
        onNavigate(to)
    }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    // While it's being created, leaving doesn't stop that.
    val asksFirst = form.hasWork && !isBusy
    BackHandler(asksFirst) { asksToLeave = true }
    // By the time it's there, this one has the name.
    val problem = if (isBusy) null else nameProblem(form, realm, viewModel.wasNameMissing)
    FormPage(
        title = stringResource(R.string.groups_create),
        action = stringResource(R.string.channels_create),
        canConfirm = !isBusy,
        isBusy = isBusy,
        error = if (viewModel.lacksMembers) {
            AnnotatedString(stringResource(R.string.group_no_members))
        } else {
            creating.error?.let { AnnotatedString(errorMessage(it)) }
        },
        onConfirm = { if (problem == null && viewModel.hasName()) viewModel.create() else nameFocus.requestFocus() },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        NameFields(form, problem, nameFocus, isEnabled = !isBusy)
        Group {
            MembersRow(membersText(form, realm), isEnabled = !isBusy) { open(Screen.NewGroupMembers) }
            PermissionsRow(form, realm, isEnabled = !isBusy) { open(Screen.GroupPermissions()) }
        }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_GROUP,
            stringResource(R.string.group_discard),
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

@Composable
private fun membersText(form: NewGroupForm, realm: RealmState): String {
    val added = form.members
    val people = added.people
    val ids = remember(people, added.added, realm.userGroups) {
        val subgroups = added.groupIds.mapNotNull(realm.userGroups::get)
        people.orEmpty().mapTo(HashSet()) { it.value.user.id } + subgroups.flatMap { allMembers(realm.userGroups, it) }
    }
    return when {
        added.added.singleOrNull() == Added.Person(realm.selfUserId) -> stringResource(R.string.new_channel_only_you)
        added.isLoading || people == null -> stringResource(R.string.new_channel_subscribers_unknown)
        ids.isEmpty() -> stringResource(R.string.new_channel_nobody)
        ids.singleOrNull() == realm.selfUserId -> stringResource(R.string.new_channel_only_you)
        else -> pluralStringResource(R.plurals.group_members, ids.size, ids.size)
    }
}

/** For the page with the members. */
@HiltViewModel
class NewGroupMembersViewModel @Inject constructor(shown: ShownLogin, forms: NewGroupForms, states: HomeStates) : ViewModel() {
    private val login = shown.get()
    val realm: StateFlow<RealmState?> = login.session.state
    val form = forms.of(login.account)

    /** Everyone and every channel, worked out ahead. */
    val choices = states.picker(login)

    init {
        viewModelScope.launch { form.members.follow(realm) }
    }

    fun add(added: Added) = form.members.add(added, login)

    fun retry(channel: Added.OfChannel) = form.members.load(channel, login)
}

/** The page of the form for a new group with its members. */
@Composable
fun NewGroupMembersScreen(onBack: () -> Unit, viewModel: NewGroupMembersViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    Scaffold(topBar = { PageTopBar(stringResource(R.string.group_members_title), onBack) }) { padding ->
        AddPeopleList(
            viewModel.form.members,
            realm,
            choices,
            stringResource(R.string.new_channel_add),
            { pluralStringResource(R.plurals.reactors_people, it, it) },
            viewModel::add,
            viewModel::retry,
            Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
        )
    }
}
