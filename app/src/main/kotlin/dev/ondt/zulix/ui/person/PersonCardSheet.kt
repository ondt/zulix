package dev.ondt.zulix.ui.person

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.PresenceStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.PlainRow
import dev.ondt.zulix.ui.components.SheetDivider
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.components.rememberSheetCloser
import dev.ondt.zulix.ui.components.rememberStepCloser
import dev.ondt.zulix.ui.compose.mention
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.feed.Tile
import dev.ondt.zulix.ui.feed.Tiles
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.flow.emptyFlow

private val PictureSize = 64.dp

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

/** Something to do with someone: a tile. [leads] if it shows something else on the screen. */
private class PersonAction(val look: MessageAction.Look, val leads: Boolean, val run: () -> Unit)

/**
 * A person's [card]: who they are and what you can do with them, as
 * the web app's user_card_popover.hbs. What it says comes from what's known already, so it's all
 * there at once, also offline; only when they were last active is asked for.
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
    val actions = personActions(card, user, realm, here, card.login.drafts::writeIn, onNavigate, copy)

    // On your own card, you can change more.
    val yours = if (card.madeUp == null && card.userId == realm.selfUserId) hiltViewModel<StatusViewModel>() else null

    val notReal = card.madeUp?.let { rememberNotReal(it.user.name) }

    val isMuted = card.userId in realm.mutedUserIds
    // Null until you change it, and the card closes.
    var wasMuted by remember { mutableStateOf<Boolean?>(null) }
    var asksToMute by rememberSaveable { mutableStateOf(false) }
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
            // Someone you can't see still has a picture, the server's stand-in for it.
            PersonHeader(user, person?.avatarUrl) { user?.shownPresence { presenceOf(user) } }
            when {
                user == null || user.isDeleted -> {}
                yours != null -> YourStatusRow(realm, yours)
                else -> StatusLine(user.id, realm)
            }
            if (actions.isNotEmpty()) {
                Tiles(
                    actions,
                    Modifier.padding(horizontal = SheetMargin).padding(
                        top = if (yours ==
                            null
                        ) {
                            16.dp
                        } else {
                            8.dp
                        },
                    ),
                ) { action, shift ->
                    Tile(action.look, isDestructive = false, shift) {
                        notReal?.invoke() ?: (if (action.leads) close else leave)(action.run)
                    }
                }
            }
            if (user != null) {
                SheetDivider(Modifier.padding(top = 8.dp))
                if (!user.isDeleted) {
                    PlainRow(
                        stringResource(R.string.person_full_profile),
                        { notReal?.invoke() ?: close { onNavigate(Screen.Profile(user.id)) } },
                        icon = R.drawable.ic_symbol_info,
                        summary = stringResource(R.string.person_full_profile_text),
                    )
                }
                if (yours != null) {
                    PlainRow(
                        stringResource(R.string.profile_edit),
                        { close { onNavigate(Screen.EditProfile) } },
                        icon = R.drawable.ic_symbol_edit,
                    )
                    // Where the organization shows nobody's presence, there's nothing to hide.
                    if (!realm.isPresenceOff) InvisibleSwitch(realm, yours)
                }
                PersonFacts(
                    user,
                    realm,
                    (card.madeUp?.fields ?: realm.profileFields).filter { it.isOnCard },
                    card.session.takeIf { card.madeUp == null },
                    presenceOf(user),
                    copy,
                    onOpen = { openPerson(it, card.conversation) },
                )
                if (user.id != realm.selfUserId && !user.isDeleted) {
                    MuteRow(user, wasMuted ?: isMuted) {
                        when {
                            notReal != null -> notReal()
                            isMuted -> toggleMuted()
                            else -> asksToMute = true
                        }
                    }
                }
            }
        }
        if (asksToMute && user != null) {
            MuteUserDialog(user.name, onConfirm = {
                asksToMute = false
                toggleMuted()
            }) { asksToMute = false }
        }
    }
}

/** Who someone is, on a card or a page whose color is [behind] it. */
@Composable
internal fun PersonHeader(
    user: User?,
    avatarUrl: String?,
    behind: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    pictureSize: Dp = PictureSize,
    presence: () -> PresenceStatus?,
) = Row(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin).semantics(mergeDescendants = true) { heading() },
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    val colors = ZulixTheme.colors
    WithPresence(presence, behind) { Avatar(avatarUrl?.let { absoluteUrl(it) }, pictureSize) }
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                user?.name ?: stringResource(R.string.widget_unknown_user),
                Modifier.weight(1f, fill = false),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
            if (user?.isBot == true) AppIcon(R.drawable.ic_bot, size = 20.dp, tint = colors.botIcon)
        }
        if (user != null && !user.isDeleted) {
            Text(role(user), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** "Member", or for a bot "Bot", with its role if it's another one. */
@Composable
private fun role(user: User): String {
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
internal fun StatusLine(userId: Int, realm: RealmState) {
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

/** What the web app offers for this person, by its conditions. */
@Composable
private fun personActions(
    card: OpenCard,
    user: User?,
    realm: RealmState,
    here: () -> Conversation?,
    writeIn: (Conversation, String) -> Unit,
    onNavigate: (Screen) -> Unit,
    copy: (String) -> Unit,
): List<PersonAction> {
    if (user?.isDeleted == true) return emptyList()
    val isYou = card.userId == realm.selfUserId
    val direct = Conversation.Direct.of(listOf(card.userId), realm.selfUserId)
    return buildList {
        fun add(label: Int, short: Int, icon: Int, leads: Boolean = true, run: () -> Unit) =
            add(PersonAction(MessageAction.Look(label, icon, short), leads, run))
        if (user != null) {
            // Only on screen does an empty conversation surely have no messages.
            if (!isYou && realm.canWriteIn(direct, isKnownEmpty = here() == direct)) {
                add(R.string.person_send_dm, R.string.person_send_dm_short, R.drawable.ic_symbol_send) {
                    writeIn(direct, "")
                    if (here() != direct) onNavigate(direct.toScreen())
                }
            }
            add(
                if (isYou) R.string.person_view_own_dms else R.string.person_view_dms,
                if (isYou) R.string.messages_with_yourself else R.string.person_view_dms_short,
                R.drawable.ic_symbol_person,
            ) { if (here() != direct) onNavigate(direct.toScreen()) }
        }
        add(R.string.person_messages_sent, R.string.person_messages_sent_short, R.drawable.ic_symbol_chat_bubble) {
            onNavigate(Screen.Feed(Narrow.SentBy(card.userId)))
        }
        if (user != null && !isYou) {
            val mention = realm.mention(user.id, isSilent = !user.isActive)
            // In a feed of several conversations, it goes to the one the message is from.
            val target = (here() ?: card.conversation)?.takeIf { realm.canWriteIn(it, isKnownEmpty = here() == it) }
            if (target == null) {
                add(
                    R.string.person_copy_mention,
                    R.string.person_copy_mention_short,
                    R.drawable.ic_symbol_alternate_email,
                    leads = false,
                ) {
                    copy(mention)
                }
            } else {
                add(R.string.person_mention, R.string.person_mention, R.drawable.ic_symbol_alternate_email) {
                    writeIn(target, mention)
                    if (here() != target) onNavigate(target.toScreen())
                }
            }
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
