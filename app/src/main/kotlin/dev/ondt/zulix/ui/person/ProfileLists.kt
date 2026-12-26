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

/** What someone is in: what you're in too, and the rest. On your own profile all of it is [others]. */
internal class Shared<T>(val shared: List<Choice<T>>, val others: List<Choice<T>>) {
    val count get() = shared.size + others.size
}

private fun <T> List<T>.split(name: (T) -> String, isShared: (T) -> Boolean): Shared<T> {
    val (shared, others) = sortedWith(compareBy(Collator.getInstance(), name)).map {
        Choice(it, name(it).folded())
    }.partition { isShared(it.value) }
    return Shared(shared, others)
}

/** Whether the server tells which channels [user] is in: only about people who are active. */
internal fun hasChannels(user: User) = user.isActive && !user.isDeleted

/** The channels [user] is in, or null until the server has told. This asks it, and nothing while events have kept the list right. */
@Composable
internal fun rememberChannelsOf(user: User, realm: RealmState, viewModel: ProfileViewModel): Shared<Channel>? {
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
        ids.mapNotNull(realm::channel).filter { !it.isArchived }.split({ it.name }) { !isYou && it.id in realm.channels }
    }
}

@Composable
internal fun rememberGroupsOf(user: User, realm: RealmState): Shared<UserGroup> {
    val directory = LocalContentEnvironment.current.directory
    return remember(realm.userGroups, realm.selfGroupIds, user.id, directory) {
        realm.openGroups().filter { isUserInGroup(realm.userGroups, it.id, user.id) }.split(directory::groupName) {
            user.id != realm.selfUserId && it.id in realm.selfGroupIds
        }
    }
}

private fun RealmState.openGroups() = userGroups.values.filter { !it.isSystemGroup && !it.isDeactivated }

internal enum class ProfileList { CHANNELS, GROUPS }

/**
 * The channels and groups [user] is in, those of the [lists]: a field that filters them, what they can be added to, and the
 * rows, shared ones first. What takes you elsewhere goes through [onNavigate].
 */
@Composable
internal fun ProfileLists(
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    lists: Set<ProfileList>,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier = Modifier,
    below: Dp = 0.dp,
) {
    val isYou = user.id == realm.selfUserId
    val directory = LocalContentEnvironment.current.directory
    val hasChannels = ProfileList.CHANNELS in lists
    val hasGroups = ProfileList.GROUPS in lists
    val channels = if (hasChannels) rememberChannelsOf(user, realm, viewModel) else NoneShared
    val failed = stringResource(R.string.profile_channels_failed)
    // Without the channels, the groups are still known. Then they stay on top, so that they don't move once the channels come.
    var groupsFirst by remember { mutableStateOf(false) }
    if (channels == null) {
        if (hasGroups && viewModel.channels.error != null) groupsFirst = true
        if (!groupsFirst) {
            ServerContentView(viewModel.channels, modifier.fillMaxSize(), failed) {}
            return
        }
    }
    val groups = if (hasGroups) rememberGroupsOf(user, realm) else NoneShared
    var leavingChannel by rememberSaveable { mutableStateOf<Int?>(null) }
    var leavingGroup by rememberSaveable { mutableStateOf<Int?>(null) }
    var adding by rememberSaveable { mutableStateOf<ProfileList?>(null) }
    val moreChannels = remember(channels, realm.channels, realm.otherChannels, realm.selfGroupIds, user) {
        if (hasChannels && channels != null && (isYou || realm.isYourBot(user)) && user.isActive && !user.isSystemBot) {
            val ids = (channels.shared + channels.others).mapTo(HashSet()) { it.value.id }
            (realm.channels.values + realm.otherChannels.values).filter { it.id !in ids && realm.canSubscribe(user, it) }
                .sortedWith(compareBy(Collator.getInstance()) { it.name })
        } else {
            emptyList()
        }
    }
    val moreGroups = remember(realm.userGroups, realm.selfGroupIds, user) {
        if (hasGroups && user.isActive) realm.openGroups().filter { user.id !in it.members && realm.canAddTo(it) } else emptyList()
    }

    val filter = rememberTextFieldState()
    val typed = filter.text.toString()
    val words = remember(typed) { filterWords(typed) }
    val shownChannels = remember(channels, words) { channels?.matching(words) }
    val shownGroups = remember(groups, words) { groups.matching(words) }
    val count = (channels?.count ?: 0) + groups.count
    val isMixed = hasChannels && hasGroups
    Column(modifier.fillMaxSize()) {
        if (count > 0) {
            val hint = when {
                isMixed -> R.string.profile_filter_all
                hasChannels -> R.string.profile_filter_channels
                else -> R.string.profile_filter_groups
            }
            FilterField(filter, stringResource(hint), Modifier.padding(horizontal = GroupMargin).padding(top = 12.dp, bottom = 4.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), rememberFilteredListState(typed), PaddingValues(top = 8.dp, bottom = below + 4.dp)) {
            if (words.isEmpty() && (moreChannels.isNotEmpty() || moreGroups.isNotEmpty())) {
                item("add") {
                    Group {
                        if (moreChannels.isNotEmpty()) AddRow(R.string.profile_subscribe) { adding = ProfileList.CHANNELS }
                        if (moreGroups.isNotEmpty()) AddRow(R.string.profile_add_to_group) { adding = ProfileList.GROUPS }
                    }
                }
            }
            val channelParts: LazyListScope.() -> Unit = {
                if (shownChannels == null) {
                    item("failed") { ServerContentView(viewModel.channels, Modifier.fillMaxWidth(), failed, isCompact = true) {} }
                } else {
                    val heading = R.string.profile_channels_shared
                    val isOnly = isMixed && channels?.shared.isNullOrEmpty()
                    val rest = if (isOnly) R.string.profile_channels else R.string.profile_other_channels
                    val row = @Composable { channel: Channel, shapes: ListItemShapes ->
                        ChannelRow(channel, shapes, user, realm, viewModel, onNavigate) { leavingChannel = channel.id }
                    }
                    section(heading, shownChannels.first, { "channel ${it.id}" }, row)
                    section(
                        rest.takeIf { isMixed || channels?.shared?.isNotEmpty() == true },
                        shownChannels.second,
                        { "channel ${it.id}" },
                        row,
                    )
                }
            }
            val groupParts: LazyListScope.() -> Unit = {
                val heading = R.string.profile_groups_shared
                val rest = if (isMixed && groups.shared.isEmpty()) R.string.profile_groups else R.string.profile_other_groups
                val row = @Composable { group: UserGroup, shapes: ListItemShapes ->
                    UserGroupRow(group, shapes, user, realm, viewModel) { leavingGroup = group.id }
                }
                section(heading, shownGroups.first, { "group ${it.id}" }, row)
                section(rest.takeIf { isMixed || groups.shared.isNotEmpty() }, shownGroups.second, { "group ${it.id}" }, row)
            }
            if (groupsFirst) groupParts()
            if (hasChannels) channelParts()
            if (hasGroups && !groupsFirst) groupParts()
            when {
                count == 0 && channels != null -> item("none") {
                    if (hasGroups) {
                        val text = if (isYou) R.string.profile_no_groups_you else R.string.profile_no_groups
                        EmptyMessage(R.drawable.ic_symbol_group, stringResource(text))
                    } else {
                        val text = when {
                            isYou -> R.string.profile_no_channels_you
                            hasChannels(user) -> R.string.profile_no_channels
                            else -> R.string.profile_channels_deactivated
                        }
                        EmptyMessage(R.drawable.ic_symbol_tag, stringResource(text))
                    }
                }

                count > 0 && shownChannels.isEmpty() && shownGroups.isEmpty() -> item("none") { NoMatches() }
            }
        }
    }
    leavingChannel?.let(realm::channel)?.let { channel ->
        LeaveChannelDialog(channel, user, realm, { leavingChannel = null }) { viewModel.unsubscribe(channel, user) }
    }
    leavingGroup?.let(realm.userGroups::get)?.let { group ->
        val confirm = {
            leavingGroup = null
            viewModel.removeFrom(group)
        }
        if (isYou) {
            LeaveGroupDialog(group, realm, { leavingGroup = null }, confirm)
        } else {
            QuestionDialog(
                Question.REMOVE_FROM_GROUP,
                stringResource(R.string.profile_remove_title, user.name, directory.groupName(group)),
                stringResource(R.string.profile_remove),
                confirm,
                { leavingGroup = null },
            ) { Text(stringResource(R.string.profile_remove_text)) }
        }
    }
    when (adding) {
        ProfileList.CHANNELS -> ChannelPicker(moreChannels, { viewModel.subscribe(it, user) }) { adding = null }
        ProfileList.GROUPS -> GroupPicker(moreGroups, directory, viewModel::addTo) { adding = null }
        null -> {}
    }
}

private val NoneShared = Shared<Nothing>(emptyList(), emptyList())

private fun <T> Shared<T>.matching(words: List<String>) = shared.matching(words).map { it.value } to others.matching(words).map { it.value }

private fun Pair<List<*>, List<*>>?.isEmpty() = this == null || (first.isEmpty() && second.isEmpty())

private fun <T> LazyListScope.section(
    @StringRes heading: Int?,
    rows: List<T>,
    key: (T) -> Any,
    row: @Composable (T, ListItemShapes) -> Unit,
) {
    if (rows.isEmpty()) return
    if (heading != null) item(heading) { GroupHeading(stringResource(heading)) }
    groupItems(rows, key, modifier = { animatedRow() }, row = row)
}

/** A channel [user] is in. With [onLeave], a cross takes them out of it, if you may. */
@Composable
internal fun ChannelRow(
    channel: Channel,
    shapes: ListItemShapes,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
    onLeave: (() -> Unit)?,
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
        onLeave = onLeave?.takeIf { realm.canUnsubscribe(user, channel) },
        lead = { ChannelIcon(channel, size = 20.dp) },
    ) {
        ChannelName(channel)
    }
}

/** The same for a group. */
@Composable
internal fun UserGroupRow(
    group: UserGroup,
    shapes: ListItemShapes,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onLeave: (() -> Unit)?,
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
        onLeave = onLeave?.takeIf { isDirect && (realm.canRemoveFrom(group) || (isYou && realm.canLeave(group))) },
        lead = { AppIcon(R.drawable.ic_symbol_group) },
        below = if (isDirect || onLeave == null) null else membershipThrough(group, user.id, realm, directory),
    ) { Text(directory.groupName(group), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun LeaveChannelDialog(channel: Channel, user: User, realm: RealmState, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val confirm = {
        onDismiss()
        onConfirm()
    }
    if (user.id == realm.selfUserId) return UnsubscribeDialog(channel, realm, onDismiss, confirm)
    QuestionDialog(
        Question.UNSUBSCRIBE_PERSON,
        stringResource(R.string.profile_unsubscribe_title, user.name, channel.name),
        stringResource(R.string.channel_unsubscribe),
        confirm,
        onDismiss,
    ) {
        Text(stringResource(if (channel.isPrivate) R.string.profile_unsubscribe_private_text else R.string.profile_unsubscribe_text))
    }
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
                stringResource(R.string.profile_filter_groups),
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
