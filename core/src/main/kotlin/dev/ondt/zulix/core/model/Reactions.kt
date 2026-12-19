package dev.ondt.zulix.core.model

/*
 * Reactions as the web app shows them (web/src/reactions.ts in Zulip 13.5).
 *
 * A message's reactions come from the server in the order people reacted (Reaction.get_raw_db_rows
 * orders by id). The web app makes one pill per emoji, in the order of each emoji's first reaction,
 * with the people in each pill in the order they reacted (generate_clean_reactions). A live reaction
 * goes at the end of its pill, or makes a new pill at the end. Taking one back keeps the pill where
 * it is while others still have it, as the web app only drops a pill once it's empty.
 */

/** One pill per emoji, by its first reaction, people in the order they reacted; a repeat is dropped as the web app does. */
fun List<Reaction>.reactionGroups(): List<ReactionGroup> {
    val groups = LinkedHashMap<Emoji, MutableList<Int>>()
    for (reaction in this) {
        val ids = groups.getOrPut(reaction.emoji) { ArrayList(2) }
        if (reaction.userId !in ids) ids += reaction.userId
    }
    // The pill keeps the name of its first reaction, as the web app does (distinct_reactions).
    return groups.map { (emoji, ids) -> ReactionGroup(emoji, ids) }
}

/** [reaction] added at the end, unless it's there already, as when the server confirms yours. */
fun List<Reaction>.withReaction(reaction: Reaction): List<Reaction> = if (reaction in this) this else this + reaction

/**
 * [reaction] taken away. If it was its pill's first and others still have that emoji, the next of
 * them takes its place in the list, so the pill stays where it was and its people keep their order.
 */
fun List<Reaction>.withoutReaction(reaction: Reaction): List<Reaction> {
    val index = indexOf(reaction)
    if (index < 0) return this
    val result = toMutableList()
    val isFirstOfPill = (0 until index).none { this[it].emoji == reaction.emoji }
    val next = if (isFirstOfPill) (index + 1 until size).firstOrNull { this[it].emoji == reaction.emoji } else null
    if (next == null) {
        result.removeAt(index)
    } else {
        result[index] = Reaction(this[index].emoji, this[next].userId)
        result.removeAt(next)
    }
    return result
}

/**
 * Whether pills show who reacted instead of how many: with display_emoji_reaction_users on, while
 * the whole message has at most [MAX_NAMED_REACTIONS] reactions, counting every person in every
 * pill (check_should_display_reactors).
 */
fun showsReactorNames(groups: List<ReactionGroup>, displayReactionUsers: Boolean): Boolean =
    displayReactionUsers && groups.sumOf { it.userIds.size } <= MAX_NAMED_REACTIONS

const val MAX_NAMED_REACTIONS = 3

/**
 * The people who reacted as the web app's tooltip lists them: you first, then the others in the
 * order they reacted ("You, Alice and Bob reacted with :+1:", generate_title).
 */
fun ReactionGroup.tooltipOrder(selfUserId: Int): List<Int> =
    if (selfUserId in userIds) listOf(selfUserId) + (userIds - selfUserId) else userIds
