package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.reactionGroups
import dev.ondt.zulix.core.model.showsReactorNames
import dev.ondt.zulix.core.model.tooltipOrder

/**
 * Someone who reacted, with what the web app's people.get_display_full_name needs to name them:
 * "You" for you, "Muted user" for someone you muted, and "(guest)" after a guest's name where the
 * organization marks guests, "Muted user (guest)" for a muted guest. [name] is null for someone
 * this app doesn't know.
 */
data class Reactor(val userId: Int, val isYou: Boolean, val name: String?, val isMuted: Boolean, val isGuest: Boolean)

/** One pill under a message. */
data class ReactionPill(
    val emoji: Emoji,
    val count: Int,
    val isYours: Boolean,
    /** Who to name on the pill, in the order they reacted with you in your place, or null to show [count]. */
    val names: List<Reactor>?,
)

fun RealmState.reactor(id: Int): Reactor {
    val user = users[id]
    return Reactor(
        id,
        isYou = id == selfUserId,
        name = user?.name,
        isMuted = id != selfUserId && id in mutedUserIds,
        isGuest = guestIndicator && user?.isGuest == true,
    )
}

/** The pills for [reactions], in the web app's order, naming people while the web app would. */
fun RealmState.reactionPills(reactions: List<Reaction>): List<ReactionPill> {
    val groups = reactions.reactionGroups()
    val showsNames = showsReactorNames(groups, settings.showReactionNames)
    return groups.map { group ->
        ReactionPill(
            group.emoji,
            group.userIds.size,
            selfUserId in group.userIds,
            if (showsNames) group.userIds.map(::reactor) else null,
        )
    }
}

/** Everyone who reacted, pill by pill, as the web app's tooltip lists them: you first, then the others in order. */
fun RealmState.reactorsByEmoji(reactions: List<Reaction>): List<Pair<Emoji, List<Reactor>>> =
    reactions.reactionGroups().map { group -> group.emoji to group.tooltipOrder(selfUserId).map(::reactor) }

/**
 * Everyone who reacted, once each, with their emoji in the order of the pills: you first, then the
 * others in the order of their first reaction.
 */
fun RealmState.emojiByReactor(reactions: List<Reaction>): List<Pair<Reactor, List<Emoji>>> {
    val emoji = LinkedHashMap<Int, MutableList<Emoji>>()
    reactions.forEach { emoji.getOrPut(it.userId) { ArrayList(1) } }
    reactions.reactionGroups().forEach { group -> group.userIds.forEach { emoji.getValue(it) += group.emoji } }
    return emoji.entries.sortedBy { it.key != selfUserId }.map { (id, theirs) -> reactor(id) to theirs }
}
