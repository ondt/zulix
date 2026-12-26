package dev.ondt.zulix.ui.person

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.collectWithoutUnreads
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.PageTitle
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.groupShapes
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.theme.ZulixTheme

/** Someone's full profile, on one page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    screen: Screen.Profile,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel<ProfileViewModel, ProfileViewModel.Factory> { it.create(screen.userId) },
) {
    val realm = viewModel.realm.collectWithoutUnreads().value
    val user = realm?.users?.get(screen.userId)?.takeUnless { it.isInaccessible }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
                actions = { if (user != null) ProfileMenu(user.id == realm.selfUserId, viewModel.link) { onNavigate(Screen.EditProfile) } },
            )
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val page = Modifier.padding(bars).fillMaxSize()
        when {
            realm == null -> {}
            user == null -> EmptyState(R.drawable.ic_symbol_person_off, stringResource(R.string.person_not_found), page)
            else -> Profile(user, realm, screen, viewModel, padding.bottomBehind(bars), onNavigate, page)
        }
    }
}

@Composable
private fun ProfileMenu(isYou: Boolean, link: String, onEdit: () -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    val copyLink = rememberCopy(R.string.link_copied)
    AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.more_options), { isOpen = true })
    AppMenu(
        isOpen,
        { isOpen = false },
        listOfNotNull(
            MenuAction(stringResource(R.string.profile_edit), R.drawable.ic_symbol_edit, onClick = onEdit).takeIf { isYou },
            MenuAction(stringResource(R.string.profile_copy_link), R.drawable.ic_symbol_link) { copyLink(link) },
        ),
    )
}

@Composable
private fun Profile(
    user: User,
    realm: RealmState,
    screen: Screen.Profile,
    viewModel: ProfileViewModel,
    below: Dp,
    onNavigate: (Screen) -> Unit,
    modifier: Modifier,
) {
    val environment = LocalContentEnvironment.current
    val copy = rememberCopy()
    val isYou = user.id == realm.selfUserId
    val status = if (isYou) hiltViewModel<StatusViewModel>() else null
    val presences by viewModel.presence.collectAsStateWithLifecycle(null)
    val presence = presences?.of(user)
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = below + 4.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WithPresence({ user.shownPresence { presence } }, MaterialTheme.colorScheme.background) {
                ProfilePicture(user, LargePicture, onOpen = { image, spot -> spot.open { onNavigate(Screen.ImageViewer(listOf(image))) } })
            }
            Column(
                Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) { heading() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        user.name,
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    if (user.isBot) AppIcon(R.drawable.ic_bot, tint = ZulixTheme.colors.botIcon)
                }
                if (!user.isDeleted) QuietLine(role(user))
                activity(user, realm, viewModel.session, presence)?.let { QuietLine(it) }
            }
            if (!user.isDeleted) StatusPill(user.id, realm, status)
        }
        ActionButtons(user, realm, screen, viewModel, onNavigate)
        PersonNote(user)
        if (status != null && !realm.isPresenceOff) Group { InvisibleSwitch(realm, status) }
        PersonFacts(user, realm, realm.profileFields, isWhole = true, copy) { environment.onOpenPerson(it, null) }
        if (!user.isDeleted) {
            SharedGroup(user, realm, viewModel, onNavigate)
            PersonFootnotes(user, copy)
        }
    }
    if (status != null) StatusSheet(realm, status)
}

@Composable
private fun QuietLine(text: String) = Text(
    text,
    Modifier.padding(top = 2.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
)

/** Someone's status, if they have one. Your own opens the form for it, also to set one, and has a cross that clears it. */
@Composable
private fun StatusPill(userId: Int, realm: RealmState, yours: StatusViewModel?) {
    val text = realm.statusText(userId)
    val emoji = realm.statusEmoji(userId)
    val isEmpty = text.isEmpty() && emoji == null
    if (isEmpty && yours == null) return
    val colors = MaterialTheme.colorScheme
    val action = stringResource(if (isEmpty) R.string.status_set else R.string.status_edit)
    val tap = if (yours == null) Modifier else Modifier.clickable(onClickLabel = action) { yours.open(realm) }
    Surface(Modifier.padding(top = 12.dp), shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f, fill = false).then(tap).heightIn(min = if (yours == null) 40.dp else 48.dp)
                    .padding(start = 16.dp, end = if (yours == null || isEmpty) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp)
                    .semantics(mergeDescendants = true) {},
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                when {
                    emoji == null -> if (yours != null) StatusEmojiOrFace(null, realm)
                    realm.showsEmojiAsText -> Text(":${emoji.name}:", color = colors.onSurfaceVariant)
                    else -> EmojiView(emoji, realm, 22.dp)
                }
                when {
                    isEmpty -> Text(action)

                    text.isEmpty() ->
                        Text(stringResource(R.string.person_no_status_text), color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic)

                    else -> Text(text)
                }
            }
            if (yours != null && !isEmpty) AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.status_clear), yours::clear)
        }
    }
}

@Composable
private fun ColumnScope.ActionButtons(
    user: User,
    realm: RealmState,
    screen: Screen.Profile,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
) {
    val actions = personActions(user.id, user, realm, here = { null }, screen.from, viewModel::writeIn, onNavigate)
    if (actions.isEmpty()) return
    var asksToMute by rememberSaveable { mutableStateOf(false) }
    val isMuted = user.id in realm.mutedUserIds
    val count = if (user.id == realm.selfUserId) actions.size else actions.size + 1
    Row(
        // Four fill the page, and fewer stay as close to each other.
        Modifier.align(Alignment.CenterHorizontally).widthIn(max = 108.dp * count).fillMaxWidth().padding(horizontal = 8.dp).padding(
            bottom = 20.dp,
        ),
    ) {
        actions.forEach { ActionButton(it.look, it.isMain, Modifier.weight(1f), it.run) }
        if (user.id != realm.selfUserId) {
            val label = if (isMuted) R.string.unmute else R.string.mute
            val icon = if (isMuted) R.drawable.ic_symbol_person else R.drawable.ic_symbol_person_off
            ActionButton(MessageAction.Look(muteLabel(user, isMuted), icon, label), isMain = false, Modifier.weight(1f)) {
                if (isMuted) viewModel.setMuted(false) else asksToMute = true
            }
        }
    }
    if (asksToMute) {
        MuteUserDialog(user.name, onConfirm = {
            asksToMute = false
            viewModel.setMuted(true)
        }) { asksToMute = false }
    }
}

/** Material's wide icon button, with its name below it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActionButton(look: MessageAction.Look, isMain: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier,
    Arrangement.spacedBy(6.dp),
    Alignment.CenterHorizontally,
) {
    val colors = MaterialTheme.colorScheme
    FilledIconButton(
        onClick,
        IconButtonDefaults.shapes(),
        Modifier.size(IconButtonDefaults.mediumContainerSize(IconButtonDefaults.IconButtonWidthOption.Wide)),
        colors = if (isMain) {
            IconButtonDefaults.filledIconButtonColors(colors.primaryContainer, colors.onPrimaryContainer)
        } else {
            IconButtonDefaults.filledIconButtonColors(colors.surfaceContainerHigh, colors.onSurface)
        },
    ) { AppIcon(look.icon, contentDescription = stringResource(look.label)) }
    Text(
        stringResource(look.short),
        Modifier.clearAndSetSemantics {},
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.Center,
    )
}

/** A few of the channels and groups you're both in, and the way to all of theirs. */
@Composable
private fun SharedGroup(user: User, realm: RealmState, viewModel: ProfileViewModel, onNavigate: (Screen) -> Unit) {
    val groups = rememberGroupsOf(user, realm)
    // A deactivated person has no channels and can't be added to anything.
    if (!hasChannels(user) && groups.count == 0) return
    val channels = rememberChannelsOf(user, realm, viewModel)
    val openAll = { onNavigate(Screen.ProfileLists(user.id)) }
    if (channels == null) {
        // The groups wait for it: they'd move down as the channels come above them.
        val hasFailed = viewModel.channels.error != null
        Group {
            if (hasFailed) {
                GroupRow(
                    stringResource(R.string.profile_channels_failed),
                    icon = R.drawable.ic_symbol_error,
                    summary = stringResource(R.string.retry),
                    onClick = viewModel.channels::load,
                )
                if (groups.count > 0) AllRow(groupCount(groups.count), openAll)
            } else {
                GroupRow(
                    stringResource(R.string.profile_channels),
                    icon = R.drawable.ic_symbol_tag,
                    summary = stringResource(R.string.person_loading),
                )
            }
        }
        return
    }
    val someChannels = channels.shared.take(FEW_CHANNELS)
    val someGroups = groups.shared.take(FEW_GROUPS)
    val shown = someChannels.size + someGroups.size
    if (shown > 0) GroupHeading(stringResource(R.string.profile_you_share))
    val counts = listOfNotNull(
        channelCount(channels.count).takeIf { channels.count > 0 },
        groupCount(groups.count).takeIf { groups.count > 0 },
    )
    val both = when (counts.size) {
        2 -> stringResource(R.string.profile_both, counts[0], counts[1])

        1 -> counts[0]

        // They may still be added to some there.
        else -> stringResource(R.string.profile_channels_and_groups)
    }
    Group {
        someChannels.forEach { ChannelRow(it.value, groupShapes(), user, realm, viewModel, onNavigate, onLeave = null) }
        someGroups.forEach { UserGroupRow(it.value, groupShapes(), user, realm, viewModel, onLeave = null) }
        AllRow(if (shown in 1..<channels.count + groups.count) stringResource(R.string.profile_all, both) else both, openAll)
    }
}

@Composable
private fun AllRow(text: String, onClick: () -> Unit) =
    GroupRow(text, onClick = onClick, end = { AppIcon(R.drawable.ic_symbol_chevron_right) })

/** All the channels and groups someone is in, from their [ProfileScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileListsScreen(
    screen: Screen.ProfileLists,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel<ProfileViewModel, ProfileViewModel.Factory> { it.create(screen.userId) },
) {
    val realm = viewModel.realm.collectWithoutUnreads().value
    val user = realm?.users?.get(screen.userId)?.takeUnless { it.isInaccessible || it.isDeleted }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { PageTitle(stringResource(R.string.profile_channels_and_groups), isTab = false) },
                navigationIcon = { AppIconButton(R.drawable.ic_symbol_arrow_back, stringResource(R.string.back), onBack) },
            )
        },
    ) { padding ->
        val bars = padding.behindGestureBar()
        val page = Modifier.padding(bars)
        when {
            realm == null -> {}
            user == null -> EmptyState(R.drawable.ic_symbol_person_off, stringResource(R.string.person_not_found), page.fillMaxSize())
            else -> ProfileLists(user, realm, viewModel, AllLists, onNavigate, page, padding.bottomBehind(bars))
        }
    }
}

private val AllLists = ProfileList.entries.toSet()
private val LargePicture = 128.dp
private const val FEW_CHANNELS = 3
private const val FEW_GROUPS = 2
