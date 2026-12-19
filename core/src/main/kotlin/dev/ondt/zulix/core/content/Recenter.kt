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
