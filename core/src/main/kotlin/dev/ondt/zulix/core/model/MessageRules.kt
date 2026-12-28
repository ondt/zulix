package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration

/**
 * Who a permission is given to (https://zulip.com/api/group-setting-values): the members of
 * [groupIds], and [userIds] by themselves. A setting that names one group has only that group,
 * and one made of picked people and groups, which the server calls anonymous, may have both.
 */
@Serializable
data class GroupSetting(val groupIds: Set<Int> = emptySet(), val userIds: Set<Int> = emptySet()) {
    /** Without someone whose account was deactivated, as the server lists only active people. */
    internal fun without(userId: Int) = if (userId in userIds) copy(userIds = userIds - userId) else this

    /** As the server takes it. */
    fun toJson(): JsonElement = groupIds.singleOrNull()?.takeIf { userIds.isEmpty() }?.let(::JsonPrimitive) ?: buildJsonObject {
        put("direct_subgroups", JsonArray(groupIds.map(::JsonPrimitive)))
        put("direct_members", JsonArray(userIds.map(::JsonPrimitive)))
    }

    companion object {
        val NOBODY = GroupSetting()

        /** From register or an event. Anything unreadable, or missing, gives the permission to nobody. */
        fun of(value: JsonElement?): GroupSetting = when (value) {
            is JsonPrimitive -> value.intOrNull?.let { GroupSetting(setOf(it)) } ?: NOBODY
            is JsonObject -> GroupSetting(value["direct_subgroups"].ids(), value["direct_members"].ids())
            else -> NOBODY
        }

        private fun JsonElement?.ids(): Set<Int> =
            (this as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.intOrNull }
    }
}

/** The server refuses it if the setting isn't the [old] one anymore. */
class SettingChange(val old: GroupSetting, val new: GroupSetting) {
    fun toJson(): JsonElement = buildJsonObject {
        put("new", new.toJson())
        put("old", old.toJson())
    }
}

/** Whether messages may go to the general chat, which is the topic with an empty name. */
enum class TopicsPolicy(val apiValue: String) {
    /** Only for a channel: as the organization has it. */
    INHERIT("inherit"),
    ALLOW_EMPTY("allow_empty_topic"),
    DISABLE_EMPTY("disable_empty_topic"),

    /** Only for a channel: it has no topics, just the general chat. */
    ONLY_EMPTY("empty_topic_only"),
    ;

    companion object {
        fun of(apiValue: String?): TopicsPolicy? = entries.find { it.apiValue == apiValue }
    }
}

/** What the organization lets you see of a message's history. */
enum class EditHistoryVisibility(val apiValue: String) {
    ALL("all"),
    MOVES("moves"),
    NONE("none"),
    ;

    companion object {
        fun of(apiValue: String?): EditHistoryVisibility? = entries.find { it.apiValue == apiValue }
    }
}

/** A reason to report a message for: [name] is in your language. */
@Serializable
data class ReportType(val key: String, val name: String) {
    companion object {
        /** The one that needs an explanation. */
        const val OTHER = "other"

        /** The longest explanation the server takes, in Unicode code points. */
        const val MAX_DESCRIPTION_LENGTH = 1000
    }
}

/**
 * The organization's settings for what may be done to messages. A limit of null is no limit.
 * What they mean for one message is in MessagePermissions.kt.
 */
@Serializable
data class MessageRules(
    val allowEditing: Boolean = false,
    val editLimit: Duration? = null,
    val deleteLimit: Duration? = null,
    val moveWithinChannelLimit: Duration? = null,
    val moveBetweenChannelsLimit: Duration? = null,
    val canDeleteOwn: GroupSetting = GroupSetting.NOBODY,
    val canDeleteAny: GroupSetting = GroupSetting.NOBODY,
    val canMoveBetweenTopics: GroupSetting = GroupSetting.NOBODY,
    val canMoveBetweenChannels: GroupSetting = GroupSetting.NOBODY,
    /** Who may subscribe others to any channel they can read. */
    val canAddSubscribers: GroupSetting = GroupSetting.NOBODY,
    /** Who may change any user group, and who's in it. */
    val canManageAllGroups: GroupSetting = GroupSetting.NOBODY,
    /** Who may mention everyone where that's many people. */
    val canMentionMany: GroupSetting = GroupSetting.NOBODY,
    /** Who may mark topics as resolved, and take that back. */
    val canResolveTopics: GroupSetting = GroupSetting.NOBODY,
    /** Who may have the server summarize a topic, or null if it can't. */
    val canSummarize: GroupSetting? = null,
    /** A direct message needs someone of these in the conversation. Null, on servers without the setting, is no limit. */
    val directMessagePermission: GroupSetting? = null,
    /** Who may start direct message conversations. Null is no limit here too. */
    val directMessageInitiators: GroupSetting? = null,
    val editHistory: EditHistoryVisibility = EditHistoryVisibility.NONE,
    val hasReadReceipts: Boolean = false,
    /** Where reports go, or [NO_CHANNEL] when messages can't be reported. */
    val moderationRequestChannelId: Int = NO_CHANNEL,
    val topicsPolicy: TopicsPolicy = TopicsPolicy.ALLOW_EMPTY,
    /** As of register: it's the server's, not the organization's. */
    val reportTypes: List<ReportType> = emptyList(),
    /** In Unicode code points, as of register. */
    val maxReminderNoteLength: Int = 0,
) {
    internal fun without(userId: Int) = copy(
        canDeleteOwn = canDeleteOwn.without(userId),
        canDeleteAny = canDeleteAny.without(userId),
        canMoveBetweenTopics = canMoveBetweenTopics.without(userId),
        canMoveBetweenChannels = canMoveBetweenChannels.without(userId),
        canAddSubscribers = canAddSubscribers.without(userId),
        canManageAllGroups = canManageAllGroups.without(userId),
        canMentionMany = canMentionMany.without(userId),
        canSummarize = canSummarize?.without(userId),
        canResolveTopics = canResolveTopics.without(userId),
        directMessagePermission = directMessagePermission?.without(userId),
        directMessageInitiators = directMessageInitiators?.without(userId),
    )

    companion object {
        const val NO_CHANNEL = -1
    }
}

/** A channel's own permissions, which add to the organization's [MessageRules]. */
@Serializable
data class ChannelRules(
    val canAdminister: GroupSetting = GroupSetting.NOBODY,
    val canMoveWithin: GroupSetting = GroupSetting.NOBODY,
    val canMoveOut: GroupSetting = GroupSetting.NOBODY,
    val canDeleteOwn: GroupSetting = GroupSetting.NOBODY,
    val canDeleteAny: GroupSetting = GroupSetting.NOBODY,
    val canCreateTopic: GroupSetting = GroupSetting.NOBODY,
    val canSend: GroupSetting = GroupSetting.NOBODY,
    val canSubscribe: GroupSetting = GroupSetting.NOBODY,
    val canAddSubscribers: GroupSetting = GroupSetting.NOBODY,
    val canResolveTopics: GroupSetting = GroupSetting.NOBODY,
    val canRemoveSubscribers: GroupSetting = GroupSetting.NOBODY,
) {
    internal fun without(userId: Int) = ChannelRules(
        canAdminister = canAdminister.without(userId),
        canMoveWithin = canMoveWithin.without(userId),
        canMoveOut = canMoveOut.without(userId),
        canDeleteOwn = canDeleteOwn.without(userId),
        canDeleteAny = canDeleteAny.without(userId),
        canCreateTopic = canCreateTopic.without(userId),
        canSend = canSend.without(userId),
        canSubscribe = canSubscribe.without(userId),
        canAddSubscribers = canAddSubscribers.without(userId),
        canResolveTopics = canResolveTopics.without(userId),
        canRemoveSubscribers = canRemoveSubscribers.without(userId),
    )
}
