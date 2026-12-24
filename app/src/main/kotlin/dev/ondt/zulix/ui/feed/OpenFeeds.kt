package dev.ondt.zulix.ui.feed

import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.ui.Screen
import javax.inject.Inject

/**
 * The feeds on an activity's back stack, for the image viewer above one of them to follow it: the viewer
 * is a second view of the feed it was opened from, not a list of its own.
 */
@ActivityRetainedScoped
class OpenFeeds @Inject constructor() {
    private val feeds = HashMap<Screen.Feed, FeedViewModel>()

    operator fun get(screen: Screen.Feed): FeedViewModel? = synchronized(feeds) { feeds[screen] }

    internal fun add(screen: Screen.Feed, feed: FeedViewModel) = synchronized(feeds) { feeds[screen] = feed }

    internal fun remove(screen: Screen.Feed, feed: FeedViewModel) = synchronized(feeds) {
        if (feeds[screen] === feed) feeds.remove(screen)
    }
}
