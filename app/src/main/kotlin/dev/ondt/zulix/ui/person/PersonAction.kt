package dev.ondt.zulix.ui.person

import androidx.compose.runtime.Composable
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canWriteIn
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.components.rememberCopy
import dev.ondt.zulix.ui.compose.mention
import dev.ondt.zulix.ui.feed.MessageAction
import dev.ondt.zulix.ui.toScreen

/**
 * Something to do with someone: a tile on their card or a button on their page. [leads] if it shows something else on the screen.
 * One of them [isMain] and stands out.
 */
internal class PersonAction(val look: MessageAction.Look, val leads: Boolean, val isMain: Boolean, val run: () -> Unit)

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
        fun add(label: Int, short: Int, icon: Int, leads: Boolean = true, isMain: Boolean = false, run: () -> Unit) =
            add(PersonAction(MessageAction.Look(label, icon, short), leads, isMain, run))
        if (user != null) {
            val label = if (isYou) R.string.messages_with_yourself else R.string.person_message
            add(label, label, R.drawable.ic_symbol_chat_bubble, isMain = true) {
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
            add(R.string.profile_edit, R.string.profile_edit_short, R.drawable.ic_symbol_edit) { onNavigate(Screen.EditProfile) }
            return@buildList
        }
        val mention = realm.mention(userId, isSilent = !user.isActive)
        // In a feed of several conversations, it goes to the one the message is from.
        val target = (here() ?: from)?.takeIf { realm.canWriteIn(it, isKnownEmpty = here() == it) }
        if (target == null) {
            add(R.string.person_copy_mention, R.string.person_copy_mention_short, R.drawable.ic_symbol_alternate_email, leads = false) {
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
