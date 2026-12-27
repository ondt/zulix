package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable

/** Who may create channels, and what may be chosen for a new one. A web-public one also needs [allowsWebPublic]. */
@Serializable
data class NewChannelRules(
    val canCreatePublic: GroupSetting = GroupSetting.NOBODY,
    val canCreatePrivate: GroupSetting = GroupSetting.NOBODY,
    val canCreateWebPublic: GroupSetting = GroupSetting.NOBODY,
    /** The server's own switch. */
    val hasWebPublic: Boolean = false,
    /** The organization's. */
    val allowsSpectators: Boolean = false,
    /** Who may choose a channel's [TopicsPolicy]. */
    val canSetTopicsPolicy: GroupSetting = GroupSetting.NOBODY,
    /** Who may choose who can delete messages in a channel. */
    val canSetDeletePolicy: GroupSetting = GroupSetting.NOBODY,
    /** Where new channels are announced, or null if they aren't. You may not know that channel. */
    val announcementsChannelId: Int? = null,
    /** Whether new members have to wait before they're full ones. */
    val hasWaitingPeriod: Boolean = false,
    /** In Unicode code points, as of register. */
    val maxNameLength: Int = 60,
    /** The same. */
    val maxDescriptionLength: Int = 1024,
) {
    val allowsWebPublic get() = hasWebPublic && allowsSpectators

    internal fun without(userId: Int) = copy(
        canCreatePublic = canCreatePublic.without(userId),
        canCreatePrivate = canCreatePrivate.without(userId),
        canCreateWebPublic = canCreateWebPublic.without(userId),
        canSetTopicsPolicy = canSetTopicsPolicy.without(userId),
        canSetDeletePolicy = canSetDeletePolicy.without(userId),
    )
}

/** Who can see a channel. */
enum class ChannelKind { PUBLIC, PRIVATE, WEB_PUBLIC }

/** The groups that a server makes itself for its roles, by their [groupName]. Each but [NOBODY] includes those after it. */
enum class Role(val groupName: String) {
    EVERYONE("role:everyone"),
    MEMBERS("role:members"),
    FULL_MEMBERS("role:fullmembers"),
    MODERATORS("role:moderators"),
    ADMINISTRATORS("role:administrators"),
    OWNERS("role:owners"),
    NOBODY("role:nobody"),
    ;

    companion object {
        fun of(group: UserGroup?): Role? = entries.find { it.groupName == group?.name }
    }
}

/**
 * What a channel lets some people do, with the [default] of a new channel (streams.py stream_permission_group_settings), which
 * is null for the one that its creator has.
 */
enum class ChannelPermission(
    val apiName: String,
    val default: Role?,
    /** Whether guests may have it. */
    val allowsGuests: Boolean = true,
) {
    START_TOPICS("can_create_topic_group", Role.EVERYONE),
    POST("can_send_message_group", Role.EVERYONE),
    MOVE_WITHIN("can_move_messages_within_channel_group", Role.NOBODY),
    MOVE_OUT("can_move_messages_out_of_channel_group", Role.NOBODY),
    RESOLVE_TOPICS("can_resolve_topics_group", Role.NOBODY),
    DELETE_ANY("can_delete_any_message_group", Role.NOBODY),
    DELETE_OWN("can_delete_own_message_group", Role.NOBODY),
    SUBSCRIBE("can_subscribe_group", Role.NOBODY, allowsGuests = false),
    ADD_SUBSCRIBERS("can_add_subscribers_group", Role.NOBODY, allowsGuests = false),
    REMOVE_SUBSCRIBERS("can_remove_subscribers_group", Role.ADMINISTRATORS),
    ADMINISTER("can_administer_channel_group", null, allowsGuests = false),
}

/** A channel to create. What's null, and any of the [permissions] that isn't there, is left to the server. */
class NewChannel(
    val name: String,
    val description: String,
    val kind: ChannelKind,
    /** Whether later subscribers see what was sent before. Null for a channel that isn't private, where they always do. */
    val hasSharedHistory: Boolean?,
    val subscriberIds: Collection<Int>,
    val isAnnounced: Boolean,
    val folderId: Int?,
    val topicsPolicy: TopicsPolicy?,
    val permissions: Map<ChannelPermission, GroupSetting>,
)
