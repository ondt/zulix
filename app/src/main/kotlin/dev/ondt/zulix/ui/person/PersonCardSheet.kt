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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.ondt.zulix.ui.components.SheetDivider
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.compose.mention
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.feed.Tile
import dev.ondt.zulix.ui.feed.Tiles
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.toScreen
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

private val PictureSize = 64.dp

/**
 * The card of the person [viewModel] has open, if any: who they are and what you can do with them, as
 * the web app's user_card_popover.hbs. What it says comes from what's known already, so it's all
 * there at once, also offline; only when they were last active is asked for.
 *
 * [here] is the conversation on screen, whose compose box a mention goes into.
 */
@Composable
fun PersonCard(viewModel: PersonCardViewModel, realm: RealmState, here: () -> Conversation?, onNavigate: (Screen) -> Unit) {
    val card = viewModel.card ?: return
    PersonCardSheet(card, realm, here, viewModel, onNavigate, onOpen = {
        viewModel.close()
        viewModel.card = OpenCard(card.session, it, card.conversation)
    }, viewModel::close)
}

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

/** Something to do with someone: a tile. */
private class PersonAction(val look: MessageAction.Look, val run: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonCardSheet(
    card: OpenCard,
    realm: RealmState,
    here: () -> Conversation?,
    viewModel: PersonCardViewModel,
    onNavigate: (Screen) -> Unit,
    /** Shows someone else's card instead. */
    onOpen: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var isClosing by remember { mutableStateOf(false) }

    /** Closes the card, and then runs [then]. Only once, however often you tap. */
    fun close(then: () -> Unit) {
        if (isClosing) return
        isClosing = true
        scope.launch {
            sheet.hide()
            onDismiss()
            then()
        }
    }

    // Nothing but the messages of someone the server doesn't tell you about.
    val person = card.madeUp?.user ?: realm.users[card.userId]
    val user = person?.takeUnless { it.isInaccessible }
    val everyone by remember(card) { if (card.madeUp == null) card.session.presence else emptyFlow() }.collectAsStateWithLifecycle(null)
    fun presenceOf(user: User) = if (card.madeUp == null) everyone?.of(user) else PresenceStatus.OFFLINE
    val copy = rememberCopy()
    val actions = personActions(card, user, realm, here, viewModel::writeIn, onNavigate, copy)

    val notReal = card.madeUp?.let { rememberNotReal(it.user.name) }

    val isMuted = card.userId in realm.mutedUserIds
    // The row doesn't change while the card closes.
    var showsMuted by remember { mutableStateOf(isMuted) }
    if (!isClosing) SideEffect { showsMuted = isMuted }

    fun toggleMuted() {
        close {}
        viewModel.setMuted(!isMuted)
    }
    AppBottomSheet(onDismiss, sheet) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth().padding(bottom = 8.dp)) {
            // Someone you can't see still has a picture, the server's stand-in for it.
            Header(user, person?.avatarUrl, realm) {
                when {
                    user == null || user.isDeleted -> null
                    !user.isActive -> PresenceStatus.DEACTIVATED
                    user.isBot -> null
                    else -> presenceOf(user)
                }
            }
            if (user != null && !user.isDeleted) Status(user.id, realm)
            if (actions.isNotEmpty()) {
                Tiles(actions, Modifier.padding(horizontal = SheetMargin).padding(top = 16.dp)) { action, shift ->
                    Tile(action.look, isDestructive = false, shift) { notReal?.invoke() ?: close(action.run) }
                }
            }
            if (user != null) {
                SheetDivider(Modifier.padding(top = 8.dp))
                PersonFacts(
                    user,
                    realm,
                    card.madeUp?.fields ?: realm.profileFields,
                    card.session.takeIf { card.madeUp == null },
                    presenceOf(user),
                    copy,
                    onOpen,
                    closeFirst = ::close,
                )
                if (user.id != realm.selfUserId && !user.isDeleted) {
                    MuteRow(user, showsMuted) {
                        when {
                            notReal != null -> notReal()
                            isMuted -> toggleMuted()
                            else -> viewModel.asksToMute = true
                        }
                    }
                }
            }
        }
    }
    if (viewModel.asksToMute && user != null) {
        MuteUserDialog(user.name, onConfirm = {
            viewModel.asksToMute = false
            toggleMuted()
        }) { viewModel.asksToMute = false }
    }
}

@Composable
private fun Header(user: User?, avatarUrl: String?, realm: RealmState, presence: () -> PresenceStatus?) = Row(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin).semantics(mergeDescendants = true) { heading() },
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    val colors = ZulixTheme.colors
    WithPresence(presence, MaterialTheme.colorScheme.surfaceContainerLow) { Avatar(avatarUrl?.let { absoluteUrl(it) }, PictureSize) }
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                user?.name ?: stringResource(R.string.widget_unknown_user),
                Modifier.weight(1f, fill = false),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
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
private fun roleName(user: User): Int = when (user.role) {
    User.ROLE_OWNER -> R.string.role_owner
    User.ROLE_ADMINISTRATOR -> R.string.role_administrator
    User.ROLE_MODERATOR -> R.string.role_moderator
    User.ROLE_GUEST -> R.string.role_guest
    else -> R.string.role_member
}

@Composable
private fun Status(userId: Int, realm: RealmState) {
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
        fun add(label: Int, short: Int, icon: Int, run: () -> Unit) = add(PersonAction(MessageAction.Look(label, icon, short), run))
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
                add(R.string.person_copy_mention, R.string.person_copy_mention_short, R.drawable.ic_symbol_alternate_email) {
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
