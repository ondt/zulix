package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.channel.DescriptionText
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.HalfOpenSheet
import dev.ondt.zulix.ui.components.ListedChannel
import dev.ondt.zulix.ui.components.MentionAndCount
import dev.ondt.zulix.ui.components.MutedRow
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold

/**
 * A folder of channels, from holding its heading: what it's for and every channel in it that you can see, as the web app's
 * "View channels" lists them. A tap on one opens its sheet as the next step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderSheet(folderId: Int, realm: RealmState, onDismiss: () -> Unit, reader: CountReader = countReader()) {
    val folder = realm.folders[folderId]
    if (folder == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val (yours, others) = remember(folderId, realm.channels, realm.otherChannels, realm.unreads, realm.topicVisibility) {
        realm.channelsIn(folderId)
    }
    val unread = remember(folderId, realm.channels, realm.unreads) {
        realm.unreads.byConversation.keys.filter { topic ->
            (topic as? Conversation.Topic)?.let { realm.channels[it.channelId]?.folderId == folderId } == true
        }
    }
    // As it opened. The rows below would move as you go to touch them.
    val hadUnread = remember(folderId) { unread.isNotEmpty() }
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val content = remember(folder.renderedDescription) { folder.renderedDescription.takeIf { it.isNotBlank() }?.let(::parseMessageContent) }
    HalfOpenSheet(onDismiss) {
        val leave = rememberStepCloser()
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 4.dp)) {
            item(key = "title") { SheetTitle(AnnotatedString(folder.name), start = { AppIcon(R.drawable.ic_symbol_folder) }) }
            if (folder.description.isNotBlank()) {
                item(key = "description") {
                    Box(Modifier.fillMaxWidth().padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp)) {
                        DescriptionText(folder.description, content)
                    }
                }
            }
            if (hadUnread) {
                item(key = "read") {
                    Group {
                        GroupRow(
                            stringResource(R.string.mark_all_read),
                            onClick = { isAsking = true },
                            isEnabled = unread.isNotEmpty(),
                            icon = R.drawable.ic_symbol_mark_chat_read,
                        )
                    }
                }
            }
            if (yours.isNotEmpty()) {
                item(key = "yours") { GroupHeading(stringResource(R.string.channels_subscribed_count, yours.size)) }
                groupItems(yours, key = { it.channel.id }, contentType = { "channel" }) { row, shapes ->
                    MutedRow(row.channel.isMuted) {
                        ListedChannel(
                            row.channel,
                            shapes,
                            iconRoom = IconRoom,
                            isUnread = row.unread > 0 && !row.countsOnlyMuted && !row.channel.isMuted,
                            end = if (row.unread == 0) null else ({ Unread(row) { reader.read(row.channel, row.counted) } }),
                        )
                    }
                }
            }
            if (others.isNotEmpty()) {
                item(key = "others") { GroupHeading(stringResource(R.string.channels_not_subscribed_count, others.size)) }
                groupItems(others, key = { it.id }, contentType = { "channel" }) { channel, shapes ->
                    ListedChannel(channel, shapes, iconRoom = IconRoom)
                }
            }
            if (yours.isEmpty() && others.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.folder_empty),
                        Modifier.padding(start = SheetMargin, end = SheetMargin, bottom = 12.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (isAsking) {
            val count = remember { unread.sumOf(realm.unreads::count) }
            QuestionDialog(
                Question.MARK_FOLDER_READ,
                stringResource(R.string.count_read_title, folder.name),
                stringResource(R.string.mark_read_confirm),
                onConfirm = {
                    isAsking = false
                    leave { reader.readNow(unread) }
                },
                onDismiss = { isAsking = false },
            ) { Text(pluralStringResource(R.plurals.mark_read_count, count, count)) }
        }
    }
}

/** As wide as the icon of the row above the channels, so that their names are in line with its text. */
private val IconRoom = 24.dp

@Composable
private fun Unread(row: ChannelRow, onMarkRead: () -> Unit) {
    val hold = rememberHold(HasSheet.InChannel(row.channel.id))
    MentionAndCount(row.hasMention, isMuted = row.countsOnlyMuted, onlyMuted = row.mentionsOnlyMuted) {
        UnreadCount(row.unread, isMuted = it, onMarkRead = onMarkRead) { hold?.onHold?.invoke() }
    }
}
