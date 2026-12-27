package dev.ondt.zulix.ui.invite

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.channelsToInviteTo
import dev.ondt.zulix.core.session.defaultChannels
import dev.ondt.zulix.core.session.groupsToInviteTo
import dev.ondt.zulix.ui.InviteWay
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.FilterStrip
import dev.ondt.zulix.ui.home.FilterTopBar
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.home.NothingFiltered
import dev.ondt.zulix.ui.home.hasWords
import dev.ondt.zulix.ui.home.rememberStripScroll
import dev.ondt.zulix.ui.home.typed
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.rememberSlices
import dev.ondt.zulix.ui.sliced
import dev.ondt.zulix.ui.whocan.GroupAndButtons
import dev.ondt.zulix.ui.whocan.PictureSize

/** A long list with the filter button in its top bar. */
@Composable
internal fun FilteredPage(filter: ListFilter, title: String, hint: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(filter, list) {
        var before = filter.text
        snapshotFlow { filter.text }.collect {
            if (it != before) list.scrollToItem(0)
            before = it
        }
    }
    Scaffold(topBar = { FilterTopBar(filter, title, hint, if (filter.text.isEmpty()) 0 else 1, onBack, onView = null) }) { padding ->
        val bars = padding.behindGestureBar()
        val scroll = rememberStripScroll(filter, list)
        Column(Modifier.padding(bars).consumeWindowInsets(bars).fillMaxSize().imePadding().nestedScroll(scroll)) {
            FilterStrip(filter, listOfNotNull(filter.typed().takeUnless { filter.isEditing }), { filter.field.clearText() }, emptyList())
            LazyColumn(
                Modifier.fillMaxSize().sliced(rememberSlices(list)),
                list,
                PaddingValues(top = 4.dp, bottom = padding.bottomBehind(bars) + 4.dp),
                content = content,
            )
        }
    }
}

/** The [rows], but a few more with each frame once [key] changes: all that are on screen take longer than one to build. */
@Composable
private fun <T> rememberGrowing(rows: List<T>, key: Any): List<T> {
    val first = remember { key }
    var isGrown by remember(key) { mutableStateOf(key == first) }
    var count by remember(key) { mutableIntStateOf(ROWS_IN_FRAME) }
    LaunchedEffect(key) {
        // More than any screen has.
        while (!isGrown) withFrameNanos { if (count < 40) count += ROWS_IN_FRAME else isGrown = true }
    }
    return if (isGrown) rows else rows.take(count)
}

private const val ROWS_IN_FRAME = 2

/** Which channels those you invite are subscribed to. */
@Composable
fun InviteChannelsScreen(
    way: InviteWay,
    onBack: () -> Unit,
    viewModel: InvitePageViewModel = hiltViewModel<InvitePageViewModel, InvitePageViewModel.Factory> { it.create(way) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val filter = remember { ListFilter() }
    val query = filter.text
    val hasDefaults = form.hasDefaultChannels(realm)
    val all = remember(hasDefaults, realm) {
        (if (hasDefaults) realm.defaultChannels else realm.channelsToInviteTo).sortedWith(
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.name },
        )
    }
    val shown = remember(all, query) { if (query.isEmpty()) all else all.filter { it.name.hasWords(query) } }
    val built = rememberGrowing(shown, hasDefaults)
    val chosen = form.channels(realm).mapTo(HashSet()) { it.id }
    FilteredPage(filter, stringResource(R.string.invite_channels), stringResource(R.string.channels_filter), onBack) {
        if (realm.defaultChannels.isNotEmpty()) {
            item(key = "defaults", contentType = "switch") {
                Group { GroupSwitch(stringResource(R.string.invite_use_defaults), hasDefaults, form::useDefaultChannels) }
            }
        }
        item(key = "count", contentType = "heading") {
            GroupHeading(
                if (hasDefaults) {
                    pluralStringResource(R.plurals.invite_channel_count, all.size, all.size)
                } else {
                    stringResource(R.string.invite_chosen, chosen.size)
                },
            )
        }
        groupItems(built, key = { it.id }, contentType = { "channel" }) { channel, shapes ->
            val hold = rememberHold(HasSheet.InChannel(channel.id))
            val isChosen = channel.id in chosen
            GroupRow(
                if (hasDefaults) Modifier else Modifier.checkbox(isChosen),
                onClick = if (hasDefaults) hold?.onHold else ({ form.toggle(channel, realm) }),
                hold = hold,
                shapes = shapes,
                lead = { Box(Modifier.size(PictureSize), Alignment.Center) { ChannelIcon(channel, size = 20.dp) } },
                end = if (hasDefaults) null else ({ Checkbox(isChosen, onCheckedChange = null) }),
            ) { ChannelName(channel) }
        }
        if (shown.isEmpty()) item(key = "none") { NothingFiltered(stringResource(R.string.channels_nothing_named, query)) }
    }
}

/** Which groups they become members of. */
@Composable
fun InviteGroupsScreen(
    way: InviteWay,
    onBack: () -> Unit,
    viewModel: InvitePageViewModel = hiltViewModel<InvitePageViewModel, InvitePageViewModel.Factory> { it.create(way) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val form = viewModel.form
    val directory = LocalContentEnvironment.current.directory
    val filter = remember { ListFilter() }
    val query = filter.text
    val all =
        remember(realm, directory) { realm.groupsToInviteTo.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, directory::groupName)) }
    val shown = remember(all, query) { if (query.isEmpty()) all else all.filter { directory.groupName(it).hasWords(query) } }
    FilteredPage(filter, stringResource(R.string.invite_groups), stringResource(R.string.invite_groups_filter), onBack) {
        item(key = "count", contentType = "heading") { GroupHeading(stringResource(R.string.invite_chosen, form.groups(realm).size)) }
        groupItems(shown, key = { it.id }, contentType = { "group" }) { group, shapes ->
            val isChosen = group.id in form.groupIds
            GroupAndButtons(
                group,
                realm,
                shapes,
                onClick = { form.toggle(group) },
                modifier = Modifier.checkbox(isChosen),
                end = { Checkbox(isChosen, onCheckedChange = null) },
            )
        }
        if (shown.isEmpty()) item(key = "none") { NothingFiltered(stringResource(R.string.invite_no_group, query)) }
    }
}

private fun Modifier.checkbox(isOn: Boolean) = semantics {
    role = Role.Checkbox
    toggleableState = ToggleableState(isOn)
}
