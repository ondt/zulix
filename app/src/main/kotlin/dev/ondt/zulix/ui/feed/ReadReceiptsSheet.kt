package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canViewReadReceipts
import dev.ondt.zulix.core.session.reactor
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.loadingSemantics
import dev.ondt.zulix.ui.theme.ZulixTheme
import java.io.IOException
import java.text.Collator

/** Zulip's own bot, whose messages have no read receipts. */
private const val NOTIFICATION_BOT = "notification-bot@zulip.com"

private val SidePadding = PersonRowSizes.SidePadding

/** So that the sheet doesn't jump much as the people come in. */
private val MinHeight = 168.dp

/**
 * Who has read [message], by name, as the web app's read_receipts.ts shows it. The web app asks
 * the server again every minute while it's open; this asks once, and again after a failure when
 * told to. The server leaves out the sender, people who don't share it, and anyone muted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadReceiptsSheet(message: Message, realm: RealmState, load: suspend (messageId: Long) -> List<Int>, onDismiss: () -> Unit) {
    val note = when {
        realm.users[message.senderId]?.email == NOTIFICATION_BOT -> stringResource(R.string.read_receipts_notification_bot)
        !realm.canViewReadReceipts -> stringResource(R.string.read_receipts_disabled)
        else -> null
    }
    var attempt by remember { mutableIntStateOf(0) }
    var readers by remember { mutableStateOf<List<Int>?>(null) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    if (note == null) {
        LaunchedEffect(message.id, attempt) {
            error = null
            try {
                readers = load(message.id)
            } catch (e: IOException) {
                error = e
            } catch (e: ZulipException) {
                error = e
            }
        }
    }

    // Opens in full, as the list's height is limited below.
    AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val ids = readers
        val failure = error
        Column(Modifier.fillMaxWidth().padding(start = SidePadding, end = SidePadding, bottom = 8.dp)) {
            Text(
                stringResource(R.string.read_receipts),
                Modifier.semantics { heading() },
                color = ZulixTheme.colors.textStrong,
                style = MaterialTheme.typography.titleMedium,
            )
            when {
                note != null -> Info(note)
                ids?.isEmpty() == true -> Info(stringResource(R.string.read_receipts_nobody))
                ids != null -> ReadBy(ids.size)
            }
        }
        when {
            note != null || ids?.isEmpty() == true -> Box(Modifier.padding(bottom = SidePadding))

            ids != null -> {
                HorizontalDivider(color = ZulixTheme.colors.divider)
                Readers(ids, realm)
            }

            failure != null -> Column(Modifier.fillMaxWidth().heightIn(min = MinHeight).padding(horizontal = SidePadding)) {
                Text(stringResource(R.string.read_receipts_failed), color = ZulixTheme.colors.error)
                Text(errorMessage(failure), Modifier.padding(top = 4.dp), color = ZulixTheme.colors.textMuted)
                TextButton({ attempt++ }, Modifier.padding(vertical = 8.dp).align(Alignment.End)) { Text(stringResource(R.string.retry)) }
            }

            else -> Box(Modifier.fillMaxWidth().heightIn(min = MinHeight).loadingSemantics(), Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun Info(text: String) =
    Text(text, Modifier.padding(top = 4.dp), color = ZulixTheme.colors.textMuted, style = MaterialTheme.typography.bodyLarge)

/** "This message has been read by 3 people:", where "read" opens the help page. */
@Composable
private fun ReadBy(count: Int) {
    val open = LocalContentEnvironment.current.onOpenLink
    val read = stringResource(R.string.read_receipts_read)
    val text = pluralStringResource(R.plurals.read_receipts_info, count, read, count)
    val link = ZulixTheme.colors.link
    Text(
        remember(text, read, link, open) {
            val start = text.indexOf(read)
            buildAnnotatedString {
                append(text.substring(0, start))
                withLink(
                    LinkAnnotation.Clickable("help", TextLinkStyles(SpanStyle(link, textDecoration = TextDecoration.Underline))) {
                        open("/help/read-receipts")
                    },
                ) { append(read) }
                append(text.substring(start + read.length))
            }
        },
        Modifier.padding(top = 4.dp),
        color = ZulixTheme.colors.textMuted,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun Readers(ids: List<Int>, realm: RealmState) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val people = remember(ids, realm.users, realm.mutedUserIds) {
        // You're here by name too, as in the web app.
        ids.map { realm.reactor(it).copy(isYou = false) }.sortedWith(
            compareBy<Reactor, String>(Collator.getInstance()) { it.name.orEmpty() },
        )
    }
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(min = MinHeight, max = if (maxHeight < 480.dp) maxHeight else maxHeight * 0.7f),
        contentPadding = PaddingValues(vertical = PersonRowSizes.VerticalPadding),
    ) {
        items(people, key = { it.userId }) { PersonRow(it, realm) }
    }
}
