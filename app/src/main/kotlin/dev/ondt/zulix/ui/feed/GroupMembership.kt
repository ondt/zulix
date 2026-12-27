package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.BusyLabel
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.person.LeaveGroupDialog
import dev.ondt.zulix.ui.person.groupsBetween
import javax.inject.Inject

/** Joins and leaves user groups from their sheets. */
@HiltViewModel
internal class MembershipViewModel @Inject constructor(shown: ShownLogin, private val unseenFailures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session
    private val requests = HashMap<Int, ServerRequest>()

    /** What was asked about a group. Several can be open, each a step in the sheet of another. */
    fun requestOf(group: UserGroup) =
        requests.getOrPut(group.id) { unseenFailures.request(viewModelScope, session, R.string.unseen_group_membership) }

    fun setMember(group: UserGroup, userId: Int, isMember: Boolean) =
        requestOf(group).start { session.api.setGroupMember(group.id, userId, isMember) }

    /** Its sheet closes, so a failure from now on has to be told elsewhere. */
    fun close(group: UserGroup) {
        requests.remove(group.id)?.close()
    }
}

/** Joins [group], or leaves it if you're in it, after a question. Both have the same place, so nothing moves. */
@Composable
internal fun MembershipButton(group: UserGroup, realm: RealmState, isMember: Boolean, viewModel: MembershipViewModel) {
    val request = viewModel.requestOf(group)
    var isAsking by rememberSaveable { mutableStateOf(false) }
    // The button changes with the event that says so.
    LaunchedEffect(request.isDone) { if (request.isDone) request.reset() }
    // Those that you're in it through already, if you are.
    val directory = LocalContentEnvironment.current.directory
    val through = remember(group, realm.userGroups, directory) { groupsBetween(group, realm.selfUserId, realm, directory) }
    fun set(isMember: Boolean) = viewModel.setMember(group, realm.selfUserId, isMember)
    Column(Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(bottom = 12.dp)) {
        if (isMember) {
            FilledTonalButton({ isAsking = true }, ButtonDefaults.shapes(), Modifier.fillMaxWidth(), enabled = !request.isRunning) {
                BusyLabel(stringResource(R.string.group_leave), request.isRunning, LocalContentColor.current)
            }
        } else {
            MainButton(
                stringResource(R.string.group_join),
                { if (through.isEmpty()) set(true) else isAsking = true },
                Modifier.fillMaxWidth(),
                isBusy = request.isRunning,
            )
        }
        request.error?.let { RequestError(errorMessage(it), Modifier.padding(top = 4.dp)) }
    }
    if (!isAsking) return
    val dismiss = { isAsking = false }
    if (isMember) {
        LeaveGroupDialog(group, realm, dismiss) {
            dismiss()
            set(false)
        }
    } else {
        QuestionDialog(
            Question.JOIN_GROUP_DIRECTLY,
            stringResource(R.string.group_join_title, directory.groupName(group)),
            stringResource(R.string.groups_join),
            onConfirm = {
                dismiss()
                set(true)
            },
            dismiss,
        ) { Text(stringResource(R.string.group_join_text, through.joinToString())) }
    }
}
