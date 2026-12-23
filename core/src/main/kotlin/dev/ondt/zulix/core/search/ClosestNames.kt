package dev.ondt.zulix.core.search

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState

/** The people whose names are closest to [typed], which is nobody's: for a typing mistake. */
fun RealmState.closestPeople(typed: String, most: Int): List<User> =
    users.values.filter { it.isSearchable && it.isActive && it.id !in mutedUserIds }.closest(typed, most) { it.name }

/** The same for channels. */
fun RealmState.closestChannels(typed: String, most: Int): List<Channel> =
    channels.values.filter { !it.isArchived }.closest(typed, most) { it.name }

private fun <T> List<T>.closest(typed: String, most: Int, name: (T) -> String): List<T> {
    val wanted = typed.trim().lowercase()
    if (wanted.isEmpty()) return emptyList()
    // A third of the letters may be wrong.
    val allowed = (wanted.length + 2) / 3
    return mapNotNull { item ->
        val whole = name(item).lowercase()
        // The whole name, one of its words, or their beginnings.
        val distance = (whole.split(' ', '-', '_') + whole).filter { it.isNotEmpty() }
            .minOfOrNull { minOf(distance(wanted, it), distance(wanted, it.take(wanted.length)) + 1) } ?: return@mapNotNull null
        (item to distance).takeIf { distance <= allowed }
    }.sortedWith(compareBy<Pair<T, Int>> { it.second }.thenBy { name(it.first).lowercase() }).take(most).map { it.first }
}

/** How many letters to add, remove, change or swap with the next to get from one to the other. */
private fun distance(from: String, to: String): Int {
    var before = IntArray(to.length + 1)
    var last = IntArray(to.length + 1) { it }
    for (i in 1..from.length) {
        val now = IntArray(to.length + 1)
        now[0] = i
        for (j in 1..to.length) {
            val change = if (from[i - 1] == to[j - 1]) 0 else 1
            now[j] = minOf(last[j] + 1, now[j - 1] + 1, last[j - 1] + change)
            if (i > 1 && j > 1 && from[i - 1] == to[j - 2] && from[i - 2] == to[j - 1]) now[j] = minOf(now[j], before[j - 2] + 1)
        }
        before = last
        last = now
    }
    return last[to.length]
}
