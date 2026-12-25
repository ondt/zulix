package dev.ondt.zulix.ui

/**
 * A place in a sound or video. To the nearest second, as Media3's own players show it (Util.getStringForTime), because a
 * file's length is often a few milliseconds off: a sound of 4 seconds may say 3.99.
 */
fun playerTime(milliseconds: Int): String {
    val seconds = (milliseconds + 500) / 1000
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

/** How long a sound or video is: at least a second, as "0:00" would look like an empty file. */
fun playerLength(milliseconds: Int): String = playerTime(milliseconds.coerceAtLeast(1000))
