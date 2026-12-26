package dev.ondt.zulix.ui.organizations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ondt.zulix.R
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.Ending
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NewsDot
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser

/**
 * All organizations, always in the order they were added, so that each keeps its place. A tap opens one, or its login if
 * the server ended that. Holding one offers to log out of it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizationsSheet(
    organizations: OrganizationList,
    onDismiss: () -> Unit,
    onOpen: (AccountKey) -> Unit,
    onLogInAgain: (AccountKey) -> Unit,
    onAdd: () -> Unit,
    draftCount: suspend (AccountKey) -> Int,
    onLogOut: (Account) -> Unit,
) {
    val title = stringResource(R.string.organizations)
    var leaving by remember { mutableStateOf<Account?>(null) }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        val close = rememberSheetCloser()
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()) {
            SheetTitle(title)
            Group {
                for (account in organizations.all) {
                    OrganizationRow(
                        account,
                        isOpen = account.key == organizations.open,
                        email = account.email.takeIf { organizations.needsEmail(account) },
                        name = organizations.nameOf(account),
                        onClick = {
                            when {
                                account.key == organizations.open -> close {}

                                account.hasEnded -> close { onLogInAgain(account.key) }

                                else -> {
                                    // It fades in while the sheet goes down.
                                    onOpen(account.key)
                                    close {}
                                }
                            }
                        },
                        onLogOut = { leaving = account },
                    )
                }
            }
            Group { GroupRow(stringResource(R.string.organization_add), icon = R.drawable.ic_symbol_add, onClick = { close(onAdd) }) }
        }
    }
    leaving?.let { account ->
        LogOutDialog(account, organizations.nameOf(account), draftCount, onDismiss = { leaving = null }) {
            leaving = null
            onLogOut(account)
        }
    }
}

/** With an icon, as on the open one's violet it can't be red. */
@Composable
private fun EndedText(ending: Ending, color: Color) = Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    AppIcon(R.drawable.ic_symbol_error, size = with(LocalDensity.current) { 16.sp.toDp() }, tint = color)
    Text(stringResource(ending.label), color = color)
}

private val Ending.label
    get() = when (this) {
        Ending.LOGIN -> R.string.organization_logged_out
        Ending.ACCOUNT_DEACTIVATED -> R.string.organization_account_deactivated
        Ending.ORGANIZATION_DEACTIVATED -> R.string.organization_deactivated
    }

@Composable
private fun OrganizationRow(account: Account, isOpen: Boolean, email: String?, name: String, onClick: () -> Unit, onLogOut: () -> Unit) =
    Box {
        var hasMenu by remember { mutableStateOf(false) }
        val colors = MaterialTheme.colorScheme
        val content: @Composable () -> Unit = { Text(account.organization, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        val below: @Composable () -> Unit = {
            val color = if (isOpen) colors.onPrimaryContainer else colors.onSurfaceVariant
            Column {
                when {
                    account.hasEnded -> EndedText(account.ending, if (isOpen) color else colors.error)
                    account.realmName.isNotBlank() -> Text(account.serverAddress.breakingAfterDots(), color = color)
                }
                if (email != null) Text(email, color = color)
            }
        }
        val end: (@Composable () -> Unit)? = when {
            isOpen -> ({ AppIcon(R.drawable.ic_symbol_check, tint = colors.onPrimaryContainer) })
            account.news.isNotEmpty() -> ({ NewsDot(R.string.organization_has_news) })
            else -> null
        }
        GroupRow(
            Modifier.semantics { selected = isOpen },
            onClick,
            onLongClick = { hasMenu = true },
            onLongClickLabel = stringResource(R.string.more_options),
            isMarked = isOpen,
            below = below,
            end = end,
            content = content,
        )
        val label = stringResource(if (account.hasEnded) R.string.organization_remove else R.string.organization_log_out, name)
        AppMenu(
            hasMenu,
            { hasMenu = false },
            listOf(MenuAction(label, R.drawable.ic_symbol_logout, isDestructive = true, onClick = onLogOut)),
        )
    }

/** With large text an address may have to break, which reads best after a dot. */
internal fun String.breakingAfterDots() = replace(".", ".\u200B")

/** Asks before logging out of [account], or before removing it if its login is over already. [name] is null for the only one. */
@Composable
fun LogOutDialog(account: Account, name: String?, draftCount: suspend (AccountKey) -> Int, onDismiss: () -> Unit, onLogOut: () -> Unit) {
    // Once it's known what's lost, so that nothing moves under the finger.
    val drafts by produceState<Int?>(null, account.key) { value = draftCount(account.key) }
    val count = drafts ?: return
    QuestionDialog(
        Question.LOG_OUT,
        when {
            account.hasEnded -> stringResource(R.string.organization_remove_title, name ?: account.organization)
            name == null -> stringResource(R.string.settings_log_out_title)
            else -> stringResource(R.string.organization_log_out_title, name)
        },
        stringResource(if (account.hasEnded) R.string.organization_remove_short else R.string.settings_log_out),
        onLogOut,
        onDismiss,
        isDestructive = true,
    ) {
        if (!account.hasEnded) {
            val text = if (name == null) R.string.settings_log_out_confirm else R.string.organization_log_out_text
            Text(stringResource(text, account.serverAddress))
        }
        if (count > 0) Text(pluralStringResource(R.plurals.settings_log_out_drafts, count, count))
    }
}
