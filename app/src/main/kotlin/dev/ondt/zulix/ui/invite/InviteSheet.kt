package dev.ondt.zulix.ui.invite

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canCreateInviteLinks
import dev.ondt.zulix.core.session.canInviteByEmail
import dev.ondt.zulix.core.session.needsEmailToInvite
import dev.ondt.zulix.ui.InviteWay
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver

/** The ways to invite that the organization lets you use, and the invitations that are still open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InviteSheet(
    realm: RealmState,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
    viewModel: InvitationsViewModel = hiltViewModel(),
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.invite_users)) {
    val goTo = rememberSheetLeaver()
    LaunchedEffect(viewModel) { viewModel.invitations.load() }
    val canStart = !realm.needsEmailToInvite
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
        SheetTitle(stringResource(R.string.invite_users))
        if (!canStart) {
            Text(
                stringResource(R.string.invite_needs_email),
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Group {
            if (realm.canInviteByEmail) {
                GroupRow(
                    stringResource(R.string.invite_by_email),
                    onClick = { goTo { onNavigate(Screen.Invite(InviteWay.EMAIL)) } },
                    icon = R.drawable.ic_symbol_mail,
                    isEnabled = canStart,
                )
            }
            if (realm.canCreateInviteLinks) {
                GroupRow(
                    stringResource(R.string.invite_by_link),
                    onClick = { goTo { onNavigate(Screen.Invite(InviteWay.LINK)) } },
                    icon = R.drawable.ic_symbol_link,
                    isEnabled = canStart,
                )
            }
            // At the end of its line, so that nothing moves once it's known.
            val count = viewModel.invitations.value?.size
            GroupRow(
                stringResource(R.string.invitations),
                onClick = { goTo { onNavigate(Screen.Invitations) } },
                icon = R.drawable.ic_symbol_history,
                end = {
                    if (count != null) {
                        val spoken = pluralStringResource(R.plurals.invitations_open, count, count)
                        Text("$count", Modifier.semantics { contentDescription = spoken }, style = MaterialTheme.typography.bodyMedium)
                    }
                },
            )
        }
    }
}

/** Lets you send a text with any app. */
@Composable
internal fun rememberShare(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            context.startActivity(Intent.createChooser(send, null))
        }
    }
}
