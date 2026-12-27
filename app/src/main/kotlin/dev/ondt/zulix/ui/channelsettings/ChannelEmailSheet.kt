package dev.ondt.zulix.ui.channelsettings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.botsPostingIn
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMenu
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetButtons
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState

/** What an email's message has besides its text. The server reads it from the address (email_mirror_helpers.py). */
private enum class EmailPart(val flag: String, val label: Int) {
    SENDER("show-sender", R.string.channel_email_sender_address),
    FOOTER("include-footer", R.string.channel_email_footers),
    QUOTES("include-quotes", R.string.channel_email_quotes),
    HTML("prefer-html", R.string.channel_email_html),
}

/** [address] as the server gave it, with only the [parts] in it. */
private fun withParts(address: String, parts: Set<EmailPart>): String {
    val plain = EmailPart.entries.fold(address) { rest, part -> rest.replace(".${part.flag}", "") }
    return plain.replaceFirst("@", parts.sorted().joinToString("") { ".${it.flag}" } + "@")
}

/** Makes an address whose emails become messages in [channel] (stream_edit.ts show_stream_email_address_modal). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelEmailSheet(channel: Channel, realm: RealmState, viewModel: ChannelSettingsViewModel, onDismiss: () -> Unit) {
    var senderId by rememberSaveable { mutableStateOf<Int?>(null) }
    var parts by rememberSaveable { mutableStateOf(setOf(EmailPart.SENDER)) }
    val gateway = stringResource(R.string.channel_email_gateway)
    val you = stringResource(R.string.you)
    val senders = remember(realm.users, channel, you) {
        listOf(null to gateway, realm.selfUserId to you) + realm.botsPostingIn(channel).map { it.id to it.name }
    }
    val address = viewModel.address(senderId)
    val copy = rememberCopy()
    val title = stringResource(R.string.channel_email)
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = title) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SheetTitle(title)
            Group { GroupMenu(stringResource(R.string.channel_email_sender), senders, senderId, { senderId = it }) }
            GroupHeading(stringResource(R.string.channel_email_parts))
            Group {
                for (part in EmailPart.entries) {
                    GroupSwitch(stringResource(part.label), part in parts, { parts = if (it) parts + part else parts - part })
                }
            }
            // As high as the address, which takes two or three lines.
            ServerContentView(address, Modifier.fillMaxWidth().heightIn(min = 72.dp), isCompact = true) {
                val text = Modifier.padding(horizontal = SheetMargin).padding(bottom = 12.dp)
                if (it.isEmpty()) {
                    // The server has no address for them.
                    Text(stringResource(R.string.channel_email_off), text, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    SelectionContainer(text) { Text(withParts(it, parts), style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
        SheetButtons {
            MainButton(
                stringResource(R.string.channel_email_copy),
                { address.value?.let { copy(withParts(it, parts)) } },
                enabled = !address.value.isNullOrEmpty(),
            )
        }
    }
}
