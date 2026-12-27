package dev.ondt.zulix.ui.bots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canReactivate
import dev.ondt.zulix.data.FileDownloads
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PersonName
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.sheet

/** What you can do with [bot], which is yours. Its key and the questions show on top of it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotSheet(
    bot: User,
    realm: RealmState,
    viewModel: BotsViewModel,
    onNavigate: (Screen) -> Unit,
    onAsk: (BotQuestion) -> Unit,
    onDismiss: () -> Unit,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title = bot.name) {
    val goTo = rememberSheetLeaver()
    val request = viewModel.request
    val isFree = !request.isRunning
    val webhook = bot.botType == BotType.OUTGOING_WEBHOOK
    // It may have changed since, as the server isn't asked to tell.
    LaunchedEffect(bot.id, webhook) { if (webhook) viewModel.webhooks.load() }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 4.dp)) {
        // The picture is higher than the title's line, so the row makes room for it.
        SheetTitle { modifier ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                UserPicture(bot, 64.dp)
                Column {
                    PersonName(bot.id, realm, modifier.opensHeld(bot.sheet()), style = MaterialTheme.typography.titleLarge)
                    CompositionLocalProvider(
                        LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
                        LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                    ) {
                        Text(bot.email)
                        Text(stringResource(typeName(bot)))
                        // Its place is kept until it's there.
                        if (webhook) Text(viewModel.webhooks.value?.get(bot.id)?.url.orEmpty())
                    }
                }
            }
        }
        Group {
            GroupRow(
                stringResource(R.string.bot_edit),
                onClick = { goTo { onNavigate(Screen.BotForm(bot.id)) } },
                icon = R.drawable.ic_symbol_edit,
            )
            if (!bot.isActive) {
                if (realm.canReactivate(bot)) {
                    GroupRow(
                        stringResource(R.string.bot_reactivate),
                        onClick = { onAsk(BotQuestion.REACTIVATE) },
                        icon = R.drawable.ic_symbol_restart_alt,
                    )
                }
                return@Group
            }
            if (bot.botType == BotType.INCOMING_WEBHOOK) {
                GroupRow(
                    stringResource(R.string.bot_url),
                    onClick = { goTo { onNavigate(Screen.IntegrationUrl(bot.id)) } },
                    icon = R.drawable.ic_symbol_link,
                    summary = stringResource(R.string.bot_url_summary),
                )
            }
            GroupRow(
                stringResource(R.string.bot_key_show),
                onClick = { viewModel.showKey(bot) },
                icon = R.drawable.ic_symbol_key,
                isEnabled = isFree,
            )
            GroupRow(stringResource(R.string.bot_key_renew), onClick = { onAsk(BotQuestion.NEW_KEY) }, icon = R.drawable.ic_symbol_refresh)
            if (FileDownloads.canSave) {
                GroupRow(
                    stringResource(R.string.bot_file_save),
                    onClick = { viewModel.makeFile(bot, isShared = false) },
                    icon = R.drawable.ic_symbol_download,
                    isEnabled = isFree,
                )
            }
            GroupRow(
                stringResource(R.string.bot_file_share),
                onClick = { viewModel.makeFile(bot, isShared = true) },
                icon = R.drawable.ic_symbol_share,
                isEnabled = isFree,
            )
        }
        if (!bot.isActive) return@Column
        request.error?.let { RequestError(errorMessage(it), Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp)) }
        Group {
            GroupRow(
                stringResource(R.string.bot_deactivate),
                onClick = { onAsk(BotQuestion.DEACTIVATE) },
                icon = R.drawable.ic_symbol_person_off,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
