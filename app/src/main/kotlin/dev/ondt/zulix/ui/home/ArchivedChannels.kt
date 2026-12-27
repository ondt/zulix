package dev.ondt.zulix.ui.home

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.ChannelSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.ChannelPresses
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.SheetFor
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.settings.FILTERED_FROM
import dev.ondt.zulix.ui.settings.ListFilterField
import dev.ondt.zulix.ui.settings.ListPage
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class ArchivedChannelsViewModel @Inject constructor(shown: ShownLogin, channelTaps: ChannelTapSettings) : ViewModel() {
    val realm: StateFlow<RealmState?> = shown.get().session.state
    val taps: StateFlow<ChannelTaps?> = channelTaps.taps
}

/** The archived channels, yours and the others that you can see. */
@Composable
fun ArchivedChannelsScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: ArchivedChannelsViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val taps by viewModel.taps.collectAsStateWithLifecycle()
    val menuFor = rememberSaveable { mutableStateOf<Int?>(null) }
    val archived = remember(realm.channels, realm.otherChannels) { realm.archivedChannels() }
    val field = rememberTextFieldState()
    val query = field.text.toString().trim()
    val shown = remember(archived, query) { if (query.isEmpty()) archived else archived.filter { it.name.hasWords(query) } }
    ListPage(stringResource(R.string.channels_archived_all), onBack, field) {
        if (archived.size >= FILTERED_FROM) item(key = "filter") { ListFilterField(field, stringResource(R.string.channels_filter)) }
        if (shown.isEmpty()) {
            emptyItem(isAtTop = query.isNotEmpty()) {
                if (query.isEmpty()) {
                    EmptyMessage(R.drawable.ic_symbol_inventory_2, stringResource(R.string.channels_archived_empty))
                } else {
                    NoMatches()
                }
            }
        }
        groupItems(shown, key = { it.id }, contentType = { "channel" }, modifier = { animatedRow() }) { channel, shapes ->
            val presses = browsePresses(channel, realm, taps ?: ChannelTaps(), onNavigate) { menuFor.value = channel.id }
            BrowsedRow(channel, realm, shapes, presses, 0.dp, hasJoin = false, hasFigures = false, isMarked = false) {}
        }
    }
    SheetFor(menuFor) { id, onDismiss -> ChannelSheet(id, realm, onNavigate, onDismiss, ChannelTaps.views) }
}

private fun RealmState.archivedChannels(): List<Channel> =
    (channels.values + otherChannels.values).filter { it.isArchived }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Channel::name))

/** Leads there from a list of others, with how many there are. */
@Composable
internal fun ArchivedRow(count: Int, shapes: ListItemShapes, onOpen: () -> Unit) = ChannelLine(
    shapes,
    ChannelPresses(null, onOpen),
    lead = { AppIcon(R.drawable.ic_symbol_inventory_2, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(R.string.channels_archived_all), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text("$count", color = quiet, style = MaterialTheme.typography.bodyMedium)
    AppIcon(R.drawable.ic_symbol_chevron_right, tint = quiet)
}
