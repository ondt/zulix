package dev.ondt.zulix.ui.feed

import dagger.hilt.android.scopes.ActivityRetainedScoped
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.ui.Screen
import javax.inject.Inject

/**
 * The feeds on an activity's back stack, for the image viewer above one of them to follow it: the viewer
 * is a second view of the feed it was opened from, not a list of its own. Two accounts can show at once while one fades in.
 */
@ActivityRetainedScoped
class OpenFeeds @Inject constructor() {
    private val feeds = HashMap<Pair<AccountKey, Screen.Feed>, FeedViewModel>()

    operator fun get(account: AccountKey, screen: Screen.Feed): FeedViewModel? = synchronized(feeds) { feeds[account to screen] }

    internal fun add(account: AccountKey, screen: Screen.Feed, feed: FeedViewModel) =
        synchronized(feeds) { feeds[account to screen] = feed }

    internal fun remove(account: AccountKey, screen: Screen.Feed, feed: FeedViewModel) = synchronized(feeds) {
        if (feeds[account to screen] === feed) feeds.remove(account to screen)
    }
}
