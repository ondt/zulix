package dev.ondt.zulix.ui.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.push.ShortcutOwner
import dev.ondt.zulix.ui.LaunchRequest
import dev.ondt.zulix.ui.LinkBrowserViewModel
import dev.ondt.zulix.ui.LinkOpener
import dev.ondt.zulix.ui.LinkTarget
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.TellUnseenFailures
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.CenteredLoadingIndicator
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupChoice
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.LocalNewestInTopic
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberNewestInTopic
import dev.ondt.zulix.ui.components.rememberStepBack
import dev.ondt.zulix.ui.compose.SEND_TO_HEIGHT
import dev.ondt.zulix.ui.compose.SendToContent
import dev.ondt.zulix.ui.compose.uploadLimit
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.FileTransferDialog
import dev.ondt.zulix.ui.content.FileTransfers
import dev.ondt.zulix.ui.content.HoldMenuSheet
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.rememberContentDirectory
import dev.ondt.zulix.ui.home.LoadingText
import dev.ondt.zulix.ui.home.loadingErrors
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.organizations.rememberLoginStores
import dev.ondt.zulix.ui.ownerOfLink
import dev.ondt.zulix.ui.person.LocalOwnSheets
import dev.ondt.zulix.ui.person.OwnSheets
import dev.ondt.zulix.ui.person.PersonCardViewModel
import dev.ondt.zulix.ui.rememberOwnSheets
import dev.ondt.zulix.ui.theme.BouncyAnimationsViewModel
import dev.ondt.zulix.ui.theme.DifferencesViewModel
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.chosenScheme
import dev.ondt.zulix.ui.use24HourTime

/** Asks where what another app shared goes, and first which organization that's in, if there are several. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(viewModel: ShareViewModel, onLogIn: () -> Unit, onOpenInZulix: (LaunchRequest) -> Unit, onDismiss: () -> Unit) {
    if (!viewModel.isShown) return
    // Until it's known, there's nothing to say.
    val organizations = viewModel.organizations.collectAsStateWithLifecycle().value ?: return
    val account by viewModel.account.collectAsStateWithLifecycle()
    val target = viewModel.target?.takeIf { it.login.account.key == account }
    val realm = target?.login?.session?.state?.collectAsStateWithLifecycle()?.value
    val isBouncy by hiltViewModel<BouncyAnimationsViewModel>().isOn.collectAsStateWithLifecycle()
    val differences by hiltViewModel<DifferencesViewModel>().chosen.collectAsStateWithLifecycle()
    val scheme = chosenScheme(realm?.settings?.colorScheme) ?: return
    var choosesOrganization by rememberSaveable { mutableStateOf(false) }
    ZulixTheme(scheme, isBouncy = isBouncy, differences = differences) {
        val nobody = rememberEnvironment(account, realm)
        val held = target?.let { rememberHeldParts(it.login, realm, nobody, organizations, onOpenInZulix) }
        CompositionLocalProvider(
            LocalContentEnvironment provides (held?.environment ?: nobody),
            LocalOwnSheets provides (held?.sheets ?: LocalOwnSheets.current),
        ) {
            val title = stringResource(R.string.send_to_title)
            AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
                val shared = viewModel.shared
                val row: (@Composable () -> Unit)? = if (organizations.hasSeveral && account != null) {
                    { OrganizationRow(organizations, account) { choosesOrganization = true } }
                } else {
                    null
                }
                val takesFiles = realm == null || realm.uploadLimit > 0
                when {
                    account == null -> Instead(title, row) {
                        EmptyState(
                            R.drawable.ic_symbol_logout,
                            stringResource(R.string.share_log_in),
                            action = stringResource(R.string.login_submit),
                            onAction = onLogIn,
                        )
                    }

                    shared?.isEmpty == true -> Instead(title, row) {
                        EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.share_nothing))
                    }

                    shared != null && !takesFiles && shared.text.isEmpty() -> Instead(title, row) {
                        EmptyState(R.drawable.ic_symbol_error, stringResource(R.string.file_uploads_off))
                    }

                    shared == null || target == null || realm == null || viewModel.chosen != null -> Instead(title, row) {
                        Loading(target?.login)
                    }

                    else -> {
                        val note = when {
                            shared.files.isNotEmpty() && !takesFiles -> stringResource(R.string.file_uploads_off)
                            shared.leftOut > 0 -> pluralStringResource(R.plurals.share_left_out, shared.leftOut, shared.leftOut)
                            else -> null
                        }
                        val linkOwner = remember(shared, organizations, account) { viewModel.ownerOfLink(organizations) }
                        val header: (@Composable () -> Unit)? = if (row == null && note == null && linkOwner == null) {
                            null
                        } else {
                            {
                                Column {
                                    if (linkOwner != null) {
                                        Group {
                                            GroupRow(
                                                stringResource(R.string.share_open_link),
                                                icon = R.drawable.ic_symbol_open_in_new,
                                                onClick = { viewModel.openLink(linkOwner) },
                                            )
                                        }
                                    }
                                    row?.invoke()
                                    if (note != null) GroupNote(note, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        SendToContent(target.form, realm, header)
                    }
                }
                if (choosesOrganization) {
                    OrganizationPicker(organizations, account, viewModel::choose) { choosesOrganization = false }
                }
            }
            held?.Menus()
        }
    }
}

/** What holding something in the form opens, and in [environment] what its sheets lead to. */
private class HeldParts(
    val environment: ContentEnvironment,
    val sheets: OwnSheets,
    private val people: PersonCardViewModel,
    private val files: FileTransfers,
) {
    /** For links and files in those sheets, such as in a channel's description. */
    @Composable
    fun Menus() {
        people.held?.let { HoldMenuSheet(it) { people.held = null } }
        FileTransferDialog(files)
    }
}

/** Screens open in the app, as there are none here. */
@Composable
private fun rememberHeldParts(
    login: SessionState.LoggedIn,
    realm: RealmState?,
    environment: ContentEnvironment,
    organizations: OrganizationList,
    onOpenInZulix: (LaunchRequest) -> Unit,
): HeldParts {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val realmNow by rememberUpdatedState(realm)
    val open by rememberUpdatedState(onOpenInZulix)
    val all by rememberUpdatedState(organizations)
    val requestOf = { screen: Screen? -> LaunchRequest(screen = screen, owner = ShortcutOwner(login.account)) }
    // The activity's own view models know no login.
    val owner = rememberViewModelStoreOwner(rememberLoginStores(login))
    val people = hiltViewModel<PersonCardViewModel>(owner)
    val files = hiltViewModel<FileTransfers>(owner)
    val sheets = rememberOwnSheets(login, { realmNow }, people, here = { { null } }) { open(requestOf(it)) }
    val browsers = hiltViewModel<LinkBrowserViewModel>()
    val links = remember(login, context, scope) {
        // Those to Zulix don't come here.
        LinkOpener(
            context, scope, login.session.api, login.account.userId, {}, {}, {},
            newTask = true,
            browser = { browsers.chosen.value },
            openElsewhere = { link ->
                val other = all.ownerOfLink(link)
                if (other != null) open(LaunchRequest(link = link, owner = ShortcutOwner(other)))
                other != null
            },
        ) { realmNow }
    }
    TellUnseenFailures(login.session)
    return remember(environment, sheets, owner, people, files, links) {
        HeldParts(
            environment.copy(
                onOpenLink = { link ->
                    when (links.targetOf(link)) {
                        LinkTarget.Screen, is LinkTarget.Sheet -> open(requestOf(null).copy(link = link))
                        else -> links.open(link)
                    }
                },
                targetOf = links::targetOf,
                onOpenVideo = links::openVideo,
                // There's no media viewer here.
                onOpenInViewer = { if (it.kind == MediaKind.VIDEO) links.openVideo(it.url, isFile = true) },
                onHold = { people.held = it },
                onFile = files::start,
            ),
            { held, onDismiss ->
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides owner,
                    LocalNewestInTopic provides rememberNewestInTopic(login.session),
                ) { sheets(held, onDismiss) }
            },
            people,
            files,
        )
    }
}

/** What the form's rows need. */
@Composable
private fun rememberEnvironment(account: AccountKey?, realm: RealmState?): ContentEnvironment {
    val directory = rememberContentDirectory(realm)
    val use24Hour = use24HourTime(realm?.settings)
    val emojiset = realm?.settings?.emojiset
    return remember(account, directory, use24Hour, emojiset) {
        val nobody = ContentEnvironment(
            realmUrl = account?.realmUrl.orEmpty(),
            selfUserId = account?.userId ?: 0,
            use24HourTime = use24Hour,
            directory = directory,
        )
        if (emojiset == null) nobody else nobody.copy(emojiset = emojiset)
    }
}

/** In place of the form, and as tall, so that the sheet stays where it is when that comes. */
@Composable
private fun Instead(title: String, row: (@Composable () -> Unit)?, content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().fillMaxHeight(SEND_TO_HEIGHT)) {
        SheetTitle(title)
        row?.invoke()
        content()
    }

/** The organization starts, from the server if nothing of it is saved. */
@Composable
private fun Loading(login: SessionState.LoggedIn?) = Column(
    Modifier.fillMaxSize().padding(horizontal = 32.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    CenteredLoadingIndicator(Modifier.loadingSemantics())
    if (login == null) {
        // Without a text yet, it keeps the room for one, so that the indicator doesn't move.
        LoadingText(emptyList(), { null }, hasAnswered = false, serverAddress = "", hasState = false, error = null)
        return@Column
    }
    val session = login.session
    val error by remember(session) { session.loadingErrors() }.collectAsStateWithLifecycle(null)
    val running by session.running.collectAsStateWithLifecycle()
    val hasAnswered by session.hasAnswered.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()
    LoadingText(running, session::since, hasAnswered, login.account.serverAddress, hasState = state != null, error)
}

/** Where it goes, which opens the others to choose from. */
@Composable
private fun OrganizationRow(organizations: OrganizationList, key: AccountKey?, onClick: () -> Unit) {
    val account = organizations.find(key) ?: return
    Group {
        GroupRow(
            onClick = onClick,
            onClickLabel = stringResource(R.string.organization_switch),
            lead = { AppIcon(R.drawable.ic_symbol_domain) },
            end = { AppIcon(R.drawable.ic_symbol_unfold_more) },
        ) { Text(organizations.nameOf(account), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Those you're logged in to. Which one the app has open changes only with the conversation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrganizationPicker(
    organizations: OrganizationList,
    chosen: AccountKey?,
    onChoose: (AccountKey) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = stringResource(R.string.organizations)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val leave = rememberStepBack()
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
            SheetTitle(title)
            Group(Modifier.selectableGroup()) {
                for (account in organizations.all) {
                    if (account.hasEnded) continue
                    GroupChoice(
                        account.organization,
                        isSelected = account.key == chosen,
                        onSelect = {
                            onChoose(account.key)
                            leave()
                        },
                        summary = listOfNotNull(
                            account.serverAddress.takeIf { account.organizationName != null },
                            account.email.takeIf { organizations.needsEmail(account) },
                        ).joinToString("\n").ifEmpty { null },
                    )
                }
            }
        }
    }
}
