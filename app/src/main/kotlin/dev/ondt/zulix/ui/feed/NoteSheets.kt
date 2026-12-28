package dev.ondt.zulix.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberSheetLeaver

/** Why messages stay unread in a feed, and what can be done about it. */
@Composable
internal fun UnreadNoteSheet(reason: UnreadReason, onChangeSetting: () -> Unit, onTurnOff: () -> Unit, onDismiss: () -> Unit) = NoteSheet(
    stringResource(R.string.stays_unread),
    {
        Text(
            stringResource(
                when (reason) {
                    UnreadReason.NEVER -> R.string.stays_unread_never
                    UnreadReason.NO_CONVERSATION -> R.string.stays_unread_no_conversation
                    UnreadReason.PAUSED -> R.string.stays_unread_paused
                    UnreadReason.OLDER_UNREAD -> R.string.stays_unread_older
                },
            ),
        )
    },
    onDismiss,
) { close, leave ->
    if (reason == UnreadReason.NEVER || reason == UnreadReason.NO_CONVERSATION) {
        GroupRow(
            stringResource(R.string.stays_unread_change),
            icon = R.drawable.ic_symbol_settings,
            onClick = { leave(onChangeSetting) },
        )
    }
    GroupRow(
        stringResource(R.string.stays_unread_turn_off),
        icon = R.drawable.ic_symbol_visibility_off,
        onClick = { close(onTurnOff) },
    )
}

/** What it means not to be subscribed to the [channel] that's open. */
@Composable
internal fun UnsubscribedNoteSheet(
    channel: Channel,
    isLoading: Boolean,
    onSubscribe: () -> Unit,
    /** Null for its list of topics. */
    onLoadUpdates: (() -> Unit)?,
    onDismiss: () -> Unit,
) = NoteSheet(
    stringResource(R.string.feed_not_subscribed_short),
    {
        TextWithNames(
            AnnotatedString(
                stringResource(
                    if (onLoadUpdates == null) R.string.topics_not_subscribed_about else R.string.feed_not_subscribed_about,
                    NAME,
                ),
            ),
            listOf(channelInText(channel)),
        )
    },
    onDismiss,
) { close, _ ->
    GroupRow(stringResource(R.string.subscribe), icon = R.drawable.ic_symbol_add_circle, onClick = { close(onSubscribe) })
    if (onLoadUpdates != null) {
        GroupRow(
            stringResource(R.string.feed_load_updates),
            icon = R.drawable.ic_symbol_refresh,
            isEnabled = !isLoading,
            onClick = { close(onLoadUpdates) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteSheet(
    title: String,
    about: @Composable () -> Unit,
    onDismiss: () -> Unit,
    /** With what closes the sheet first, and what leaves it for a screen. */
    rows: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit, leave: (navigate: () -> Unit) -> Unit) -> Unit,
) = AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
    val close = rememberSheetCloser()
    val leave = rememberSheetLeaver()
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        SheetTitle(AnnotatedString(title), below = { Box(Modifier.padding(top = 4.dp)) { about() } })
        Group { rows(close, leave) }
    }
}
