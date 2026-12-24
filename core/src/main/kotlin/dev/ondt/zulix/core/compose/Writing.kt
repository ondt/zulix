package dev.ondt.zulix.core.compose

/** A message being written: its [text], with what's selected from [start] to [end], or the cursor where they're the same. */
data class Writing(val text: String, val start: Int, val end: Int = start) {
    val selected: String get() = text.substring(start, end)

    /** Puts [new] in place of what's selected, with the cursor after it. */
    fun replaceSelected(new: String) = Writing(text.substring(0, start) + new + text.substring(end), start + new.length)

    /** Puts [before] and [after] around what's selected, which stays selected. */
    internal fun wrap(before: String, after: String = before) = Writing(
        text.substring(0, start) + before + selected + after + text.substring(end),
        start + before.length,
        end + before.length,
    )

    /** Whether [before] and [after] are right around what's selected. */
    internal fun isAround(before: String, after: String = before) = text.startsWith(before, start - before.length) &&
        text.startsWith(after, end)

    /** Whether what's selected starts with [before] and ends with [after]. */
    internal fun isInside(before: String, after: String = before) = selected.let {
        it.length >= before.length + after.length && it.startsWith(before) && it.endsWith(after)
    }

    /** Whether something other than a new line is right before what's selected. */
    internal val hasLineBefore get() = start > 0 && text[start - 1] != '\n'

    /** Whether something other than a new line is right after what's selected. */
    internal val hasLineAfter get() = end < text.length && text[end] != '\n'
}

/** The characters of a message as the server counts them, which is not in UTF-16 units. */
fun CharSequence.characterCount(): Int = Character.codePointCount(this, 0, length)
