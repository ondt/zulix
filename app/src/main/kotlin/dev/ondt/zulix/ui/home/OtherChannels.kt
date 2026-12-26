package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.channel.ChannelSheetViewModel
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.SteadyColumn
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.isLargeFont
import dev.ondt.zulix.ui.components.rememberNotYet

// The channels you aren't subscribed to and those that are archived, as in the web app's list of all channels (stream_settings_ui.ts).

/** Which of the channels that aren't in [ChannelsTab]. */
internal enum class OtherChannels(val empty: Int) {
    AVAILABLE(R.string.channels_available_empty),
    ARCHIVED(R.string.channels_archived_empty),
}

/** What a screen of them holds. [query] is what's typed to find one. */
// TODO: a screen with it, and a way there.
@Composable
internal fun OtherChannelList(
    which: OtherChannels,
    query: String,
    realm: RealmState,
    tap: ChannelAction,
    listState: LazyListState,
    listPadding: PaddingValues,
    onNavigate: (Screen) -> Unit,
    /** The same that the sheet has. */
    actions: ChannelSheetViewModel = hiltViewModel(),
) {
    val notYet = rememberNotYet()
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val onMenu = { channel: Channel -> menuFor.value = channel.id }
    val all = remember(realm.channels, realm.otherChannels, which) {
        when (which) {
            OtherChannels.AVAILABLE -> realm.availableChannels()
            OtherChannels.ARCHIVED -> realm.archivedChannels()
        }
    }
    val found = remember(all, query) { if (query.isEmpty()) all else all.filter { it.name.hasWords(query) } }
    val canCreate = which == OtherChannels.AVAILABLE && query.isEmpty()
    SteadyColumn(Modifier.fillMaxSize().imePadding(), listState, listPadding) {
        // Null: the row to create one.
        groupItems(
            (if (canCreate) listOf(null) else emptyList()) + found,
            key = { it?.id ?: "create" },
            contentType = { if (it == null) "create" else "other" },
            modifier = { animatedRow() },
        ) { channel, shapes ->
            when {
                channel == null -> CreateRow(shapes, notYet)

                which == OtherChannels.AVAILABLE ->
                    AvailableRow(channel, realm, tap, shapes, onNavigate, onMenu) { actions.subscribe(channel) }

                else -> ArchivedRow(channel, tap, shapes, onNavigate, onMenu)
            }
        }
        if (found.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                if (query.isEmpty()) {
                    NothingHere(R.drawable.ic_symbol_tag, which.empty)
                } else {
                    NothingHere(R.drawable.ic_symbol_filter_alt, R.string.channels_none_found)
                }
            }
        }
    }
    SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, realm, onNavigate, onDismiss, ChannelTaps.views - tap) }
}

/** Not Material's violet, which would make the button of every row look chosen. */
@Composable
private fun tonalColors() =
    ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface)

@Composable
private fun CreateRow(shapes: ListItemShapes, onCreate: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onCreate),
    lead = { AppIcon(R.drawable.ic_symbol_add_circle, tint = MaterialTheme.colorScheme.primary) },
) {
    Text(
        stringResource(R.string.channels_create),
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** One you aren't subscribed to: how many are, what it's about, and a button to join them where you may. */
@Composable
private fun AvailableRow(
    channel: Channel,
    realm: RealmState,
    tap: ChannelAction,
    shapes: ListItemShapes,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
    onSubscribe: () -> Unit,
) {
    val isLarge = isLargeFont()
    val subscribe = @Composable {
        FilledTonalButton(
            onSubscribe,
            ButtonDefaults.shapes(),
            colors = tonalColors(),
        ) { Text(stringResource(R.string.channels_subscribe), maxLines = 1) }
    }
    val canSubscribe = remember(realm, channel) { realm.canRead(channel) }
    ChannelLine(
        shapes,
        channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
        lead = { ChannelIcon(channel, size = 20.dp) },
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            ChannelName(channel.name, isUnread = false)
            val subscribers = channel.subscriberCount?.let { pluralStringResource(R.plurals.channel_subscribers, it, it) }
            val description = channel.description.replace('\n', ' ').trim()
            val about = when {
                subscribers == null -> description
                description.isEmpty() -> subscribers
                else -> stringResource(R.string.channels_about, subscribers, description)
            }
            if (about.isNotEmpty()) {
                Text(
                    about,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (canSubscribe && isLarge) subscribe()
        }
        if (canSubscribe && !isLarge) {
            Spacer(Modifier.width(12.dp))
            subscribe()
        }
    }
}

@Composable
private fun ArchivedRow(
    channel: Channel,
    tap: ChannelAction,
    shapes: ListItemShapes,
    onNavigate: (Screen) -> Unit,
    onMenu: (Channel) -> Unit,
) = ChannelLine(
    shapes,
    channelPresses(channel, onNavigate, tap, { onMenu(channel) }),
    lead = { ChannelIcon(channel, size = 20.dp) },
) { ChannelName(channel.name, isUnread = false, Modifier.weight(1f)) }
