package dev.ondt.zulip.ui

import androidx.navigation3.runtime.NavKey
import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.core.model.Narrow
import kotlinx.serialization.Serializable

/** Everywhere you can go once logged in. */
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen
    @Serializable data class Feed(val narrow: Narrow, val messageId: Long? = null) : Screen
    @Serializable data class ChannelTopics(val channelId: Int) : Screen
    @Serializable data class NewConversation(val channelId: Int? = null) : Screen
    @Serializable data class ImageViewer(val url: String, val title: String) : Screen
    @Serializable data object Settings : Screen
    @Serializable data object CustomizeTabs : Screen
}

fun Conversation.toScreen() = Screen.Feed(Narrow.InConversation(this))
