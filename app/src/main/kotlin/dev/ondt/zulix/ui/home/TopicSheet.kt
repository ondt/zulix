package dev.ondt.zulix.ui.home

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.isResolved
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canMoveOutOf
import dev.ondt.zulix.core.session.canMoveWithin
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChoiceGroup
import dev.ondt.zulix.ui.components.rememberNotYet
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.launch

/**
 * The web app's topic menu (left_sidebar_topic_actions_popover.hbs), from a long press on a topic in a
 * list: its visibility, then what else can be done with it. For a direct message, only marking it read.
 * [link] is the topic's address, if it has one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicSheet(
    conversation: Conversation,
    realm: RealmState,
    link: String?,
    sheet: SheetState,
    onVisibility: (Conversation.Topic, TopicVisibility) -> Unit,
    onMarkRead: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val notYet = rememberNotYet()
    fun close(then: suspend () -> Unit = {}) {
        scope.launch {
            then()
            sheet.hide()
            onDismiss()
        }
    }
    val topic = conversation as? Conversation.Topic
    val channel = topic?.let { realm.channel(it.channelId) }
    val isOpen = channel?.isArchived == false
    AppBottomSheet(onDismiss, sheet, ZulixTheme.colors.sheet) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(
                conversationName(conversation, realm),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { heading() },
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                fontStyle = conversation.nameStyle,
            )
            if (topic != null) {
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelIcon(channel, size = 16.dp)
                    Text(
                        channel?.name ?: stringResource(R.string.unknown_channel),
                        color = ZulixTheme.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            // The web app's switcher; Unmute only where it means something, as there. Since Zulip 7.0.
            if (topic != null && isOpen && topic.channelId in realm.channels && realm.featureLevel >= 170) {
                val visibility = realm.visibility(topic)
                val choices = listOfNotNull(
                    TopicVisibility.MUTED,
                    TopicVisibility.INHERIT,
                    TopicVisibility.UNMUTED.takeIf { channel.isMuted || visibility == TopicVisibility.UNMUTED },
                    TopicVisibility.FOLLOWED,
                )
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    ChoiceGroup(
                        choices.map { it to stringResource(it.label) },
                        visibility,
                        { onVisibility(topic, it) },
                        icon = { it.symbol },
                    )
                }
            }
            Column(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                if (realm.unreads.count(conversation) > 0) {
                    SheetAction(R.string.mark_all_read, R.drawable.ic_symbol_mark_chat_read) { close(then = { onMarkRead() }) }
                }
                if (topic != null) TopicActions(topic, realm, isOpen, link, notYet) { text -> close { clipboard.setClipEntry(text) } }
            }
        }
    }
}

// TODO: build what only says it isn't available yet: marking as resolved, a topic's links, unstarring all
//  of its messages and moving it. The web app hides the second and third where there's nothing to show or
//  unstar; and marking as resolved where can_resolve_topics_group doesn't let you.
@Composable
private fun TopicActions(
    topic: Conversation.Topic,
    realm: RealmState,
    isOpen: Boolean,
    link: String?,
    notYet: () -> Unit,
    onCopy: (ClipEntry) -> Unit,
) {
    // The web app offers it for any topic but the general chat, which has no name to put the check on.
    if (isOpen && topic.topic.isNotEmpty()) {
        SheetAction(if (topic.isResolved) R.string.topic_unresolve else R.string.topic_resolve, R.drawable.ic_symbol_check, notYet)
    }
    if (link != null) {
        SheetAction(R.string.copy_link_to_topic, R.drawable.ic_symbol_link) { onCopy(ClipEntry(ClipData.newPlainText(null, link))) }
    }
    SheetAction(R.string.topic_view_links, R.drawable.ic_symbol_dataset_linked, notYet)
    if (realm.starred.isNotEmpty()) SheetAction(R.string.topic_unstar_all, R.drawable.ic_symbol_star, notYet)
    val channel = realm.channel(topic.channelId) ?: return
    val move = when {
        realm.canMoveOutOf(channel) -> R.string.topic_move
        realm.canMoveWithin(channel) -> R.string.topic_rename
        else -> return
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = ZulixTheme.colors.divider)
    SheetAction(move, R.drawable.ic_symbol_drive_file_move, notYet)
}

@Composable
private fun SheetAction(text: Int, @DrawableRes icon: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    AppIcon(icon, size = 24.dp, tint = ZulixTheme.colors.textMuted)
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
}

/** The topic, or the names in a direct conversation as the web app sorts them. */
@Composable
internal fun conversationName(conversation: Conversation, realm: RealmState): AnnotatedString = when (conversation) {
    is Conversation.Topic -> topicNameText(conversation.topic, realm)
    is Conversation.Direct -> AnnotatedString(realm.directNames(conversation).joinToString(", "))
}

/** As on the redesigned screens, with Material's bells for the two the web app has bells for. */
@get:DrawableRes
internal val TopicVisibility.symbol get() = when (this) {
    TopicVisibility.MUTED -> R.drawable.ic_symbol_notifications_off
    TopicVisibility.UNMUTED -> R.drawable.ic_symbol_notifications
    TopicVisibility.INHERIT, TopicVisibility.FOLLOWED -> icon
}

private val TopicVisibility.label get() = when (this) {
    TopicVisibility.MUTED -> R.string.topic_visibility_mute
    TopicVisibility.INHERIT -> R.string.topic_visibility_default
    TopicVisibility.UNMUTED -> R.string.topic_visibility_unmute
    TopicVisibility.FOLLOWED -> R.string.topic_visibility_follow
}
