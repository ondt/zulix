package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** One of the settings the Zulip account keeps for all your devices, by the API's [name] for it (https://zulip.com/api/update-settings). */
class AccountSetting<T : Any> internal constructor(
    val name: String,
    internal val read: (JsonPrimitive) -> T?,
    internal val write: (T) -> JsonPrimitive,
)

/** Those that can be changed in Zulix. What the numbers and names mean is in the web app's settings_config.ts. */
object AccountSettings {
    private val all = HashSet<String>()
    internal val names: Set<String> get() = all

    private fun flag(name: String) = AccountSetting(name, { it.booleanOrNull }, ::JsonPrimitive).also { all += name }
    private fun number(name: String) = AccountSetting(name, { it.intOrNull }, ::JsonPrimitive).also { all += name }
    private fun text(name: String) = AccountSetting(name, { it.contentOrNull }, { JsonPrimitive(it) }).also { all += name }

    // region What notifies you

    /** Messages in channels. */
    val CHANNELS = NotificationSettings(
        push = flag("enable_stream_push_notifications"),
        email = flag("enable_stream_email_notifications"),
        desktop = flag("enable_stream_desktop_notifications"),
        sound = flag("enable_stream_audible_notifications"),
        wildcards = flag("wildcard_mentions_notify"),
    )

    /** Direct messages, mentions and alert words. */
    val DIRECT = NotificationSettings(
        push = flag("enable_offline_push_notifications"),
        email = flag("enable_offline_email_notifications"),
        desktop = flag("enable_desktop_notifications"),
        sound = flag("enable_sounds"),
        wildcards = null,
    )
    val FOLLOWED = NotificationSettings(
        push = flag("enable_followed_topic_push_notifications"),
        email = flag("enable_followed_topic_email_notifications"),
        desktop = flag("enable_followed_topic_desktop_notifications"),
        sound = flag("enable_followed_topic_audible_notifications"),
        wildcards = flag("enable_followed_topic_wildcard_mentions_notify"),
    )
    val PUSHES_WHILE_ONLINE = flag("enable_online_push_notifications")

    /** Which unread messages the number on the icon of the desktop app counts. Android's own number only knows notifications. */
    val BADGE = number("desktop_icon_count_display")

    val FOLLOW_TOPICS = number("automatically_follow_topics_policy")
    val UNMUTE_TOPICS = number("automatically_unmute_topics_in_muted_streams_policy")
    val FOLLOW_WHERE_MENTIONED = flag("automatically_follow_topics_where_mentioned")
    val READ_RESOLVED_NOTICES = text("resolved_topic_notice_auto_read_policy")

    /** In seconds. */
    val EMAIL_DELAY = number("email_notifications_batching_period_seconds")
    val EMAIL_ORGANIZATION_NAME = number("realm_name_in_email_notifications_policy")
    val EMAIL_CONTENT = flag("message_content_in_email_notifications")
    val EMAIL_LOGINS = flag("enable_login_emails")
    val EMAIL_DIGEST = flag("enable_digest_emails")

    // endregion

    /** Such as "Europe/Berlin", or empty. */
    val TIME_ZONE = text("timezone")

    /** Whether to offer the device's time zone where it's another one. */
    val OFFERS_TIME_ZONE = flag("web_suggest_update_timezone")

    // region Preferences

    val COLOR_SCHEME = number("color_scheme")
    val TWENTY_FOUR_HOURS = flag("twenty_four_hour_time")
    val EMOJISET = text("emojiset")
    val CONVERTS_EMOTICONS = flag("translate_emoticons")
    val REACTION_NAMES = flag("display_emoji_reaction_users")
    val HIDES_AI = flag("hide_ai_features")
    val ANIMATES_IMAGES = text("web_animate_image_previews")

    /** Whether you see that others are typing. */
    val SHOWS_TYPING = flag("receives_typing_notifications")
    val HOME_VIEW = text("web_home_view")

    /** Only read, for "Same as desktop": Zulix keeps its own on the phone. */
    val ENTER_SENDS = flag("enter_sends")
    val GOES_TO_SENT = flag("web_navigate_to_sent_message")

    /** What a click on a channel opens in the web and desktop apps. */
    val CHANNEL_VIEW = number("web_channel_default_view")
    val INBOX_FOLDERS = flag("web_inbox_show_channel_folders")
    val CHANNELS_FOLDERS = flag("web_left_sidebar_show_channel_folders")
    val HIDES_INACTIVE = number("demote_inactive_streams")

    /** For which channels there's a number of unread messages, not only a dot. */
    val CHANNEL_COUNTS = number("web_stream_unreads_count_display_policy")
    const val COUNTS_FOR_NO_CHANNEL = 3

    /** Whether views have the number of all their unread messages. */
    val VIEW_COUNTS = flag("web_left_sidebar_unreads_count_summary")
    val STARRED_COUNT = flag("starred_message_counts")

    // endregion

    // region Privacy

    val SENDS_TYPING_IN_DIRECT = flag("send_private_typing_notifications")
    val SENDS_TYPING_IN_CHANNELS = flag("send_stream_typing_notifications")
    val SENDS_READ_RECEIPTS = flag("send_read_receipts")
    val EMAIL_VISIBILITY = number("email_address_visibility")
    val ALLOWS_EXPORT = flag("allow_private_data_export")

    // endregion
}

/** What the account does about one kind of message: a row of the web app's table of notification triggers. */
class NotificationSettings internal constructor(
    val push: AccountSetting<Boolean>,
    val email: AccountSetting<Boolean>,
    /** A notification of the web and desktop apps. */
    val desktop: AccountSetting<Boolean>,
    /** Its sound. */
    val sound: AccountSetting<Boolean>,
    /** Whether mentions of everyone, such as @all, count as mentions of you. */
    val wildcards: AccountSetting<Boolean>?,
) {
    fun all(): List<AccountSetting<Boolean>> = listOfNotNull(push, email, desktop, sound, wildcards)
}

/** Something a channel can have its own setting for, instead of the account's for all channels ([AccountSettings.CHANNELS]). */
enum class ChannelNotification(
    /** The API's name for it. */
    val property: String,
    /** The account's own. */
    val general: AccountSetting<Boolean>,
) {
    PUSH("push_notifications", AccountSettings.CHANNELS.push),
    EMAIL("email_notifications", AccountSettings.CHANNELS.email),
    DESKTOP("desktop_notifications", AccountSettings.CHANNELS.desktop),
    SOUND("audible_notifications", AccountSettings.CHANNELS.sound),
    WILDCARDS("wildcard_mentions_notify", AccountSettings.CHANNELS.wildcards!!),
    ;

    companion object {
        fun of(property: String) = entries.find { it.property == property }
    }
}

/** Whether [channel] notifies in this way: as it's set for it, or else for all channels. Null if the server has no such setting. */
fun UserSettings.notifies(channel: Channel, kind: ChannelNotification): Boolean? = channel.notifications[kind] ?: this[kind.general]

/** Whether [channel] notifies in another way than other channels, as the web app counts it (stream_data.ts). */
fun UserSettings.isException(channel: Channel): Boolean = channel.notifications.any { (kind, isOn) -> isOn != this[kind.general] }

/** What the organization or its server allows people to do with their own account, and what it needs to be told. */
@Serializable
data class AccountRules(
    /** Whether everyone but administrators has to keep the name. The server's own prohibitions are as of register. */
    private val realmFixesNames: Boolean = false,
    private val serverFixesNames: Boolean = false,
    private val realmFixesAvatars: Boolean = false,
    private val serverFixesAvatars: Boolean = false,
    val areEmailsFixed: Boolean = false,
    /** Whether people can log in with a password. */
    val hasPasswords: Boolean = false,
    val minPasswordLength: Int = 0,
    val maxPasswordLength: Int = Int.MAX_VALUE,
    /** How many guesses a new password has to stand, as zxcvbn counts them. */
    val minPasswordGuesses: Long = 0,
    /** How big a new profile picture can be, in MiB. */
    val maxAvatarSize: Int = 5,
    /** Whether the server sends notifications to phones. */
    val hasPushes: Boolean = true,
    val hasDigests: Boolean = false,
    /** Whether emails may say what was written. */
    val allowsEmailContent: Boolean = true,
    /** How much all files of the organization may take, in MiB. Null for no limit. */
    val uploadQuota: Int? = null,
    /** Owners may read everything, whatever people chose. */
    val canOwnersReadAll: Boolean = false,
) {
    val areNamesFixed get() = realmFixesNames || serverFixesNames
    val areAvatarsFixed get() = realmFixesAvatars || serverFixesAvatars

    internal fun with(name: String, value: Boolean): AccountRules = when (name) {
        "name_changes_disabled" -> copy(realmFixesNames = value)
        "avatar_changes_disabled" -> copy(realmFixesAvatars = value)
        "email_changes_disabled" -> copy(areEmailsFixed = value)
        "push_notifications_enabled" -> copy(hasPushes = value)
        "digest_emails_enabled" -> copy(hasDigests = value)
        "message_content_allowed_in_email_notifications" -> copy(allowsEmailContent = value)
        "owner_full_content_access" -> copy(canOwnersReadAll = value)
        else -> this
    }
}
