package dev.ondt.zulix.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavKey
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.model.ChannelPermission
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.GroupPermission
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.StoragePart
import dev.ondt.zulix.ui.home.HomeView
import dev.ondt.zulix.ui.person.ProfileListKind
import dev.ondt.zulix.ui.settings.AppSetting
import kotlinx.serialization.Serializable
import dev.ondt.zulix.core.model.Search as MessageSearch

/** Where the top and bottom of a message are on screen, in pixels from the top of the feed's list. */
@Serializable data class MessagePlace(
    val top: Int,
    val bottom: Int,
    /** How high that feed was, if the message is to stay as far from the bottom edge, which the keyboard moves, and not from the top. */
    val height: Int? = null,
)

/**
 * What was gone to in step [number] of a [trail], or with [isReturn], what that step left, forward or back. [isReading] if the
 * button that goes through unread messages led here.
 */
@Serializable data class TrailStep(val trail: Int, val number: Int, val isReturn: Boolean = false, val isReading: Boolean = false)

/** Everywhere you can go once logged in. */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen

    /**
     * Opens at [messageId] if given, which stays where it was in the feed you came from if [place] says where.
     * [isFound] for the results inside the search screen, which this screen never is by itself.
     */
    @Serializable
    data class Feed(
        val narrow: Narrow,
        val messageId: Long? = null,
        val place: MessagePlace? = null,
        val isFound: Boolean = false,
        /** Whether it opens at the newest message rather than the first unread one. */
        val opensAtNewest: Boolean = false,
        /** Its place among the conversations read one after another ([ConversationTrail]). */
        val step: TrailStep? = null,
        /** Whether a list of conversations led here, and not a notification, link or search, which are about one message or conversation. */
        val isFromList: Boolean = false,
        /** Whether the message is what was asked for, and not only where the feed opens. It pulses once then. */
        val pulses: Boolean = false,
    ) : Screen

    /** One of the home screen's lists that aren't feeds, opened from More. */
    @Serializable data class HomeList(val view: HomeView) : Screen

    /** The messages you started writing, first those in the conversation you came [from]. */
    @Serializable data class Drafts(val from: Conversation? = null) : Screen

    /** The messages the server sends later. */
    @Serializable data object Scheduled : Screen

    /** The reminders of messages that weren't sent yet. */
    @Serializable data object Reminders : Screen

    @Serializable data class ChannelTopics(val channelId: Int) : Screen {
        /** The channel's feed, which is beside its topics. */
        val feed get() = Feed(Narrow.InChannel(channelId), isFromList = true)
    }

    /** The list of people, with those of the feed [from] first. */
    @Serializable data class People(val from: Narrow) : Screen

    /** The channels you aren't subscribed to. [text] is typed to find some. */
    @Serializable data class BrowseChannels(val text: String = "") : Screen

    /** Every topic of the channels you're in, to find some by their name. [text] is typed. */
    @Serializable data class AllTopics(val text: String) : Screen

    @Serializable data object ArchivedChannels : Screen

    /** The form for a new channel, with [folderId] chosen already if given. The pages below are parts of it. */
    @Serializable data class CreateChannel(val folderId: Int? = null) : Screen

    @Serializable data object NewChannelSubscribers : Screen

    /** The settings of a channel that exists. */
    @Serializable data class ChannelSettings(val channelId: Int) : Screen

    /** A page of [ChannelSettings], or of [CreateChannel] without an ID, as the two below. */
    @Serializable data class ChannelPermissions(val channelId: Int? = null) : Screen

    /** Chooses who has the [permission]. */
    @Serializable data class ChannelWhoCan(val permission: ChannelPermission, val channelId: Int? = null) : Screen

    /** Finds a group or person to have it too. */
    @Serializable data class ChannelWhoElseCan(val permission: ChannelPermission, val channelId: Int? = null) : Screen

    /** Who is subscribed to a channel. */
    @Serializable data class ChannelSubscribers(val channelId: Int) : Screen

    @Serializable data class AddSubscribers(val channelId: Int) : Screen

    /** The user groups, yours first. */
    @Serializable data object UserGroups : Screen

    /** The system's groups, one for each role. */
    @Serializable data object Roles : Screen

    @Serializable data object DeactivatedGroups : Screen

    /** The form for a new group. */
    @Serializable data object CreateGroup : Screen

    @Serializable data object NewGroupMembers : Screen

    /** The settings of a group that exists. */
    @Serializable data class GroupSettings(val groupId: Int) : Screen

    /** A page of [GroupSettings], or of [CreateGroup] without an ID, as the two below. */
    @Serializable data class GroupPermissions(val groupId: Int? = null) : Screen

    @Serializable data class GroupWhoCan(val permission: GroupPermission, val groupId: Int? = null) : Screen

    @Serializable data class GroupWhoElseCan(val permission: GroupPermission, val groupId: Int? = null) : Screen

    /** What the group may do elsewhere. */
    @Serializable data class AssignedPermissions(val groupId: Int) : Screen

    @Serializable data class GroupMembers(val groupId: Int) : Screen

    @Serializable data class AddGroupMembers(val groupId: Int) : Screen

    /** The custom emoji of the organization. */
    @Serializable data object CustomEmoji : Screen

    /** The form for a new custom emoji. */
    @Serializable data object AddEmoji : Screen

    /** Invites people to the organization, or creates a link to join it. The two pages below are parts of it. */
    @Serializable data class Invite(val way: InviteWay) : Screen

    @Serializable data class InviteChannels(val way: InviteWay) : Screen

    @Serializable data class InviteGroups(val way: InviteWay) : Screen

    /** The invitations that weren't used yet. */
    @Serializable data object Invitations : Screen

    /** Everything about someone, from their card. A mention of them goes to the conversation that was opened [from]. */
    @Serializable data class Profile(val userId: Int, val from: Conversation? = null) : Screen

    /** The channels or groups they're in, from their [Profile]. */
    @Serializable data class ProfileList(val userId: Int, val kind: ProfileListKind) : Screen

    /** [isDirect]: only with people. */

    // With isDirect, only people are offered, no channels.
    @Serializable data class NewConversation(val isDirect: Boolean = false) : Screen

    @Serializable data class NewTopic(val channelId: Int?) : Screen

    /**
     * [media], in message order, starting at [index]. Opened from a [feed], it shows that feed's
     * images and videos instead and follows it, starting at the one given. A video file it opens with plays at once.
     */
    @Serializable data class MediaViewer(val media: List<ViewerMedia>, val index: Int = 0, val feed: Feed? = null) : Screen

    /**
     * Message search, everywhere you can read or only in [scope]: a conversation or a channel. With
     * [search], it searches for that at once.
     */
    @Serializable data class Search(val scope: Narrow? = null, val search: MessageSearch? = null) : Screen

    /**
     * The edits and moves of a message, which was in [conversation] when this was opened, and
     * [isEdited] and [isMoved] by then.
     */
    @Serializable
    data class EditHistory(val messageId: Long, val conversation: Conversation, val isEdited: Boolean, val isMoved: Boolean) : Screen

    /**
     * The form to move messages of the topic [from]: [message], and others with it if you choose so, or without one the
     * whole topic. [isRename] if it only changes the topic's name.
     */
    @Serializable
    data class MoveMessages(val from: Conversation.Topic, val message: MovedMessage? = null, val isRename: Boolean = false) : Screen

    /**
     * The message that a move starts from. [senderId] sent it at [sentAt], in seconds since 1970. [suggestsOne] when the
     * feed it was chosen in shows only some messages of a topic.
     */
    @Serializable
    data class MovedMessage(val id: Long, val senderId: Int, val sentAt: Long, val suggestsOne: Boolean)

    /**
     * The login to another organization, at [address] if given. [again] is the id of an account whose login has ended, to
     * log in to again.
     */
    @Serializable data class AddOrganization(val address: String = "", val again: String? = null) : Screen

    /** Settings' first page, which opens the ones below. */
    @Serializable data object Settings : Screen

    /** How much the organization uses Zulip. */
    @Serializable data object Statistics : Screen

    /** Settings saved in the Zulip account, which other Zulip apps share. */
    @Serializable data object AccountSettings : Screen

    /** Your name, picture and what else others see about you. Scrolled to the first required field that's empty if it [showsMissing] ones. */
    @Serializable data class EditProfile(val showsMissing: Boolean = false) : Screen

    /** Your email address, password and API key, and the end of the account. */
    @Serializable data object LoginSettings : Screen

    /** The files you uploaded. */
    @Serializable data object Uploads : Screen

    /** Your bots and everyone else's, from [AccountSettings]. */
    @Serializable data object Bots : Screen

    /** The form for a new bot, or to change yours with [botId]. */
    @Serializable data class BotForm(val botId: Int? = null) : Screen

    /** Makes the address at which a service sends messages through your bot. */
    @Serializable data class IntegrationUrl(val botId: Int) : Screen

    /** How Zulip looks and behaves for you, from [AccountSettings]. */
    @Serializable data object Preferences : Screen

    /** What others get to know about you, from [AccountSettings]. */
    @Serializable data object Privacy : Screen

    /** What notifies you, from [AccountSettings]. */
    @Serializable data object NotificationSettings : Screen

    /** The channels that notify in another way than the rest, from [NotificationSettings]. */
    @Serializable data object ChannelNotifications : Screen

    /** The topics you follow, muted or unmuted, from [AccountSettings]. */
    @Serializable data object ConfiguredTopics : Screen

    @Serializable data object MutedPeople : Screen

    @Serializable data object AlertWords : Screen

    /** Settings kept only on this phone. It opens at the row of [at], or at its top. */
    @Serializable data class AppSettings(val at: AppSetting? = null) : Screen

    @Serializable data object About : Screen

    /** The licenses of the parts of the app that others made, from About. */
    @Serializable data object Licenses : Screen

    /** The full texts of one of them, by its name in licenses/index.txt. */
    @Serializable data class LicenseText(val name: String) : Screen

    @Serializable data object CustomizeTabs : Screen

    /** What the menu of a message shows first. */
    @Serializable data object MessageMenuSettings : Screen

    @Serializable data object GoingOnSettings : Screen

    /** What can be written in a message, and what comes out. */
    @Serializable data object FormattingHelp : Screen

    /** Tools for looking into the app itself, from Settings. */
    @Serializable data object Debug : Screen

    /** What the app stores on the phone, from Debug. */
    @Serializable data object Storage : Screen

    /** What memory it uses, from Debug. */
    @Serializable data object Memory : Screen

    /** What's in one part of [Storage]. */
    @Serializable data class StorageDetails(val part: StoragePart) : Screen

    /** What happened to the connection, from Debug. */
    @Serializable data object ConnectionLog : Screen

    /** Whether pushes can come, a test, and what became of the last ones, from Debug. */
    @Serializable data object PushLog : Screen

    /** How long the last starts took, from Debug. */
    @Serializable data object StartTimes : Screen

    /** Saved crash reports, from Debug. */
    @Serializable data object CrashReports : Screen

    /** One of them, by its file name. */
    @Serializable data class CrashReport(val name: String) : Screen
}

/**
 * An image or video for the media viewer: its original's [url] as the message has it, who sent it, the
 * key of the picture in the message the viewer grows out of and shrinks into, the message, and
 * the picture to show ([source]) when it isn't the original, as the web app's lightbox shows.
 */
@Serializable data class ViewerMedia(
    val url: String,
    val title: String,
    val sender: String? = null,
    val spotKey: String? = null,
    val messageId: Long? = null,
    val source: String? = null,
    /**
     * The server's small picture of it, as the feed shows it, to show until [source] or [url] is loaded. For a video file, which has
     * none, the video as the feed reads its first frame.
     */
    val thumbnail: String? = null,
    /** When the message was sent, in seconds since 1970. */
    val sentAt: Long? = null,
    val kind: MediaKind = MediaKind.IMAGE,
    /** For YouTube's larger pictures of a video ([dev.ondt.zulix.core.content.Image.youTubeId]). */
    val youTubeId: String? = null,
    /** Its width over its height, where the message says so. */
    val aspect: Float? = null,
)

fun Conversation.toScreen(isFromList: Boolean = false) = Screen.Feed(Narrow.InConversation(this), isFromList = isFromList)

/** The conversation on screen, if it's one. */
internal val LocalHere = staticCompositionLocalOf<() -> Conversation?> { { null } }

/** To one message in its conversation. */
fun Conversation.toMessage(id: Long, place: MessagePlace? = null) = toScreen().copy(messageId = id, place = place, pulses = true)

/** A view that isn't a tab opens as its own screen: a feed, or the same list the tab shows. */
fun HomeView.toScreen(): Screen = when {
    narrow != null -> Screen.Feed(narrow)
    this == HomeView.DRAFTS -> Screen.Drafts()
    this == HomeView.SCHEDULED -> Screen.Scheduled
    this == HomeView.REMINDERS -> Screen.Reminders
    this == HomeView.SEARCH -> Screen.Search()
    else -> Screen.HomeList(this)
}

/** How people are invited to the organization. */
enum class InviteWay { EMAIL, LINK }
