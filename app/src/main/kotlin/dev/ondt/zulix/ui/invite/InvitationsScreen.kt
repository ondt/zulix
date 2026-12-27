package dev.ondt.zulix.ui.invite

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Invitation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canManage
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.home.FilteredPage
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.home.hasWords
import dev.ondt.zulix.ui.person.roleName
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

/** The invitations of each account as they last were, so that the list opens with them. */
@ActivityRetainedScoped
class KnownInvitations @Inject constructor() {
    internal val byAccount = HashMap<String, List<Invitation>>()
}

/** For the list, and for how many there are in [InviteSheet]. */
@HiltViewModel
class InvitationsViewModel @Inject constructor(shown: ShownLogin, known: KnownInvitations, private val failures: UnseenFailures) :
    ViewModel() {
    private val login = shown.get()
    private val session = login.session
    val realm: StateFlow<RealmState?> = session.state
    val invitations = ServerContent(viewModelScope, session.status, known.byAccount[login.account.key.name]) {
        session.api.invitations().also { known.byAccount[login.account.key.name] = it }
    }

    /** Of the question, if it's open. */
    var request by mutableStateOf(failures.request(viewModelScope, session, R.string.unseen_invitation))
        private set

    init {
        viewModelScope.launch { session.invitationsChanged.collect { if (invitations.isAnswered) invitations.load() } }
    }

    fun revoke(invitation: Invitation) = request.start {
        session.api.revoke(invitation)
        invitations.load()
    }

    fun sendAgain(invitation: Invitation) = request.start { session.api.resendInvitation(invitation.id) }

    fun closeQuestion() {
        request.close()
        request = failures.request(viewModelScope, session, R.string.unseen_invitation)
    }
}

private enum class InvitationQuestion { SEND_AGAIN, REVOKE }

/** The invitations that weren't used yet: yours, and for administrators everyone's (settings_invites.ts). */
@Composable
fun InvitationsScreen(onBack: () -> Unit, viewModel: InvitationsViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val context = LocalContext.current
    val resources = LocalResources.current
    val filter = remember { ListFilter() }
    val query = filter.text
    val all = viewModel.invitations.value
    val showsWho = realm.users[realm.selfUserId]?.isAdministrator == true
    var openedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var askedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var question by rememberSaveable { mutableStateOf(InvitationQuestion.REVOKE) }
    LaunchedEffect(viewModel) { viewModel.invitations.start() }
    FilteredPage(filter, stringResource(R.string.invitations), stringResource(R.string.invitations_filter), onBack) {
        if (all == null) {
            item(key = "loading") {
                ServerContentView(viewModel.invitations, Modifier.fillParentMaxSize(), stringResource(R.string.invitations_failed)) {}
            }
            return@FilteredPage
        }
        val shown = all.filter { query.isEmpty() || it.matches(query, realm.takeIf { showsWho }) }
        val (links, emails) = shown.partition { it.link != null }
        invitations("emails", R.string.invitations_emails, emails.sortedBy { it.email?.lowercase() }, realm, showsWho) {
            openedKey = it.key
        }
        invitations("links", R.string.invitations_links, links.sortedByDescending { it.invitedAt }, realm, showsWho) { openedKey = it.key }
        when {
            all.isEmpty() -> emptyItem { EmptyMessage(R.drawable.ic_symbol_history, stringResource(R.string.invitations_none)) }
            shown.isEmpty() -> emptyItem(isAtTop = true) { NoMatches() }
        }
        if (!showsWho && shown.isNotEmpty()) item(key = "note") { GroupNote(stringResource(R.string.invitations_yours)) }
    }
    all?.find { it.key == openedKey }?.let { invitation ->
        InvitationSheet(
            invitation,
            realm,
            onAsk = {
                question = it
                askedKey = invitation.key
            },
            onDismiss = { openedKey = null },
        )
    }
    val close = {
        askedKey = null
        viewModel.closeQuestion()
    }
    // Someone may use or revoke it meanwhile, and then there's nothing left to ask.
    all?.find { it.key == askedKey }?.let { asked ->
        if (question ==
            InvitationQuestion.REVOKE
        ) {
            RevokeQuestion(asked, realm, viewModel, close)
        } else {
            SendAgainQuestion(asked, viewModel, close)
        }
    }
    LaunchedEffect(viewModel.request.isDone) {
        if (!viewModel.request.isDone) return@LaunchedEffect
        if (question == InvitationQuestion.SEND_AGAIN) {
            Toast.makeText(context, resources.getString(R.string.invitation_sent_again), Toast.LENGTH_SHORT).show()
        }
        close()
    }
}

/** Emails and links are counted apart. */
private val Invitation.key get() = if (link != null) "link $id" else "email $id"

private fun Invitation.matches(query: String, realm: RealmState?) =
    email.orEmpty().hasWords(query) || realm?.users?.get(invitedBy)?.name.orEmpty().hasWords(query)

private fun LazyListScope.invitations(
    key: String,
    title: Int,
    invitations: List<Invitation>,
    realm: RealmState,
    showsWho: Boolean,
    onOpen: (Invitation) -> Unit,
) {
    if (invitations.isEmpty()) return
    item(key = key, contentType = "heading") { GroupHeading(stringResource(title), Modifier.animateItem()) }
    groupItems(invitations, key = { it.key }, contentType = { "invitation" }, modifier = { Modifier.animateItem() }) { invitation, shapes ->
        GroupRow(
            onClick = { onOpen(invitation) },
            onLongClick = { onOpen(invitation) },
            shapes = shapes,
            lead = { AppIcon(invitation.icon) },
            below = {
                Column {
                    Text(termsText(invitation.role, invitation.expiresAt, realm))
                    if (showsWho) {
                        TextWithNames(
                            stringResource(R.string.invitation_by, NAME),
                            listOf(personInText(invitation.invitedBy, realm).copy(held = null)),
                        )
                    }
                }
            },
        ) { Text(titleOf(invitation), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
    }
}

private val Invitation.icon get() = if (link != null) R.drawable.ic_symbol_link else R.drawable.ic_symbol_mail

@Composable
private fun titleOf(invitation: Invitation) = invitation.email ?: stringResource(R.string.invitation_link, dateOf(invitation.invitedAt))

/** With the year if it isn't this one. */
internal fun dateOf(instant: Instant): String = Times.shortDate(Times.day(instant))

/** Such as "Jan 5, 2027 at 14:05". */
@Composable
internal fun dateAndTime(instant: Instant, realm: RealmState): String {
    val date = Times.recentDate(Times.day(instant), withYear = Times.day(instant).year != LocalDate.now().year)
    return stringResource(R.string.invite_date_at, date, Times.time(instant, use24HourTime(realm.settings)))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InvitationSheet(invitation: Invitation, realm: RealmState, onAsk: (InvitationQuestion) -> Unit, onDismiss: () -> Unit) {
    val title = titleOf(invitation)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = title) {
        val close = rememberSheetCloser()
        val copy = rememberCopy(R.string.link_copied)
        val share = rememberShare()
        val canManage = realm.canManage(invitation)
        val link = invitation.link
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
            SheetTitle(AnnotatedString(title), start = { AppIcon(invitation.icon) }) { InvitationFacts(invitation, realm) }
            Group {
                if (link == null) {
                    GroupRow(
                        stringResource(R.string.invitation_send_again),
                        onClick = { close { onAsk(InvitationQuestion.SEND_AGAIN) } },
                        icon = R.drawable.ic_symbol_send,
                        isEnabled = canManage,
                    )
                } else {
                    GroupRow(stringResource(R.string.link_share), onClick = { close { share(link) } }, icon = R.drawable.ic_symbol_share)
                    GroupRow(
                        stringResource(R.string.link_copy),
                        onClick = { close { copy(link) } },
                        icon = R.drawable.ic_symbol_content_copy,
                    )
                }
                GroupRow(
                    stringResource(R.string.invitation_revoke),
                    onClick = { close { onAsk(InvitationQuestion.REVOKE) } },
                    icon = R.drawable.ic_symbol_delete,
                    summary = if (canManage) null else stringResource(R.string.invitation_owners_only),
                    isEnabled = canManage,
                    color = if (canManage) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            }
        }
    }
}

@Composable
private fun InvitationFacts(invitation: Invitation, realm: RealmState) = Column(Modifier.padding(top = 4.dp)) {
    Text(stringResource(R.string.invitation_role, stringResource(roleName(invitation.role))))
    val sent = if (invitation.link == null) R.string.invitation_sent else R.string.invitation_created
    TextWithNames(
        stringResource(sent, dateAndTime(invitation.invitedAt, realm), NAME),
        listOf(personInText(invitation.invitedBy, realm)),
    )
    Text(
        invitation.expiresAt?.let { stringResource(R.string.invitation_expires, dateAndTime(it, realm)) }
            ?: stringResource(R.string.invite_never),
    )
}

@Composable
private fun SendAgainQuestion(invitation: Invitation, viewModel: InvitationsViewModel, onDismiss: () -> Unit) = QuestionDialog(
    Question.SEND_INVITATION_AGAIN,
    stringResource(R.string.invitation_send_again_title),
    stringResource(R.string.invitation_send_again),
    { viewModel.sendAgain(invitation) },
    onDismiss,
    isBusy = viewModel.request.isRunning,
    hasFailed = viewModel.request.error != null,
) {
    Text(stringResource(R.string.invitation_send_again_text, titleOf(invitation)))
    viewModel.request.error?.let { RequestError(errorMessage(it)) }
}

@Composable
private fun RevokeQuestion(invitation: Invitation, realm: RealmState, viewModel: InvitationsViewModel, onDismiss: () -> Unit) {
    val isLink = invitation.link != null
    QuestionDialog(
        if (isLink) Question.REVOKE_INVITE_LINK else Question.REVOKE_INVITATION,
        stringResource(if (isLink) R.string.invitation_revoke_link_title else R.string.invitation_revoke_title),
        stringResource(R.string.invitation_revoke),
        { viewModel.revoke(invitation) },
        onDismiss,
        isDestructive = true,
        isBusy = viewModel.request.isRunning,
        hasFailed = viewModel.request.error != null,
    ) {
        Text(
            if (isLink) {
                stringResource(R.string.invitation_revoke_link_text, dateAndTime(invitation.invitedAt, realm))
            } else {
                stringResource(R.string.invitation_revoke_text, titleOf(invitation))
            },
        )
        viewModel.request.error?.let { RequestError(errorMessage(it)) }
    }
}
