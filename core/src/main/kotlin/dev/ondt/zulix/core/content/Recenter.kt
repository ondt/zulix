package dev.ondt.zulix.core.content

/**
 * The web app's recenter_view and set_message_position (message_viewport.ts), for a message whose
 * [top] is that far below the top of a visible area [visibleHeight] tall, and which is [height]
 * tall: where its top should go, from the top of the area, or null where it stays.
 *
 * A message whose top is above the area goes half way down it, and one whose bottom is below it a
 * seventh of the way down; either way no lower than keeps all of it in view, and one taller than
 * the area goes to its top.
 */
fun recenteredTop(top: Float, height: Float, visibleHeight: Float): Float? {
    val ratio = when {
        top < 0f -> 1f / 2
        top + height > visibleHeight -> 1f / 7
        else -> return null
    }
    var down = visibleHeight * ratio
    if (down + height > visibleHeight) down = (visibleHeight - height).coerceAtLeast(0f)
    return down
}

/**
 * After a long message is condensed with its top kept in place: where its top should go, as
 * [recenteredTop] puts it, but only where the top is above the visible area, so the reader isn't
 * left in the middle of the next message. A message whose top is in view stays where it is, even
 * if its bottom is below the area. Null where it stays.
 */
fun topAfterCondensing(top: Float, height: Float, visibleHeight: Float): Float? =
    if (top < 0f) recenteredTop(top, height, visibleHeight) else null

/**
 * How tall a long message shows while it opens or closes: from [condensed] at [fraction] 0 to
 * [whole] at 1, rounded to whole pixels.
 */
fun longMessageHeight(condensed: Int, whole: Int, fraction: Float): Int =
    (condensed + (whole - condensed) * fraction.coerceIn(0f, 1f)).toInt().let { if (fraction >= 1f) whole else it }
