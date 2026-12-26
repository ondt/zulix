package dev.ondt.zulix.ui.person

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.isUserInGroup
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canAddTo
import dev.ondt.zulix.core.session.canLeave
import dev.ondt.zulix.core.session.canRead
import dev.ondt.zulix.core.session.canRejoin
import dev.ondt.zulix.core.session.canRemoveFrom
import dev.ondt.zulix.core.session.canSubscribe
import dev.ondt.zulix.core.session.canUnsubscribe
import dev.ondt.zulix.core.session.isYourBot
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.UnsubscribeDialog
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.FilterField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.Mark
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberStepBack
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.PickerRow
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import java.text.Collator

/** What a profile's list has: what you're in too, and the rest. On your own profile all of it is [others]. */
private class Shared<T>(val shared: List<Choice<T>>, val others: List<Choice<T>>) {
    val isEmpty get() = shared.isEmpty() && others.isEmpty()
}

private fun <T> List<T>.split(name: (T) -> String, isShared: (T) -> Boolean): Shared<T> {
    val (shared, others) = sortedWith(compareBy(Collator.getInstance(), name)).map {
        Choice(it, name(it).folded())
    }.partition { isShared(it.value) }
    return Shared(shared, others)
}

/** A profile's channels or groups: a field that filters them, what they can be added to, and the rows, shared ones first. */
@Composable
private fun <T> SharedList(
    all: Shared<T>,
    filter: TextFieldState,
    @StringRes hint: Int,
    @StringRes shared: Int,
    @StringRes others: Int,
    @StringRes none: Int,
    icon: Int,
    key: (T) -> Any,
    below: Dp,
    add: (@Composable () -> Unit)?,
    row: @Composable (T, ListItemShapes) -> Unit,
) = Column(Modifier.fillMaxSize()) {
    val typed = filter.text.toString()
    if (!all.isEmpty) {
        FilterField(filter, stringResource(hint), Modifier.padding(horizontal = GroupMargin).padding(top = 12.dp, bottom = 4.dp))
    }
    val words = remember(typed) { filterWords(typed) }
    val (yours, rest) = remember(all, words) { listOf(all.shared, all.others).map { list -> list.matching(words).map { it.value } } }
    LazyColumn(Modifier.fillMaxSize(), rememberFilteredListState(typed), PaddingValues(top = 8.dp, bottom = below + 4.dp)) {
        if (add != null && words.isEmpty()) item("add") { Group { add() } }
        section(shared.takeIf { yours.isNotEmpty() }, yours, key, row)
        section(others.takeIf { all.shared.isNotEmpty() && rest.isNotEmpty() }, rest, key, row)
        when {
            all.isEmpty -> item("none") { EmptyMessage(icon, stringResource(none)) }
            yours.isEmpty() && rest.isEmpty() -> item("none") { NoMatches() }
        }
    }
}

private fun <T> LazyListScope.section(
    @StringRes heading: Int?,
    rows: List<T>,
    key: (T) -> Any,
    row: @Composable (T, ListItemShapes) -> Unit,
) {
    if (heading != null) item(heading) { GroupHeading(stringResource(heading)) }
    groupItems(rows, key, modifier = { animatedRow() }, row = row)
}

@Composable
internal fun ProfileChannels(user: User, realm: RealmState, viewModel: ProfileViewModel, below: Dp, onNavigate: (Screen) -> Unit) {
    val isYou = user.id == realm.selfUserId
    val theirs by viewModel.channelIds.collectAsStateWithLifecycle()
    if (!isYou) {
        // The server tells only about people who are active.
        if (!user.isActive) return EmptyState(R.drawable.ic_symbol_tag, stringResource(R.string.profile_channels_deactivated))
        val status by viewModel.status.collectAsStateWithLifecycle()
        // It asks nothing while events have kept the list right.
        LaunchedEffect(status) { if (status == ConnectionStatus.LIVE) viewModel.channels.load() }
    }
    val ids = if (isYou) realm.channels.keys else theirs
    if (ids == null) {
        ServerContentView(viewModel.channels, Modifier.fillMaxSize(), stringResource(R.string.profile_channels_failed)) {}
        return
    }
    val all = remember(ids, realm.channels, realm.otherChannels) {
        ids.mapNotNull(realm::channel).filter { !it.isArchived }.split({ it.name }) { !isYou && it.id in realm.channels }
    }
    var leaving by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val more = remember(ids, realm.channels, realm.otherChannels, realm.selfGroupIds, user) {
        if ((isYou || realm.isYourBot(user)) && user.isActive && !user.isSystemBot) {
            (realm.channels.values + realm.otherChannels.values).filter { it.id !in ids && realm.canSubscribe(user, it) }
                .sortedWith(compareBy(Collator.getInstance()) { it.name })
        } else {
            emptyList()
        }
    }
    val taps by viewModel.taps.collectAsStateWithLifecycle()
    val environment = LocalContentEnvironment.current
    SharedList(
        all,
        rememberTextFieldState(),
        R.string.profile_filter_channels,
        R.string.profile_shared_channels,
        R.string.profile_other_channels,
        if (isYou) R.string.profile_no_channels_you else R.string.profile_no_channels,
        R.drawable.ic_symbol_tag,
        { it.id },
        below,
        add = if (more.isEmpty()) null else ({ AddRow(R.string.profile_subscribe) { isAdding = true } }),
    ) { channel, shapes ->
        val hold = rememberHold(HasSheet.InChannel(channel.id))
        val openSheet = { environment.onOpenHeld(HasSheet.InChannel(channel.id), false) }
        val presses = channelPresses(channel, onNavigate, (taps ?: ChannelTaps()).channels, openSheet)
        // One whose messages you can't read has nothing to open but its sheet.
        val canRead = remember(channel, realm.selfGroupIds) { realm.canRead(channel) }
        LeavableRow(
            shapes,
            onClick = if (canRead) presses.onClick else openSheet,
            hold,
            leave = stringResource(R.string.profile_unsubscribe_named, channel.name),
            isLeaving = ProfileViewModel.InChannel(channel.id) in viewModel.leaving,
            onLeave = if (realm.canUnsubscribe(user, channel)) ({ leaving = channel.id }) else null,
            lead = { ChannelIcon(channel, size = 20.dp) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelName(channel, Modifier.weight(1f, fill = false))
                if (channel.isMuted) Mark(R.drawable.ic_mute, R.string.muted, Modifier.padding(start = 6.dp))
            }
        }
    }
    leaving?.let(realm::channel)?.let { channel ->
        val confirm = {
            leaving = null
            viewModel.unsubscribe(channel, user)
        }
        if (isYou) {
            UnsubscribeDialog(channel, realm, { leaving = null }, confirm)
        } else {
            QuestionDialog(
                Question.UNSUBSCRIBE_PERSON,
                stringResource(R.string.profile_unsubscribe_title, user.name, channel.name),
                stringResource(R.string.channel_unsubscribe),
                confirm,
                { leaving = null },
            ) {
                Text(
                    stringResource(if (channel.isPrivate) R.string.profile_unsubscribe_private_text else R.string.profile_unsubscribe_text),
                )
            }
        }
    }
    if (isAdding) ChannelPicker(more, { viewModel.subscribe(it, user) }) { isAdding = false }
}

@Composable
internal fun ProfileGroups(user: User, realm: RealmState, viewModel: ProfileViewModel, below: Dp) {
    val isYou = user.id == realm.selfUserId
    val environment = LocalContentEnvironment.current
    val directory = environment.directory
    val open = remember(realm.userGroups) { realm.userGroups.values.filter { !it.isSystemGroup && !it.isDeactivated } }
    val all = remember(open, user.id) {
        open.filter { isUserInGroup(realm.userGroups, it.id, user.id) }.split(directory::groupName) {
            !isYou && it.id in realm.selfGroupIds
        }
    }
    val more = remember(open, realm.selfGroupIds, user) {
        if (user.isActive) open.filter { user.id !in it.members && realm.canAddTo(it) } else emptyList()
    }
    var leaving by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    SharedList(
        all,
        rememberTextFieldState(),
        R.string.profile_filter_groups,
        R.string.profile_shared_groups,
        R.string.profile_other_groups,
        if (isYou) R.string.profile_no_groups_you else R.string.profile_no_groups,
        R.drawable.ic_symbol_group,
        { it.id },
        below,
        add = if (more.isEmpty()) null else ({ AddRow(R.string.profile_add_to_group) { isAdding = true } }),
    ) { group, shapes ->
        val isDirect = user.id in group.members
        LeavableRow(
            shapes,
            onClick = { environment.onOpenGroup(group.id, null) },
            rememberHold(HasSheet.Group(group.id)),
            leave = stringResource(if (isYou) R.string.group_leave_named else R.string.profile_remove_named, directory.groupName(group)),
            isLeaving = ProfileViewModel.InGroup(group.id) in viewModel.leaving,
            onLeave = if (isDirect && (realm.canRemoveFrom(group) || (isYou && realm.canLeave(group)))) ({ leaving = group.id }) else null,
            lead = { AppIcon(R.drawable.ic_symbol_group) },
            below = if (isDirect) null else membershipThrough(group, user.id, realm, directory),
        ) { Text(directory.groupName(group), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    leaving?.let(realm.userGroups::get)?.let { group ->
        val confirm = {
            leaving = null
            viewModel.removeFrom(group)
        }
        if (isYou) {
            LeaveGroupDialog(group, realm, { leaving = null }, confirm)
        } else {
            QuestionDialog(
                Question.REMOVE_FROM_GROUP,
                stringResource(R.string.profile_remove_title, user.name, directory.groupName(group)),
                stringResource(R.string.profile_remove),
                confirm,
                { leaving = null },
            ) { Text(stringResource(R.string.profile_remove_text)) }
        }
    }
    if (isAdding) GroupPicker(more, directory, viewModel::addTo) { isAdding = false }
}

/** Which groups in [group] make someone a member of it, for who isn't in it by themselves. */
internal fun groupsBetween(group: UserGroup, userId: Int, realm: RealmState, directory: ContentDirectory): List<String> =
    group.directSubgroupIds.filter { isUserInGroup(realm.userGroups, it, userId) }.mapNotNull(realm.userGroups::get)
        .map(directory::groupName).sortedWith(Collator.getInstance())

@Composable
private fun membershipThrough(group: UserGroup, userId: Int, realm: RealmState, directory: ContentDirectory): String {
    val names = remember(group, userId, realm.userGroups) { groupsBetween(group, userId, realm, directory) }
    return stringResource(R.string.profile_group_through, names.joinToString())
}

/** Asks before you leave [group]. */
@Composable
internal fun LeaveGroupDialog(group: UserGroup, realm: RealmState, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val canRejoin = remember(group.id) { realm.canRejoin(group) }
    QuestionDialog(
        if (canRejoin) Question.LEAVE_GROUP else Question.LEAVE_GROUP_FOR_GOOD,
        stringResource(R.string.group_leave_title, LocalContentEnvironment.current.directory.groupName(group)),
        stringResource(R.string.group_leave),
        onConfirm,
        onDismiss,
        isDestructive = !canRejoin,
    ) { Text(stringResource(if (canRejoin) R.string.group_leave_rejoin_text else R.string.group_leave_text)) }
}

@Composable
private fun AddRow(@StringRes text: Int, onClick: () -> Unit) =
    GroupRow(stringResource(text), icon = R.drawable.ic_symbol_add, onClick = onClick)

/** Something a person is in, with a cross to take them out of it, if you may. */
@Composable
private fun LeavableRow(
    shapes: ListItemShapes,
    onClick: () -> Unit,
    hold: Hold?,
    leave: String,
    isLeaving: Boolean,
    onLeave: (() -> Unit)?,
    lead: @Composable () -> Unit,
    below: String? = null,
    content: @Composable () -> Unit,
) = GroupRow(
    onClick = onClick,
    hold = hold,
    shapes = shapes,
    lead = lead,
    below = below?.let { { Text(it) } },
    end = onLeave?.let { { AppIconButton(R.drawable.ic_symbol_close, leave, it, enabled = !isLeaving) } },
    content = content,
)

/** The [groups] to choose from, as [ChannelPicker]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupPicker(groups: List<UserGroup>, directory: ContentDirectory, onPick: (UserGroup) -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = stringResource(R.string.profile_choose_group)) {
        val leave = rememberStepBack()
        val field = rememberTextFieldState()
        val query = field.text.toString()
        val choices = remember(groups) { groups.split(directory::groupName) { false }.others }
        val shown = remember(choices, query) { choices.matching(filterWords(query)).map { it.value } }
        val mark = rememberEnterMark(query)
        val list = rememberFilteredListState(query)
        ShowMarked(mark, list)
        val pick = { group: UserGroup ->
            onPick(group)
            leave()
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            PickField(
                field,
                stringResource(R.string.profile_find_group),
                shown,
                mark,
                pick,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize(), list) {
                items(shown, key = { it.id }) { group ->
                    PickerRow(
                        directory.groupName(group),
                        { pick(group) },
                        HasSheet.Group(group.id),
                        takesEnter = group === shown.getOrNull(mark.index),
                    ) { AppIcon(R.drawable.ic_symbol_group) }
                }
                if (shown.isEmpty()) item { NoMatches() }
            }
        }
    }
}
