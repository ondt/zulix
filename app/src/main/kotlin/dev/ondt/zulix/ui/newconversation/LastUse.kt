package dev.ondt.zulix.ui.newconversation

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.home.HomeStates

/**
 * When you last wrote or read somewhere, as the ID of a message from about then, as far as the phone knows it without asking
 * the server. The server doesn't say when something was read, so it's how far you have read.
 */
data class LastUse(
    val channels: Map<Int, Long>,
    /** Of the conversation with that person alone. */
    val people: Map<Int, Long>,
    /** Of the newest conversation with that person among others. */
    val inGroups: Map<Int, Long>,
)

/** From the [newest] saved message of each conversation and who wrote in it ([senders]). */
fun RealmState.lastUse(newest: Map<Conversation, Message>, senders: Map<Conversation, List<Int>>): LastUse {
    val channels = HashMap<Int, Long>()
    val people = HashMap<Int, Long>()
    val inGroups = HashMap<Int, Long>()

    // What's unread is newer than your last visit.
    fun readUpTo(conversation: Conversation, newestId: Long) = unreads.ids(conversation).minOrNull() ?: newestId

    for ((conversation, message) in newest) {
        if (conversation !is Conversation.Topic) continue
        // With something unread, you may never have been there, unless you wrote there.
        if (unreads.count(conversation) > 0 && selfUserId !in senders[conversation].orEmpty()) continue
        val id = if (message.senderId == selfUserId) message.id else readUpTo(conversation, message.id)
        channels.merge(conversation.channelId, id, ::maxOf)
    }
    for ((conversation, newestId) in recentDirect) {
        val id = readUpTo(conversation, newestId)
        val others = conversation.otherUserIds
        when (others.size) {
            0 -> people[selfUserId] = id
            1 -> people[others[0]] = id
            else -> for (other in others) inGroups.merge(other, id, ::maxOf)
        }
    }
    return LastUse(channels, people, inGroups)
}

/** Channels and people in one list, the last used first. [HomeStates.recipients] has it worked out. */
class Recipients(val lastUse: LastUse, val list: List<Choice<Any>>)

/**
 * All of these in one list: those you wrote or read with last, then people from your group conversations, the newest first in
 * both, and then the others in the order of [PickerChoices.unused].
 */
fun PickerChoices.byLastUse(lastUse: LastUse): Recipients {
    class Used(val choice: Choice<Any>, val id: Long)

    val used = ArrayList<Used>()
    val inGroups = ArrayList<Used>()
    val others = ArrayList<Choice<Any>>(unused.size)
    for (choice in unused) {
        val value = choice.value
        val id = if (value is Channel) lastUse.channels[value.id] else lastUse.people[(value as User).id]
        val inGroup = if (id == null && value is User) lastUse.inGroups[value.id] else null
        when {
            id != null -> used += Used(choice, id)
            inGroup != null -> inGroups += Used(choice, inGroup)
            else -> others += choice
        }
    }
    val list = ArrayList<Choice<Any>>(unused.size)
    used.sortedByDescending { it.id }.mapTo(list) { it.choice }
    inGroups.sortedByDescending { it.id }.mapTo(list) { it.choice }
    list += others
    return Recipients(lastUse, list)
}
