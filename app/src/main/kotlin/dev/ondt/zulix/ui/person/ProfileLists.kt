package dev.ondt.zulix.ui.person

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemShapes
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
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
import dev.ondt.zulix.core.session.isLostWithoutYou
import dev.ondt.zulix.core.session.isYourBot
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.channel.UnsubscribeDialog
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.ChannelPicker
import dev.ondt.zulix.ui.components.EmptyAwareColumn
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.FilterField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Hold
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.PickField
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.ShowMarked
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.channelInText
import dev.ondt.zulix.ui.components.channelPresses
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.components.groupSideMargin
import dev.ondt.zulix.ui.components.rememberEnterMark
import dev.ondt.zulix.ui.components.rememberFilteredListState
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberStepBack
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.home.ChannelTaps
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matching
import java.text.Collator

/** What a person is in, each kind with a list of its own. */
enum class ProfileListKind { CHANNELS, GROUPS }

/** By name, as in the web app. */
private fun <T> List<T>.byName(name: (T) -> String): List<Choice<T>> =
    sortedWith(compareBy(Collator.getInstance(), name)).map { Choice(it, name(it).folded()) }

/** Whether the server tells which channels [user] is in: only about people who are active. */
private fun hasChannels(user: User) = user.isActive && !user.isDeleted

/** The channels [user] is in, or null until the server has told. This asks it, and nothing while events have kept the list right. */
@Composable
private fun rememberChannelsOf(user: User, realm: RealmState, viewModel: ProfileViewModel): List<Choice<Channel>>? {
    val isYou = user.id == realm.selfUserId
    val theirs by viewModel.channelIds.collectAsStateWithLifecycle()
    if (!isYou && hasChannels(user)) {
        val status by viewModel.status.collectAsStateWithLifecycle()
        LaunchedEffect(status) { if (status == ConnectionStatus.LIVE) viewModel.channels.load() else viewModel.channels.start() }
    }
    val ids = when {
        isYou -> realm.channels.keys
        hasChannels(user) -> theirs
        else -> emptySet()
    } ?: return null
    return remember(ids, realm.channels, realm.otherChannels) {
        ids.mapNotNull(realm::channel).filter { !it.isArchived }.byName { it.name }
    }
}

@Composable
internal fun rememberGroupsOf(user: User, realm: RealmState): List<Choice<UserGroup>> {
    val directory = LocalContentEnvironment.current.directory
    return remember(realm.userGroups, user.id, directory) {
        realm.openGroups().filter { isUserInGroup(realm.userGroups, it.id, user.id) }.byName(directory::groupName)
    }
}

private fun RealmState.openGroups() = userGroups.values.filter { !it.isSystemGroup && !it.isDeactivated }

/** The channels you may subscribe [user] to, who is in [channels]. */
private fun RealmState.moreChannels(user: User, channels: List<Choice<Channel>>): Sequence<Channel> {
    val isYou = user.id == selfUserId
    if (!(isYou || isYourBot(user)) || !user.isActive || user.isSystemBot) return emptySequence()
    val ids = channels.mapTo(HashSet()) { it.value.id }
    return (this.channels.values.asSequence() + otherChannels.values).filter { it.id !in ids && canSubscribe(user, it) }
}

/** The groups you may add [user] to. */
private fun RealmState.moreGroups(user: User): Sequence<UserGroup> =
    if (user.isActive) openGroups().asSequence().filter { user.id !in it.members && canAddTo(it) } else emptySequence()

/**
 * How many channels and groups [user] is in, each a row that opens its list. Both are one line whatever is known, so that nothing
 * moves as the server answers.
 */
@Composable
internal fun ProfileListRows(user: User, realm: RealmState, viewModel: ProfileViewModel, onOpen: (ProfileListKind) -> Unit) {
    val groups = rememberGroupsOf(user, realm)
    // A deactivated person has no channels and can't be added to anything.
    if (!hasChannels(user) && groups.isEmpty()) return
    Group {
        if (hasChannels(user)) {
            val channels = rememberChannelsOf(user, realm, viewModel)
            val open = { onOpen(ProfileListKind.CHANNELS) }
            when {
                channels == null && viewModel.channels.error != null -> GroupRow(
                    stringResource(R.string.profile_channels_failed),
                    icon = R.drawable.ic_symbol_error,
                    onClick = viewModel.channels::load,
                    end = { Text(stringResource(R.string.retry), color = MaterialTheme.colorScheme.primary) },
                )

                channels == null -> CountRow(R.drawable.ic_symbol_tag, stringResource(R.string.profile_channels), isQuiet = true, open)

                channels.isEmpty() -> {
                    val canAdd = remember(channels, realm.channels, realm.otherChannels, realm.selfGroupIds, user) {
                        realm.moreChannels(user, channels).any()
                    }
                    CountRow(
                        R.drawable.ic_symbol_tag,
                        stringResource(R.string.profile_channels_none),
                        isQuiet = true,
                        open.takeIf { canAdd },
                    )
                }

                else -> {
                    val count = pluralStringResource(R.plurals.profile_channel_count, channels.size, channels.size)
                    CountRow(R.drawable.ic_symbol_tag, count, isQuiet = false, open)
                }
            }
        }
        val open = { onOpen(ProfileListKind.GROUPS) }
        if (groups.isEmpty()) {
            val canAdd = remember(realm.userGroups, realm.selfGroupIds, user) { realm.moreGroups(user).any() }
            CountRow(R.drawable.ic_symbol_group, stringResource(R.string.profile_groups_none), isQuiet = true, open.takeIf { canAdd })
        } else {
            val count = pluralStringResource(R.plurals.profile_group_count, groups.size, groups.size)
            CountRow(R.drawable.ic_symbol_group, count, isQuiet = false, open)
        }
    }
}

@Composable
private fun CountRow(@DrawableRes icon: Int, text: String, isQuiet: Boolean, onClick: (() -> Unit)?) = GroupRow(
    text,
    icon = icon,
    onClick = onClick,
    color = if (isQuiet) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
    end = onClick?.let { { AppIcon(R.drawable.ic_symbol_chevron_right) } },
)

@Composable
internal fun profileListTitle(kind: ProfileListKind, user: User, realm: RealmState): String {
    val isYou = user.id == realm.selfUserId
    return when (kind) {
        ProfileListKind.CHANNELS ->
            if (isYou) stringResource(R.string.profile_channels_you) else stringResource(R.string.profile_channels_of, user.name)

        ProfileListKind.GROUPS ->
            if (isYou) stringResource(R.string.profile_groups_you) else stringResource(R.string.profile_groups_of, user.name)
    }
}

/** All the channels or groups [user] is in, and what they can be added to. What takes you elsewhere goes through [onNavigate]. */
@Composable
internal fun ProfileList(
    kind: ProfileListKind,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier = Modifier,
    below: Dp = 0.dp,
) = when (kind) {
    ProfileListKind.CHANNELS -> ChannelList(user, realm, viewModel, onNavigate, modifier, below)
    ProfileListKind.GROUPS -> GroupList(user, realm, viewModel, modifier, below)
}

@Composable
private fun ChannelList(
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier,
    below: Dp,
) {
    val channels = rememberChannelsOf(user, realm, viewModel)
    if (channels == null) {
        ServerContentView(viewModel.channels, modifier.fillMaxSize(), stringResource(R.string.profile_channels_failed)) {}
        return
    }
    var leavingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val more = remember(channels, realm.channels, realm.otherChannels, realm.selfGroupIds, user) {
        realm.moreChannels(user, channels).sortedWith(compareBy(Collator.getInstance()) { it.name }).toList()
    }
    FilteredRows(
        channels,
        key = { it.id },
        filterHint = R.string.profile_filter_channels,
        add = R.string.profile_subscribe.takeIf { more.isNotEmpty() },
        onAdd = { isAdding = true },
        none = {
            val text = when {
                user.id == realm.selfUserId -> R.string.profile_no_channels_you
                hasChannels(user) -> R.string.profile_no_channels
                else -> R.string.profile_channels_deactivated
            }
            EmptyMessage(R.drawable.ic_symbol_tag, stringResource(text))
        },
        modifier,
        below,
    ) { channel, shapes -> ChannelRow(channel, shapes, user, realm, viewModel, onNavigate) { leavingId = channel.id } }
    leavingId?.let(realm::channel)?.let { channel ->
        LeaveChannelDialog(channel, user, realm, { leavingId = null }) { viewModel.unsubscribe(channel, user) }
    }
    if (isAdding) ChannelPicker(more, { viewModel.subscribe(it, user) }) { isAdding = false }
}

@Composable
private fun GroupList(user: User, realm: RealmState, viewModel: ProfileViewModel, modifier: Modifier, below: Dp) {
    val isYou = user.id == realm.selfUserId
    val directory = LocalContentEnvironment.current.directory
    val groups = rememberGroupsOf(user, realm)
    var leavingId by rememberSaveable { mutableStateOf<Int?>(null) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    val more = remember(realm.userGroups, realm.selfGroupIds, user) { realm.moreGroups(user).toList() }
    FilteredRows(
        groups,
        key = { it.id },
        filterHint = R.string.profile_filter_groups,
        add = R.string.profile_add_to_group.takeIf { more.isNotEmpty() },
        onAdd = { isAdding = true },
        none = {
            val text = if (isYou) R.string.profile_no_groups_you else R.string.profile_no_groups
            EmptyMessage(R.drawable.ic_symbol_group, stringResource(text))
        },
        modifier,
        below,
    ) { group, shapes -> UserGroupRow(group, shapes, user, realm, viewModel) { leavingId = group.id } }
    leavingId?.let(realm.userGroups::get)?.let { group ->
        val confirm = {
            leavingId = null
            viewModel.removeFrom(group)
        }
        if (isYou) {
            LeaveGroupDialog(group, realm, { leavingId = null }, confirm)
        } else {
            RemoveFromGroupDialog(user, group, { leavingId = null }, confirm)
        }
    }
    if (isAdding) GroupPicker(more, directory, viewModel::addTo) { isAdding = false }
}

/** A list of [rows] with a field that filters them if they're many, and a row to [add] one above them. */
@Composable
private fun <T> FilteredRows(
    rows: List<Choice<T>>,
    key: (T) -> Any,
    @StringRes filterHint: Int,
    @StringRes add: Int?,
    onAdd: () -> Unit,
    none: @Composable () -> Unit,
    modifier: Modifier,
    below: Dp,
    row: @Composable (T, ListItemShapes) -> Unit,
) = Column(modifier.fillMaxWidth()) {
    val filter = rememberTextFieldState()
    val typed = filter.text.toString()
    val words = remember(typed) { filterWords(typed) }
    val shown = remember(rows, words) { rows.matching(words).map { it.value } }
    // Decided once, so that adding or removing one never moves the rows to make room for the field.
    val hasFilter = rememberSaveable { rows.size > MANY }
    if (hasFilter) {
        FilterField(filter, stringResource(filterHint), Modifier.padding(horizontal = groupSideMargin).padding(top = 12.dp, bottom = 4.dp))
    }
    EmptyAwareColumn(Modifier.fillMaxSize(), rememberFilteredListState(typed), PaddingValues(top = 8.dp, bottom = below + 4.dp)) {
        if (words.isEmpty() && add != null) {
            item("add") { Group { GroupRow(stringResource(add), icon = R.drawable.ic_symbol_add, onClick = onAdd) } }
        }
        groupItems(shown, key, modifier = { animatedRow() }, row = row)
        when {
            rows.isEmpty() -> emptyItem { none() }
            shown.isEmpty() -> emptyItem(isAtTop = true) { NoMatches() }
        }
    }
}

/** About as many as fit on a screen. */
internal const val MANY = 8

/** A channel [user] is in. A cross takes them out of it, if you may. */
@Composable
private fun ChannelRow(
    channel: Channel,
    shapes: ListItemShapes,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
    onLeave: () -> Unit,
) {
    val environment = LocalContentEnvironment.current
    val taps by viewModel.taps.collectAsStateWithLifecycle()
    val openSheet = { environment.onOpenHeld(HasSheet.InChannel(channel.id), false) }
    val presses = channelPresses(channel, onNavigate, (taps ?: ChannelTaps()).channels, openSheet)
    // One whose messages you can't read has nothing to open but its sheet.
    val canRead = remember(channel, realm.selfGroupIds) { realm.canRead(channel) }
    LeavableRow(
        shapes,
        onClick = if (canRead) presses.onClick else openSheet,
        rememberHold(HasSheet.InChannel(channel.id)),
        leave = stringResource(R.string.profile_unsubscribe_named, channel.name),
        isLeaving = ProfileViewModel.InChannel(channel.id) in viewModel.leaving,
        onLeave = onLeave.takeIf { realm.canUnsubscribe(user, channel) },
        lead = { ChannelIcon(channel, size = 20.dp) },
    ) {
        ChannelName(channel)
    }
}

/** The same for a group. */
@Composable
private fun UserGroupRow(
    group: UserGroup,
    shapes: ListItemShapes,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onLeave: () -> Unit,
) {
    val environment = LocalContentEnvironment.current
    val directory = environment.directory
    val isYou = user.id == realm.selfUserId
    val isDirect = user.id in group.members
    LeavableRow(
        shapes,
        onClick = { environment.onOpenGroup(group.id, null) },
        rememberHold(HasSheet.Group(group.id)),
        leave = stringResource(if (isYou) R.string.group_leave_named else R.string.profile_remove_named, directory.groupName(group)),
        isLeaving = ProfileViewModel.InGroup(group.id) in viewModel.leaving,
        onLeave = onLeave.takeIf { isDirect && (realm.canRemoveFrom(group) || (isYou && realm.canLeave(group))) },
        lead = { AppIcon(R.drawable.ic_symbol_group) },
        below = if (isDirect) null else membershipThrough(group, user.id, realm, directory),
    ) { Text(directory.groupName(group), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Asks before someone is taken out of [channel], also yourself. */
@Composable
internal fun LeaveChannelDialog(channel: Channel, user: User, realm: RealmState, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val confirm = {
        onDismiss()
        onConfirm()
    }
    if (user.id == realm.selfUserId) return UnsubscribeDialog(channel, realm, onDismiss, confirm)
    val isLast = remember(channel.id) { realm.isLostWithoutYou(channel) }
    QuestionDialog(
        if (channel.isPrivate) Question.UNSUBSCRIBE_PERSON_FOR_GOOD else Question.UNSUBSCRIBE_PERSON,
        stringResource(R.string.profile_unsubscribe_title, user.name, NAME),
        stringResource(R.string.channel_unsubscribe),
        confirm,
        onDismiss,
        isDestructive = channel.isPrivate,
        titleNames = listOf(channelInText(channel)),
        text = if (channel.isPrivate) {
            {
                val text = if (isLast) R.string.channel_unsubscribe_last_person_text else R.string.profile_unsubscribe_private_text
                Text(stringResource(text))
            }
        } else {
            null
        },
    )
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

/** Asks before someone else is taken out of [group]. */
@Composable
internal fun RemoveFromGroupDialog(user: User, group: UserGroup, onDismiss: () -> Unit, onConfirm: () -> Unit) = QuestionDialog(
    Question.REMOVE_FROM_GROUP,
    stringResource(R.string.profile_remove_title, user.name, LocalContentEnvironment.current.directory.groupName(group)),
    stringResource(R.string.profile_remove),
    onConfirm,
    onDismiss,
) { Text(stringResource(R.string.profile_remove_text)) }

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
        val choices = remember(groups) { groups.byName(directory::groupName) }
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
                stringResource(R.string.profile_filter_groups),
                shown,
                mark,
                pick,
                Modifier.padding(horizontal = SheetMargin).padding(bottom = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize(), list) {
                groupItems(shown, key = { it.id }) { group, shapes ->
                    GroupRow(
                        onClick = { pick(group) },
                        hold = rememberHold(HasSheet.Group(group.id)),
                        shapes = shapes,
                        takesEnter = group === shown.getOrNull(mark.index),
                        lead = { AppIcon(R.drawable.ic_symbol_group) },
                    ) { Text(directory.groupName(group), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (shown.isEmpty()) emptyItem(isAtTop = true) { NoMatches() }
            }
        }
    }
}
