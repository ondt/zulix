package dev.ondt.zulix.ui

import androidx.navigation3.runtime.NavKey
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.ui.home.HomeView
import kotlinx.serialization.Serializable

/** Everywhere you can go once logged in. */
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen
    @Serializable data class Feed(val narrow: Narrow, val messageId: Long? = null) : Screen
    /** One of the home screen's lists that aren't feeds, opened from a top bar button or from More. */
    @Serializable data class HomeList(val view: HomeView) : Screen
    @Serializable data class ChannelTopics(val channelId: Int) : Screen
    @Serializable data class NewConversation(val channelId: Int? = null) : Screen
    @Serializable data class ImageViewer(val url: String, val title: String) : Screen
    @Serializable data object Settings : Screen
    @Serializable data object CustomizeTabs : Screen
}

fun Conversation.toScreen() = Screen.Feed(Narrow.InConversation(this))

/** A view that isn't a tab opens as its own screen: a feed, or the same list the tab shows. */
fun HomeView.toScreen(): Screen = narrow?.let { Screen.Feed(it) } ?: Screen.HomeList(this)
