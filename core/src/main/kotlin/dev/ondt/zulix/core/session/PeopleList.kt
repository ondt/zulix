package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.recent.directMatches

/** Whose turn it is in the list of people. */
enum class PeopleSection { ALL, CONVERSATION, CHANNEL, OTHERS }

/**
 * The people of a [section], or null while the server hasn't told who they are. [size] counts those too that the list leaves out
 * because they're offline.
 */
data class PeopleGroup(val section: PeopleSection, val people: List<User>?, val size: Int)

data class PeopleList(val groups: List<PeopleGroup>, val leavesOutOffline: Boolean)

/**
 * The feed the list was opened from. [writers] sent the messages of a topic, and [subscribers] are the channel's, or null while
 * they aren't known.
 */
data class PeopleAround(val narrow: Narrow, val writers: Set<Int> = emptySet(), val subscribers: Set<Int>? = null) {
    /** Null for direct messages. */
    val channelId: Int?
        get() = when (narrow) {
            is Narrow.InChannel -> narrow.channelId
            is Narrow.InConversation -> (narrow.conversation as? Conversation.Topic)?.channelId
            else -> null
        }
}

/**
 * The web app's list of people (buddy_data.ts, buddy_list.ts): you, then who is active, idle and offline, each by name. [around] puts
 * the people of a conversation and its channel before the others. The [query] finds people by name whether or not they're offline, and
 * then you're not first. Without [showsOffline] it leaves them out, except for those of the conversation itself. Unlike in the web
 * app, that's never decided by how many there are.
 *
 * [listed] are the people to list, by name: no bots, nobody you muted, and nobody deactivated or whom you may not see. Sorting
 * thousands of names takes a while, so that's done once for all lists. Only a direct conversation also has its deactivated people.
 */
fun RealmState.peopleList(
    listed: List<User>,
    presence: Presence?,
    around: PeopleAround?,
    query: String,
    showsOffline: Boolean,
): PeopleList {
    val direct = (around?.narrow as? Narrow.InConversation)?.conversation as? Conversation.Direct
    val recipients = direct?.let { it.otherUserIds.toSet() + selfUserId }
    val writers = recipients ?: around?.writers.orEmpty()
    val channel = around?.channelId?.let(::channel)?.takeIf(::canRead)
    val subscribers = around?.subscribers

    fun rank(user: User) = when {
        user.id == selfUserId && query.isEmpty() -> 0
        presence?.of(user) == PresenceStatus.ACTIVE -> 1
        presence?.of(user) == PresenceStatus.IDLE -> 2
        else -> OFFLINE
    }

    val ids = listed.mapTo(HashSet()) { it.id }
    val gone = direct?.otherUserIds.orEmpty().filter { it !in ids && it !in mutedUserIds }.mapNotNull(users::get)
        .filter { !it.isBot && !it.isDeleted }
    val candidates = (listed + gone).filter { query.isEmpty() || directMatches(query, listOf(it)) }

    var leavesOut = false
    fun group(section: PeopleSection, people: List<User>): PeopleGroup {
        val ranked = people.groupBy(::rank)
        val hidesOffline = !showsOffline && query.isEmpty() && section != PeopleSection.CONVERSATION
        if (hidesOffline && OFFLINE in ranked) leavesOut = true
        val shown = (0..OFFLINE).filterNot { hidesOffline && it == OFFLINE }.flatMap { ranked[it].orEmpty() }
        return PeopleGroup(section, shown, people.size)
    }

    if (around == null) return PeopleList(listOf(group(PeopleSection.ALL, candidates)), leavesOut)
    val (here, rest) = candidates.partition { it.id in writers }
    val groups = ArrayList<PeopleGroup>()
    if (here.isNotEmpty()) groups += group(PeopleSection.CONVERSATION, here)
    if (channel != null && subscribers == null) {
        // Until it's known who is in it, nobody can be among the others either.
        groups += PeopleGroup(PeopleSection.CHANNEL, null, 0)
        return PeopleList(groups, leavesOut)
    }
    val (inChannel, others) = rest.partition { channel != null && it.id in subscribers.orEmpty() }
    // Also with nobody in it, as the others would be misleading without it. What's typed leaves only groups with a match.
    if (channel != null && (inChannel.isNotEmpty() || query.isEmpty())) groups += group(PeopleSection.CHANNEL, inChannel)
    if (others.isNotEmpty()) groups += group(PeopleSection.OTHERS, others)
    return PeopleList(groups, leavesOut)
}

private const val OFFLINE = 3
