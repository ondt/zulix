package dev.ondt.zulix.ui.feed

/**
 * Where a message that's taller than the screen goes on with what's at [unseen], in whole lines: how much of it is above the
 * screen then. The two lines before that show again, to go on from. A picture that was cut goes to the top instead, without
 * anything above it, if it fits.
 *
 * [places] are the message's lines and pictures ([dev.ondt.zulix.ui.content.WholeParts]), a usual [line] is that tall, and
 * [room] is how much of the message fits on the screen, which begins at [hidden] now.
 */
internal fun nextPart(places: List<IntRange>, unseen: Int, hidden: Int, room: Int, line: Int): Int {
    val first = places.indexOfFirst { it.last > unseen + 1 }
    val new = places.getOrNull(first)

    // It always goes on, also where little fits.
    fun from(vararg starts: Int) = starts.firstOrNull { it > hidden } ?: unseen
    // Too tall to ever show whole, or something without lines.
    if (new == null || new.last - new.first > room) return from(unseen - 2 * line)
    var from = first
    if (new.last - new.first <= TALL_LINE * line) {
        while (from > 0 && first - from < 2) {
            val before = places[from - 1]
            if (before.last - before.first > TALL_LINE * line || new.last - before.first > room) break
            from--
        }
    }
    return from(places[from].first, new.first)
}

/** In usual lines, how tall one line may be. Anything taller, such as a picture, isn't shown again for going on from it. */
private const val TALL_LINE = 2.5f
