package dev.ondt.zulix.ui.channel

import androidx.compose.animation.Crossfade
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.ScreenMotion
import dev.ondt.zulix.ui.feed.FeedScreen

/**
 * A channel's feed and its topics, two views of one screen. The button in the top bar switches
 * between them in place with the tabs' crossfade, so back leaves the channel from either view and
 * each view keeps its scroll position. A channel with only the general chat has no topics to list,
 * so it shows only the feed.
 */
@Composable
fun ChannelScreen(
    channelId: Int,
    feed: Screen.Feed,
    startWithTopics: Boolean,
    generalChatOnly: Boolean,
    onBack: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onReplace: (Screen) -> Unit,
) {
    var showTopics by rememberSaveable { mutableStateOf(startWithTopics) }
    if (generalChatOnly) {
        FeedScreen(feed, onBack, onNavigate, onReplace)
        return
    }
    val views = rememberSaveableStateHolder()
    Crossfade(showTopics, animationSpec = ScreenMotion.TabFade, label = "channel view") { topics ->
        views.SaveableStateProvider(topics) {
            if (topics) {
                ChannelTopicsScreen(channelId, onBack, onNavigate, onShowFeed = { showTopics = false })
            } else {
                FeedScreen(feed, onBack, onNavigate, onReplace, onShowTopics = { showTopics = true })
            }
        }
    }
}
