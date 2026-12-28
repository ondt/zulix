package dev.ondt.zulix.ui.channel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.shownVisibility
import dev.ondt.zulix.ui.ContainerTransform
import dev.ondt.zulix.ui.LocalContainerTransform
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.LocalTapAreas
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.TapAreas
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.groupInText
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.tapArea
import dev.ondt.zulix.ui.content.InlineText
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.home.Figure
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.theme.MessageFont
import java.text.Collator
import java.time.Instant

/** Opens [ChannelSheet] from a channel's menu. */
@Composable
fun channelInfoAction(onClick: () -> Unit) = MenuAction(stringResource(R.string.channel_info), R.drawable.ic_symbol_info, onClick = onClick)

/**
 * What a channel is for, in at most two lines, then what kind it is and how many are in it. If that leaves something out, a
 * tap opens the whole description.
 */
@Composable
internal fun ChannelSummary(channel: Channel) {
    var isWhole by rememberSaveable { mutableStateOf(false) }
    val html = channel.renderedDescription?.takeIf { it.isNotBlank() }
    val content = remember(html) { html?.let(::parseMessageContent) }
    val start = remember(content, channel.description) { content?.start() ?: listOf(Inline.Text(channel.description)) }
    // What two lines can't show, such as a list or a picture.
    val leavesOut = remember(content) {
        content != null && content.blocks.any { it !is Block.Paragraph || it.inlines.any { inline -> inline is Inline.Picture } }
    }
    var isCut by remember(channel.description, content) { mutableStateOf(false) }
    val hasMore = channel.description.isNotBlank() && (leavesOut || isCut)
    val open = { isWhole = true }
    val label = stringResource(R.string.channel_more_action)
    Column(
        (if (hasMore) Modifier.clickable(onClickLabel = label, onClick = open) else Modifier)
            .fillMaxWidth().padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        val areas = remember { TapAreas() }
        CompositionLocalProvider(LocalTapAreas provides areas) {
            if (channel.description.isNotBlank() && start.isNotEmpty()) {
                InlineText(
                    start,
                    style = MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onLayout = { isCut = it.hasVisualOverflow },
                )
            }
            // Beside each other, or More below where that doesn't fit, as with large text. A tap on it isn't for a link close by.
            FlowRow(
                Modifier.fillMaxWidth().tapArea(open.takeIf { hasMore }),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val subscribers = channel.subscriberCount?.let { pluralStringResource(R.plurals.channel_subscribers, it, it) }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Note(stringResource(channel.kind))
                    if (subscribers != null) {
                        Figure(
                            R.drawable.ic_symbol_group,
                            "${channel.subscriberCount}",
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            Modifier.clearAndSetSemantics { contentDescription = subscribers },
                            MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                if (hasMore) {
                    Text(
                        stringResource(R.string.channel_more),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
    if (isWhole) DescriptionSheet(channel, content) { isWhole = false }
}

/** The paragraphs it starts with, on the same lines. */
private fun MessageContent.start(): List<Inline> = blocks.takeWhile { it is Block.Paragraph }.flatMapIndexed { index, block ->
    listOfNotNull(Inline.Text(" ").takeIf { index > 0 }) + (block as Block.Paragraph).inlines.filter { it !is Inline.Picture }
}

/** Of a sheet about a channel, whose own sheet holding it opens if it [canHold]. Its symbol is a character of the name, as in top bars. */
@Composable
internal fun ChannelTitle(channel: Channel, canHold: Boolean = false) = SheetTitle { modifier ->
    PathText(
        channel,
        end = null,
        modifier.opensHeld(HasSheet.InChannel(channel.id).takeIf { canHold }),
        style = MaterialTheme.typography.titleLarge,
        channelColor = LocalContentColor.current,
        state = channel.shownVisibility,
        // Muting it in the sheet moves nothing.
        keepsStateRoom = !channel.isArchived,
    )
}

/** All of the description. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DescriptionSheet(channel: Channel, content: MessageContent?, onDismiss: () -> Unit) =
    AppBottomSheet(onDismiss, rememberFullSheetState(), channel.name) {
        ChannelTitle(channel)
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()
                .padding(horizontal = SheetMargin).padding(bottom = 12.dp),
        ) {
            DescriptionText(channel.description, content)
        }
    }

/** A description in a sheet, with what's in it, or the plain [text] of it without that. */
@Composable
internal fun DescriptionText(text: String, content: MessageContent?) {
    val style = MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface)
    if (content == null) {
        Text(text, style = style)
    } else {
        CompositionLocalProvider(
            LocalTextStyle provides style,
            // Its pictures have no place on the screen below.
            LocalContainerTransform provides remember { ContainerTransform() },
        ) { MessageContentView(content) }
    }
}

private val Channel.kind get() = when {
    isWebPublic -> R.string.channel_web_public
    isPrivate -> R.string.channel_private
    else -> R.string.channel_public
}

/**
 * Who a channel is for and who made it, from what's known without asking the server, as the web app says it in its channel
 * settings (channel_type.hbs, channel_permissions.hbs, creator_details.hbs).
 */
@Composable
internal fun ChannelFacts(channel: Channel, realm: RealmState) = Column(
    Modifier.fillMaxWidth().padding(start = SheetMargin, end = SheetMargin, top = 4.dp, bottom = 16.dp),
    Arrangement.spacedBy(12.dp),
) {
    val access = when {
        channel.isWebPublic -> R.string.channel_web_public_text
        channel.isPrivate -> R.string.channel_private_text
        else -> R.string.channel_public_text
    }
    // Everyone who can see the others' messages sees the old ones too.
    val history = when {
        !channel.historyPublicToSubscribers -> stringResource(R.string.channel_history_protected)
        channel.isPrivate -> stringResource(R.string.channel_history_shared)
        else -> null
    }
    Fact(stringResource(channel.kind), listOfNotNull(stringResource(access), history).joinToString(" "))
    val posters = posters(channel, realm)
    if (posters != null) {
        val text = if (posters.isEmpty()) stringResource(R.string.group_role_nobody) else posters.joinToString { NAME }
        Fact(stringResource(R.string.channel_who_can_post), text, posters)
    }
    CreatedBy(channel, realm)
}

/** Who made a channel and when, as far as that's known. */
@Composable
internal fun CreatedBy(channel: Channel, realm: RealmState, modifier: Modifier = Modifier) =
    CreatedBy(channel.creatorId, channel.createdAt, realm, modifier)

/** The same for anything else. [createdAt] is in seconds since 1970. */
@Composable
internal fun CreatedBy(creatorId: Int?, createdAt: Long?, realm: RealmState, modifier: Modifier = Modifier) {
    val date = Times.recentDate(Times.day(Instant.ofEpochSecond(createdAt ?: return)), withYear = true)
    val creator = creatorId?.let(realm.users::get)
    val text = if (creator == null) R.string.channel_created else R.string.channel_created_by
    TextWithNames(
        AnnotatedString(if (creator == null) stringResource(text, date) else stringResource(text, NAME, date)),
        listOfNotNull(creator?.let { personInText(it.id, realm) }),
        modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** Who may post, groups first, or null if everyone may, or an older server doesn't say. */
@Composable
private fun posters(channel: Channel, realm: RealmState): List<NameInText>? {
    // The setting is new in Zulip 10.0.
    if (realm.featureLevel < 333) return null
    val allowed = channel.rules.canSend
    val groups = allowed.groupIds.mapNotNull(realm.userGroups::get)
    if (groups.any { it.name == "role:everyone" || it.name == "role:internet" }) return null
    val order = compareBy<NameInText, String>(Collator.getInstance()) { it.text.text }
    return groups.map { groupInText(it) }.sortedWith(order) + allowed.userIds.map { personInText(it, realm) }.sortedWith(order)
}

@Composable
private fun Fact(label: String, text: String, names: List<NameInText> = emptyList()) =
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        TextWithNames(
            AnnotatedString(text),
            names,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    }

@Composable
private fun Note(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
