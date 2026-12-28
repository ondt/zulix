package dev.ondt.zulix.ui.person

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.Tile
import dev.ondt.zulix.ui.components.TileGap
import dev.ondt.zulix.ui.components.Tiles
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.compose.mention
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.toScreen

/** Where what a sheet offers leads. [HERE] is something else on the screen that's open. */
internal enum class Leads { TO_SCREEN, HERE, NOWHERE }

/** Something to do with someone, on their card and their page. One of them [isMain] and stands out. */
internal class PersonAction(val look: MessageAction.Look, val leads: Leads, val isMain: Boolean, val run: () -> Unit)

/**
 * What the web app offers for this person, by its conditions. [here] is the conversation on screen, if any, and [from] the one
 * that they were found in: a mention goes there. [user] is null for someone the server doesn't tell you about.
 */
@Composable
internal fun personActions(
    userId: Int,
    user: User?,
    realm: RealmState,
    here: () -> Conversation?,
    from: Conversation?,
    writeIn: (Conversation, String) -> Unit,
    onNavigate: (Screen) -> Unit,
): List<PersonAction> {
    val copy = rememberCopy()
    if (user?.isDeleted == true) return emptyList()
    val isYou = userId == realm.selfUserId
    val direct = Conversation.Direct.of(listOf(userId), realm.selfUserId)
    return buildList {
        fun leadsTo(conversation: Conversation) = if (here() == conversation) Leads.HERE else Leads.TO_SCREEN

        fun add(label: Int, short: Int, icon: Int, leads: Leads = Leads.TO_SCREEN, isMain: Boolean = false, run: () -> Unit) =
            add(PersonAction(MessageAction.Look(label, icon, short), leads, isMain, run))
        if (user != null) {
            val label = if (isYou) R.string.messages_with_yourself else R.string.person_message
            add(label, label, R.drawable.ic_symbol_chat_bubble, leadsTo(direct), isMain = true) {
                // Only on screen does an empty conversation surely have no messages. Where you may not write, it's there to read.
                if (!isYou && realm.canWriteIn(direct, isKnownEmpty = here() == direct)) writeIn(direct, "")
                if (here() != direct) onNavigate(direct.toScreen())
            }
        }
        add(R.string.person_messages_sent, R.string.person_messages_sent_short, R.drawable.ic_symbol_manage_search) {
            onNavigate(Screen.Feed(Narrow.SentBy(userId)))
        }
        if (user == null) return@buildList
        if (isYou) {
            add(R.string.profile_edit, R.string.profile_edit_short, R.drawable.ic_symbol_edit) { onNavigate(Screen.EditProfile()) }
            return@buildList
        }
        val mention = realm.mention(userId, isSilent = !user.isActive)
        // In a feed of several conversations, it goes to the one the message is from.
        val target = (here() ?: from)?.takeIf { realm.canWriteIn(it, isKnownEmpty = here() == it) }
        if (target == null) {
            add(R.string.person_copy_mention, R.string.person_copy_mention_short, R.drawable.ic_symbol_alternate_email, Leads.NOWHERE) {
                copy(mention)
            }
        } else {
            add(R.string.person_mention, R.string.person_mention, R.drawable.ic_symbol_alternate_email, leadsTo(target)) {
                writeIn(target, mention)
                if (here() != target) onNavigate(target.toScreen())
            }
        }
    }
}

/** [actions] on someone's card or page: the main one as a large button, and the others as tiles below it. */
@Composable
internal fun PersonButtons(actions: List<PersonAction>, modifier: Modifier, onAct: (PersonAction) -> Unit) {
    val (main, others) = actions.partition { it.isMain }
    Column(modifier, Arrangement.spacedBy(TileGap)) {
        main.forEach { action ->
            MainButton(
                stringResource(action.look.label),
                { onAct(action) },
                Modifier.fillMaxWidth(),
                icon = action.look.icon,
                isLarge = true,
            )
        }
        if (others.isNotEmpty()) {
            Tiles(others, Modifier, isEven = true) { action, shift ->
                Tile(action.look, isDestructive = false, shift) { onAct(action) }
            }
        }
    }
}
