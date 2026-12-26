package dev.ondt.zulix.ui.person

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.SheetTitle
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.feed.Tile
import dev.ondt.zulix.ui.feed.Tiles
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.flow.emptyFlow

private val PictureSize = 72.dp

/** Says that there's no [name] to do anything with. */
@Composable
private fun rememberNotReal(name: String): () -> Unit {
    val context = LocalContext.current
    val text = stringResource(R.string.person_not_real, name)
    return remember(context, text) {
        var shown: Toast? = null
        {
            shown?.cancel()
            shown = Toast.makeText(context, text, Toast.LENGTH_SHORT).also(Toast::show)
        }
    }
}

/**
 * A person's [card]: who they are and what you can do with them, as
 * the web app's user_card_popover.hbs. What it says comes from what's known already, so it's all
 * there at once, also offline; only when they were last active is asked for.
 *
 * It leads to the full profile, or with [ProfileLook.CARD] it is that.
 *
 * [here] is the conversation on screen, whose compose box a mention goes into.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonCardSheet(
    card: OpenCard,
    realm: RealmState,
    here: () -> Conversation?,
    viewModel: PersonCardViewModel,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
) {
    // Nothing but the messages of someone the server doesn't tell you about.
    val person = card.madeUp?.user ?: realm.users[card.userId]
    val user = person?.takeUnless { it.isInaccessible }
    val everyone by remember(card) { if (card.madeUp == null) card.session.presence else emptyFlow() }.collectAsStateWithLifecycle(null)
    fun presenceOf(user: User) = if (card.madeUp == null) everyone?.of(user) else PresenceStatus.OFFLINE
    val copy = rememberCopy()
    val copyLink = rememberCopy(R.string.link_copied)
    val look by hiltViewModel<ProfileLookViewModel>().chosen.collectAsStateWithLifecycle()
    // Made up people have no more than this.
    val profile = if (look == ProfileLook.CARD && card.madeUp == null && user != null) {
        hiltViewModel<ProfileViewModel, ProfileViewModel.Factory>(key = "profile ${user.id}") { it.create(user.id) }
    } else {
        null
    }
    val isWhole = look == ProfileLook.CARD
    val actions = personActions(card.userId, user, realm, here, card.conversation, card.login.drafts::writeIn, onNavigate).let {
        if (profile == null || it.isEmpty()) return@let it
        val link = MessageAction.Look(R.string.profile_copy_link, R.drawable.ic_symbol_link, R.string.link_copy)
        it + PersonAction(link, leads = false, isMain = false) { copyLink(profile.link) }
    }

    // On your own card, you can change more.
    val yours = if (card.madeUp == null && card.userId == realm.selfUserId) hiltViewModel<StatusViewModel>() else null

    val notReal = card.madeUp?.let { rememberNotReal(it.user.name) }
    val enlarged = rememberEnlargedPicture()

    val isMuted = card.userId in realm.mutedUserIds
    // Null until you change it, and the card closes.
    var wasMuted by remember { mutableStateOf<Boolean?>(null) }
    var asksToMute by rememberSaveable { mutableStateOf(false) }
    var openList by rememberSaveable { mutableStateOf<ProfileList?>(null) }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title = person?.name ?: stringResource(R.string.widget_unknown_user)) {
        val close = rememberSheetCloser()
        val leave = rememberStepCloser()
        fun toggleMuted() {
            wasMuted = isMuted
            leave {}
            viewModel.setMuted(card, !isMuted)
        }
        val openPerson = LocalContentEnvironment.current.onOpenPerson
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 8.dp)) {
            val activity = user?.let { activity(it, realm, card.session.takeIf { card.madeUp == null }, presenceOf(it)) }
            PersonHeader(user, activity, { user?.shownPresence { presenceOf(user) } }) {
                if (profile != null && user != null) {
                    ProfilePicture(user, PictureSize, enlarged::open, Modifier.enlarges(enlarged))
                } else {
                    // Someone you can't see still has a picture, the server's stand-in for it.
                    Avatar(person?.avatarUrl?.let { absoluteUrl(it) }, PictureSize)
                }
            }
            when {
                user == null || user.isDeleted -> {}
                yours != null -> YourStatusRow(realm, yours)
                else -> StatusLine(user.id, realm)
            }
            if (actions.isNotEmpty()) {
                Tiles(
                    actions,
                    Modifier.padding(horizontal = SheetMargin).padding(top = if (yours == null) 16.dp else 8.dp, bottom = 12.dp),
                ) { action, shift ->
                    Tile(action.look, isDestructive = false, shift, isMain = action.isMain) {
                        notReal?.invoke() ?: (if (action.leads) close else leave)(action.run)
                    }
                }
            }
            if (user == null) return@Column
            PersonNote(user)
            if (!isWhole && !user.isDeleted) {
                Group {
                    GroupRow(
                        stringResource(R.string.person_full_profile),
                        icon = R.drawable.ic_symbol_info,
                        summary = stringResource(R.string.person_full_profile_text),
                        onClick = {
                            notReal?.invoke() ?: close { onNavigate(Screen.Profile(user.id, here() ?: card.conversation)) }
                        },
                        end = { AppIcon(R.drawable.ic_symbol_chevron_right) },
                    )
                }
            }
            // Where the organization shows nobody's presence, there's nothing to hide.
            if (yours != null && !realm.isPresenceOff) Group { InvisibleSwitch(realm, yours) }
            PersonFacts(
                user,
                realm,
                (card.madeUp?.fields ?: realm.profileFields).filter { isWhole || it.isOnCard },
                isWhole,
                copy,
                onOpen = { openPerson(it, card.conversation) },
            )
            if (user.isDeleted) return@Column
            if (profile != null) ListRows(user, realm, profile) { openList = it }
            if (user.id != realm.selfUserId) {
                MuteRow(user, wasMuted ?: isMuted) {
                    when {
                        notReal != null -> notReal()
                        isMuted -> toggleMuted()
                        else -> asksToMute = true
                    }
                }
            }
            if (isWhole) PersonFootnotes(user, copy)
        }
        if (asksToMute && user != null) {
            MuteUserDialog(user.name, onConfirm = {
                asksToMute = false
                toggleMuted()
            }) { asksToMute = false }
        }
        openList?.let { list ->
            if (profile != null && user != null) {
                ListSheet(list, user, realm, profile, { screen -> close { onNavigate(screen) } }) { openList = null }
            }
        }
        ViewerOverSheet(enlarged)
    }
}

/** How many channels and groups [user] is in, each of which opens the list. */
@Composable
private fun ListRows(user: User, realm: RealmState, viewModel: ProfileViewModel, onOpen: (ProfileList) -> Unit) = Group {
    val isYou = user.id == realm.selfUserId
    val directory = LocalContentEnvironment.current.directory
    val channels = rememberChannelsOf(user, realm, viewModel)
    val groups = rememberGroupsOf(user, realm)
    // Two lines whatever is known, so that nothing moves as the server answers.
    ListRow(
        R.drawable.ic_symbol_tag,
        if (channels == null || channels.count == 0) stringResource(R.string.profile_channels) else channelCount(channels.count),
        when {
            !hasChannels(user) -> stringResource(R.string.profile_channels_deactivated)
            channels == null && viewModel.channels.error != null -> stringResource(R.string.profile_channels_failed)
            channels == null -> stringResource(R.string.person_loading)
            channels.count == 0 -> stringResource(R.string.profile_none)
            isYou -> someOf(channels.others.map { it.value.name })
            channels.shared.isEmpty() -> stringResource(R.string.profile_share_none)
            else -> stringResource(R.string.profile_share_count, channels.shared.size)
        },
    ) { onOpen(ProfileList.CHANNELS) }
    ListRow(
        R.drawable.ic_symbol_group,
        if (groups.count == 0) stringResource(R.string.profile_groups) else groupCount(groups.count),
        if (groups.count == 0) {
            stringResource(R.string.profile_none)
        } else {
            someOf((groups.shared + groups.others).map { directory.groupName(it.value) })
        },
    ) { onOpen(ProfileList.GROUPS) }
}

@Composable
private fun ListRow(icon: Int, title: String, summary: String, onClick: () -> Unit) =
    GroupRow(title, icon = icon, summary = summary, onClick = onClick, end = { AppIcon(R.drawable.ic_symbol_chevron_right) })

/** "garden, kitchen, 9 more". */
@Composable
private fun someOf(names: List<String>): String {
    if (names.size <= SOME_NAMES + 1) return names.joinToString()
    return stringResource(R.string.profile_and_more, names.take(SOME_NAMES).joinToString(), names.size - SOME_NAMES)
}

@Composable
internal fun channelCount(count: Int) = pluralStringResource(R.plurals.profile_channel_count, count, count)

@Composable
internal fun groupCount(count: Int) = pluralStringResource(R.plurals.profile_group_count, count, count)

/** One of the lists, as a step of the card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListSheet(
    list: ProfileList,
    user: User,
    realm: RealmState,
    viewModel: ProfileViewModel,
    onNavigate: (Screen) -> Unit,
    onDismiss: () -> Unit,
) {
    val isYou = user.id == realm.selfUserId
    val title = when (list) {
        ProfileList.CHANNELS ->
            if (isYou) stringResource(R.string.profile_channels_you) else stringResource(R.string.profile_channels_of, user.name)

        ProfileList.GROUPS ->
            if (isYou) stringResource(R.string.profile_groups_you) else stringResource(R.string.profile_groups_of, user.name)
    }
    AppBottomSheet(onDismiss, rememberFullSheetState(), title) {
        // As high for every list, so that typing in the field moves nothing.
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            SheetTitle(title)
            ProfileLists(user, realm, viewModel, setOf(list), onNavigate)
        }
    }
}

/** Who someone is, on their card. */
@Composable
private fun PersonHeader(user: User?, activity: String?, presence: () -> PresenceStatus?, picture: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    WithPresence(presence, MaterialTheme.colorScheme.surfaceContainerLow, picture)
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                user?.name ?: stringResource(R.string.widget_unknown_user),
                Modifier.weight(1f, fill = false),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
            if (user?.isBot == true) AppIcon(R.drawable.ic_bot, size = 20.dp, tint = ZulixTheme.colors.botIcon)
        }
        listOfNotNull(user?.takeUnless { it.isDeleted }?.let { role(it) }, activity).forEach {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** "Member", or for a bot "Bot", with its role if it's another one. */
@Composable
internal fun role(user: User): String {
    val role = stringResource(roleName(user))
    return when {
        user.isSystemBot -> stringResource(R.string.person_system_bot)
        !user.isBot -> role
        user.role == User.ROLE_MEMBER -> stringResource(R.string.bot)
        else -> stringResource(R.string.person_bot_role, role.lowercase())
    }
}

@StringRes
internal fun roleName(user: User): Int = when (user.role) {
    User.ROLE_OWNER -> R.string.role_owner
    User.ROLE_ADMINISTRATOR -> R.string.role_administrator
    User.ROLE_MODERATOR -> R.string.role_moderator
    User.ROLE_GUEST -> R.string.role_guest
    else -> R.string.role_member
}

@Composable
private fun StatusLine(userId: Int, realm: RealmState) {
    val text = realm.statusText(userId)
    val emoji = realm.statusEmoji(userId)
    if (text.isEmpty() && emoji == null) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = SheetMargin).padding(top = 12.dp).semantics(mergeDescendants = true) {},
        Arrangement.spacedBy(8.dp),
    ) {
        val colors = MaterialTheme.colorScheme
        val style = MaterialTheme.typography.bodyLarge
        if (emoji != null) {
            if (realm.showsEmojiAsText) {
                Text(":${emoji.name}:", color = colors.onSurfaceVariant, style = style)
            } else {
                EmojiView(emoji, realm, 22.dp)
            }
        }
        if (text.isEmpty()) {
            Text(
                stringResource(R.string.person_no_status_text),
                color = colors.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
                style = style,
            )
        } else {
            Text(text, color = colors.onSurface, style = style)
        }
    }
}

/** What the dot on someone's picture says, or null for none. */
internal inline fun User.shownPresence(presence: () -> PresenceStatus?): PresenceStatus? = when {
    isDeleted -> null
    !isActive -> PresenceStatus.DEACTIVATED
    isBot -> null
    else -> presence()
}

private const val SOME_NAMES = 2
