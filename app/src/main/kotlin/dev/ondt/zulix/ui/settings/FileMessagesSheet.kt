package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ApiMessage
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PersonName
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isSheetStepOpen
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetLeaver
import dev.ondt.zulix.ui.home.ConversationPath
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.reminders.GoneStatus
import dev.ondt.zulix.ui.toMessage
import dev.ondt.zulix.ui.use24HourTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant

/** Where a message is, who wrote it and when. */
class MessagePlace(val conversation: Conversation, val senderId: Int, val senderName: String, val sentAt: Instant)

/** What's known of the messages [ids], which a file is in: first of those saved on the phone, then of the others from the server. */
@Stable
class FileMessages(ids: Collection<Long>, private val session: ZulipSession, private val selfUserId: Int, scope: CoroutineScope) {
    /** The newest first. */
    val ids = ids.sortedDescending()

    /** Null until they're read. */
    private var saved by mutableStateOf<Map<Long, MessagePlace>?>(null)
    private val others = ServerContent(scope, session.status) { ask(this.ids - saved.orEmpty().keys) }

    private val following = scope.launch {
        session.store.changes.onSubscription { readSaved() }.collect { change ->
            if (this@FileMessages.ids.any { it in change.updated || it in change.inserted }) readSaved()
        }
    }

    val error get() = others.error

    /** Whether each is known, or that you can't see it. */
    val isComplete get() = saved != null && ids.all { get(it) != null || isHidden(it) }

    /** Null while it isn't known, or if [isHidden]. */
    operator fun get(id: Long): MessagePlace? = saved?.get(id) ?: others.value?.get(id)

    /** Whether the server said that you can't see it. */
    fun isHidden(id: Long) = others.value.let { it != null && id !in it } && id !in saved.orEmpty()

    fun retry() = others.load()

    fun close() {
        following.cancel()
        others.close()
    }

    private suspend fun readSaved() {
        val read = ids.mapNotNull { id -> session.savedPlace(id)?.let { id to it } }.toMap()
        saved = read
        if (read.size < ids.size) others.start()
    }

    private suspend fun ask(missing: List<Long>): Map<Long, MessagePlace> {
        val received = session.api.messages(missing).associate { it.id to it.place(selfUserId) }
        // Those of a channel you weren't in at the time are only given one by one.
        return received + (missing - received.keys).mapNotNull { id ->
            try {
                id to session.api.message(id).place(selfUserId)
            } catch (e: ZulipException) {
                if (e.httpStatus !in GoneStatus) throw e
                null
            }
        }
    }
}

/** Of a message that's saved on the phone, unless it may have been moved unseen. */
internal suspend fun ZulipSession.savedPlace(id: Long): MessagePlace? = try {
    savedMessage(id)?.let { MessagePlace(it.conversation, it.senderId, it.senderName, Instant.ofEpochSecond(it.timestamp)) }
} catch (_: IOException) {
    null // the saved messages can't be read
}

internal fun ApiMessage.place(selfUserId: Int) =
    MessagePlace(conversation(selfUserId), senderId, senderFullName, Instant.ofEpochSecond(timestamp))

/**
 * The messages that a file is in, as a step of its sheet. Those you can't see are one row at the end. How many they are is only
 * known once the server has answered, so until then nothing shows below the first one it's asked for, and the list keeps the
 * height it had. If the server can't be reached, those that are known come first, and stay there. All rows are equally high.
 * So none moves as others are found.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileMessagesSheet(messages: FileMessages?, realm: RealmState, onNavigate: (Screen) -> Unit, onDismiss: () -> Unit) {
    val ids = messages?.ids.orEmpty()
    val title = pluralStringResource(R.plurals.uploads_messages, ids.size, ids.size)
    val error = messages?.error
    AppBottomSheet(onDismiss, rememberFullSheetState(), title, isReady = messages?.isComplete == true || error != null) {
        val goTo = rememberSheetLeaver()
        val (hidden, shown) = ids.partition { messages?.isHidden(it) == true }
        var foundFirst by remember { mutableStateOf<List<Long>?>(null) }
        val top = foundFirst ?: if (error != null) shown.filter { messages[it] != null } else emptyList()
        if (error != null && foundFirst == null) SideEffect { foundFirst = top }
        val rows = top + (shown - top.toSet())
        val firstUnknown = rows.indexOfFirst { messages?.get(it) == null }
        var heightBefore by remember { mutableIntStateOf(0) }
        var keepsHeight by remember { mutableStateOf(false) }
        val isOpen = isSheetStepOpen()
        // An answer that comes before the step shows leaves no empty room.
        if (firstUnknown >= 0 && isOpen) SideEffect { keepsHeight = true }
        SheetTitle(title)
        LazyColumn(
            Modifier
                .weight(1f, fill = false)
                .onSizeChanged { if (firstUnknown >= 0) heightBefore = it.height }
                .heightIn(min = if (keepsHeight) with(LocalDensity.current) { heightBefore.toDp() } else 0.dp),
            contentPadding = PaddingValues(bottom = 4.dp),
        ) {
            // Null is the row for those you can't see.
            val all = if (hidden.isEmpty()) rows else rows + null
            groupItems(all, key = { it ?: "hidden" }) { id, shapes ->
                if (id == null) {
                    LineRow(pluralStringResource(R.plurals.uploads_messages_hidden, hidden.size, hidden.size), below = null, shapes)
                    return@groupItems
                }
                val index = rows.indexOf(id)
                val place = messages?.get(id)
                when {
                    index == firstUnknown && error != null ->
                        LineRow(errorMessage(error), stringResource(R.string.retry), shapes, onClick = messages::retry)

                    index == firstUnknown -> LineRow(stringResource(R.string.person_loading), "", shapes)

                    firstUnknown in 0..<index -> LineRow("", "", shapes)

                    place != null -> PlaceRow(place, realm, shapes) {
                        goTo { onNavigate(place.conversation.toMessage(id)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(place: MessagePlace, realm: RealmState, shapes: ListItemShapes, onOpen: () -> Unit) = GroupRow(
    onClick = onOpen,
    shapes = shapes,
    hold = rememberHold(HasSheet.Talk(place.conversation)),
    below = {
        val date = Times.shortDate(Times.day(place.sentAt))
        val time = Times.time(place.sentAt, use24HourTime(realm.settings))
        // A long name is cut, never the time.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val sender = Modifier.weight(1f)
            if (place.senderId in realm.mutedUserIds || place.senderId !in realm.users) {
                val name = if (place.senderId in realm.users) stringResource(R.string.widget_muted_user) else place.senderName
                Text(name, sender, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                PersonName(place.senderId, realm, sender)
            }
            Text(stringResource(R.string.uploads_message_when, date, time), maxLines = 1)
        }
    },
) { ConversationPath(place.conversation, realm, maxLines = 1) }

/** In the place of a message that isn't known. Without an [onClick] it's only a text, or room for one. */
@Composable
private fun LineRow(text: String, below: String?, shapes: ListItemShapes, onClick: (() -> Unit)? = null) = GroupRow(
    onClick = onClick ?: {},
    modifier = if (onClick != null) Modifier else Modifier.clearAndSetSemantics { if (text.isNotEmpty()) contentDescription = text },
    isEnabled = onClick != null,
    shapes = shapes,
    below = below?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
) {
    // Not the color of what's disabled: it's there to be read.
    val color = if (onClick != null) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant
    Text(text, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
