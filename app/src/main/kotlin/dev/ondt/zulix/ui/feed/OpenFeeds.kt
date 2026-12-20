package dev.ondt.zulix.ui.feed

import dev.ondt.zulix.ui.Screen
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The feeds on the back stack, for the image viewer above one of them to follow it: the viewer
 * is a second view of the feed it was opened from, not a list of its own.
 */
@Singleton
class OpenFeeds @Inject constructor() {
    private val feeds = HashMap<Screen.Feed, FeedViewModel>()

    operator fun get(screen: Screen.Feed): FeedViewModel? = synchronized(feeds) { feeds[screen] }

    internal fun add(screen: Screen.Feed, feed: FeedViewModel) = synchronized(feeds) { feeds[screen] = feed }

    internal fun remove(screen: Screen.Feed, feed: FeedViewModel) = synchronized(feeds) {
        if (feeds[screen] === feed) feeds.remove(screen)
    }
}
