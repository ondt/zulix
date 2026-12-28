package dev.ondt.zulix.ui

import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.ConnectionStatus
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * The screens an account was left on, from the bottom up, as they're saved for a later start of the app: ids and the names of
 * topics, and nothing that was read or written there.
 */
@Serializable
class LeftScreens private constructor(private val left: List<Left>) {
    /** [newest]: the newest message there was in the topic that [screen] shows, which tells where the topic is now if it moved. */
    @Serializable
    private class Left(val screen: Screen, val newest: Long? = null)

    val screens: List<Screen> get() = left.map { it.screen }

    fun encode(): String = Json.encodeToString(this)

    /**
     * What to show instead of these [screens] now, once the server has told what changed since: another screen for a topic
     * that was moved or renamed, or null for what's gone. Without a connection, or if the server doesn't tell, a screen stays.
     */
    suspend fun changed(session: ZulipSession): Map<Screen, Screen?> {
        session.status.first { it == ConnectionStatus.LIVE }
        val channels = session.state.filterNotNull().first().channels
        val changed = HashMap<Screen, Screen?>()
        for (it in left) {
            val topic = it.screen.topic
            val channelId = it.screen.channelId
            if (topic != null) {
                val now = session.moves.find(topic, it.newest)
                if (now != topic) changed[it.screen] = now?.toScreen()
            } else if (channelId != null && channelId !in channels) {
                changed[it.screen] = null
            }
        }
        return changed
    }

    companion object {
        /**
         * Of the [open] screens, those that can open again. What's written or chosen on a screen isn't saved, so the first one
         * that's for that ends them, as do pictures, videos and what depends on one message. [newest] knows a topic's newest message.
         */
        fun of(open: List<Screen>, newest: (Conversation.Topic) -> Long?) = LeftScreens(
            open.takeWhile { it.canOpenAgain }.map { screen ->
                val plain = when (screen) {
                    // As it opens by itself, since the messages around may be others by then.
                    is Screen.Feed -> Screen.Feed(screen.narrow)

                    // What's typed isn't saved.
                    is Screen.BrowseChannels -> Screen.BrowseChannels()

                    is Screen.AppSettings -> Screen.AppSettings()

                    else -> screen
                }
                Left(plain, plain.topic?.let(newest))
            },
        )

        /** Null for what another version saved in a way this one doesn't know. */
        fun decode(saved: String): LeftScreens? = try {
            Json.decodeFromString<LeftScreens>(saved).takeIf { it.left.firstOrNull()?.screen == Screen.Home }
        } catch (_: IllegalArgumentException) {
            null
        }

        private val Screen.topic get() = ((this as? Screen.Feed)?.narrow as? Narrow.InConversation)?.conversation as? Conversation.Topic

        private val Screen.channelId
            get() = when (this) {
                is Screen.ChannelTopics -> channelId
                is Screen.ChannelSubscribers -> channelId
                is Screen.Feed -> (narrow as? Narrow.InChannel)?.channelId
                else -> null
            }

        // Without an else, so that a new screen has to say.
        private val Screen.canOpenAgain: Boolean
            get() = when (this) {
                is Screen.Feed -> narrow !is Narrow.Search

                Screen.Home, is Screen.HomeList, is Screen.ChannelTopics, is Screen.BrowseChannels, Screen.ArchivedChannels,
                is Screen.People,
                is Screen.Drafts, Screen.Scheduled, Screen.Reminders, Screen.Settings, Screen.AccountSettings, is Screen.EditProfile,
                Screen.Preferences, Screen.Privacy, Screen.NotificationSettings, Screen.ChannelNotifications,
                Screen.ConfiguredTopics, Screen.MutedPeople, Screen.AlertWords, Screen.LoginSettings, Screen.Uploads, Screen.Bots,
                is Screen.AppSettings, Screen.CustomizeTabs, Screen.MessageMenuSettings, Screen.GoingOnSettings, Screen.FormattingHelp,
                Screen.About, Screen.Licenses, is Screen.Profile, is Screen.ProfileList, Screen.Invitations,
                is Screen.ChannelSubscribers, Screen.UserGroups, Screen.Roles, Screen.DeactivatedGroups,
                is Screen.GroupMembers, is Screen.AssignedPermissions, Screen.CustomEmoji, Screen.Statistics,
                -> true

                is Screen.BotForm, is Screen.IntegrationUrl, is Screen.CreateChannel, Screen.NewChannelSubscribers,
                is Screen.ChannelSettings, is Screen.ChannelPermissions, is Screen.ChannelWhoCan, is Screen.ChannelWhoElseCan,
                is Screen.AddSubscribers, Screen.CreateGroup, Screen.NewGroupMembers, is Screen.GroupSettings,
                is Screen.GroupPermissions, is Screen.GroupWhoCan, is Screen.GroupWhoElseCan, is Screen.AddGroupMembers,
                Screen.AddEmoji,
                is Screen.Invite, is Screen.InviteChannels, is Screen.InviteGroups,
                is Screen.NewConversation, is Screen.NewTopic, is Screen.Search, is Screen.AllTopics,
                is Screen.MoveMessages, is Screen.AddOrganization,
                is Screen.MediaViewer, is Screen.EditHistory, is Screen.LicenseText,
                -> false

                Screen.Debug, Screen.Storage, Screen.Memory, is Screen.StorageDetails, Screen.ConnectionLog, Screen.PushLog,
                Screen.StartTimes, Screen.CrashReports, is Screen.CrashReport,
                -> false
            }
    }
}
