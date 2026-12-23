package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ArchivedMark
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.closingFirst
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle
import java.text.Collator
import java.time.Instant

private val SidePadding = 20.dp

/** Opens [ChannelInfoSheet] from a channel's menu. */
@Composable
fun ChannelInfoItem(onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(stringResource(R.string.channel_info)) },
    leadingIcon = { AppIcon(R.drawable.ic_symbol_info, tint = ZulixTheme.colors.menuIcon) },
    onClick = onClick,
)

/**
 * What a channel is for and who it's for, from what's known without asking the server: the
 * description, then what the web app says in its channel settings (stream_settings.hbs,
 * channel_type.hbs, channel_permissions.hbs, creator_details.hbs).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelInfoSheet(channel: Channel, realm: RealmState, onDismiss: () -> Unit) =
    AppBottomSheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = SidePadding).padding(bottom = 12.dp)
                .semantics(mergeDescendants = true) { heading() },
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            val style = MaterialTheme.typography.titleMedium
            ChannelSquare(channel, 28.dp, plainSize = 20.dp)
            Text(channel.name, Modifier.weight(1f, fill = false), color = ZulixTheme.colors.textStrong, style = style)
            if (channel.isArchived) ArchivedMark(style)
        }
        HorizontalDivider(color = ZulixTheme.colors.divider)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()
                .padding(horizontal = SidePadding, vertical = 12.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Description(channel, onDismiss)
            Facts(channel, realm)
        }
    }

@Composable
private fun Description(channel: Channel, onDismiss: () -> Unit) {
    val style = messageTextStyle
    val html = channel.renderedDescription
    when {
        channel.description.isBlank() ->
            Text(stringResource(R.string.channel_no_description), color = ZulixTheme.colors.textMuted, style = style)

        html.isNullOrBlank() -> Text(channel.description, color = ZulixTheme.colors.text, style = style)

        else -> CompositionLocalProvider(
            LocalTextStyle provides style.copy(color = ZulixTheme.colors.text),
            LocalContentEnvironment provides LocalContentEnvironment.current.closingFirst(onDismiss),
            // Its pictures have no place on the screen below.
            LocalContainerTransform provides remember { ContainerTransform() },
        ) {
            MessageContentView(remember(html) { parseMessageContent(html) })
        }
    }
}

@Composable
private fun Facts(channel: Channel, realm: RealmState) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    val (kind, access) = when {
        channel.isWebPublic -> R.string.channel_web_public to R.string.channel_web_public_text
        channel.isPrivate -> R.string.channel_private to R.string.channel_private_text
        else -> R.string.channel_public to R.string.channel_public_text
    }
    // Everyone who can see the others' messages sees the old ones too.
    val history = when {
        !channel.historyPublicToSubscribers -> stringResource(R.string.channel_history_protected)
        channel.isPrivate -> stringResource(R.string.channel_history_shared)
        else -> null
    }
    Fact(stringResource(kind), listOfNotNull(stringResource(access), history).joinToString("\n"))
    if (channel.isArchived) Note(stringResource(R.string.channel_archived))
    val posters = posters(channel, realm)
    if (posters != null) Fact(stringResource(R.string.channel_who_can_post), posters)
    channel.subscriberCount?.let { Note(pluralStringResource(R.plurals.channel_subscribers, it, it)) }
    channel.createdAt?.let {
        val date = Times.recentDate(Times.day(Instant.ofEpochSecond(it)), withYear = true)
        val creator = channel.creatorId?.let(realm.users::get)?.name
        Note(
            if (creator == null) {
                stringResource(R.string.channel_created, date)
            } else {
                stringResource(R.string.channel_created_by, creator, date)
            },
        )
    }
}

/** Who may post, groups first, or null if everyone may, or an older server doesn't say. */
@Composable
private fun posters(channel: Channel, realm: RealmState): String? {
    // The setting is new in Zulip 10.0.
    if (realm.featureLevel < 333) return null
    val allowed = channel.rules.canSend
    val groups = allowed.groupIds.mapNotNull(realm.userGroups::get)
    if (groups.any { it.name == "role:everyone" || it.name == "role:internet" }) return null
    val directory = LocalContentEnvironment.current.directory
    val order = Collator.getInstance()
    val names = groups.map(directory::groupName).sortedWith(order) + allowed.userIds.map(realm::userName).sortedWith(order)
    return names.joinToString(", ").ifEmpty { stringResource(R.string.group_role_nobody) }
}

@Composable
private fun Fact(label: String, text: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(label, color = ZulixTheme.colors.text, style = MaterialTheme.typography.bodyMedium)
    Note(text)
}

@Composable
private fun Note(text: String) = Text(text, color = ZulixTheme.colors.textMuted, style = MaterialTheme.typography.bodyMedium)
