package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.ApiMutedUser
import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelNotification
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.MessageFlag
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.UserStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The one thing a waiting change sets, such as the star of a message. Two changes of the same thing have equal keys. */
@Serializable
internal sealed interface ChangeKey {
    /** A flag of a message, true or false. */
    @Serializable
    @SerialName("flag")
    data class Flag(val messageId: Long, val flag: String) : ChangeKey

    /** Your reaction to a message with an emoji, true or false. */
    @Serializable
    @SerialName("reaction")
    data class Reaction(val messageId: Long, val emoji: Emoji) : ChangeKey

    /** Whether you mute, unmute or follow a topic: [TopicVisibility.apiValue]. */
    @Serializable
    @SerialName("topic")
    data class Topic(val topic: Conversation.Topic) : ChangeKey

    /** Something you set for yourself about a channel you're subscribed to, one of [PROPERTIES] by the API's name for it. */
    @Serializable
    @SerialName("channel")
    data class Channel(val channelId: Int, val property: String) : ChangeKey {
        companion object {
            const val MUTED = "is_muted"
            const val PINNED = "pin_to_top"
            const val COLOR = "color"
            val PROPERTIES = setOf(MUTED, PINNED, COLOR) + ChannelNotification.entries.map { it.property }
        }
    }

    /** Whether you muted someone, true or false. */
    @Serializable
    @SerialName("user")
    data class User(val userId: Int) : ChangeKey

    /** Your status, as [toJson] writes it. */
    @Serializable
    @SerialName("status")
    data object Status : ChangeKey

    /** One of the account's settings, by the API's name for it. */
    @Serializable
    @SerialName("setting")
    data class Setting(val name: String) : ChangeKey
}

/** The message whose flags or reactions it changes, if it's one of those. */
internal val ChangeKey.messageId: Long?
    get() = when (this) {
        is ChangeKey.Flag -> messageId
        is ChangeKey.Reaction -> messageId
        is ChangeKey.Topic, is ChangeKey.Channel, is ChangeKey.User, ChangeKey.Status, is ChangeKey.Setting -> null
    }

/** Whether [value] is of the kind that this has. One that was saved can be anything, as an imported file may have brought it. */
internal fun ChangeKey.canHave(value: JsonElement): Boolean = when (this) {
    is ChangeKey.Topic -> value is JsonPrimitive && value.intOrNull != null
    ChangeKey.Status -> value is JsonObject && value.values.all { it is JsonPrimitive }
    is ChangeKey.Flag, is ChangeKey.Reaction, is ChangeKey.Channel, is ChangeKey.User, is ChangeKey.Setting -> value is JsonPrimitive
}

/** The value of [ChangeKey.Status]: the fields of an event. */
internal fun UserStatus?.toJson(): JsonElement = JsonObject(
    mapOf(
        "status_text" to JsonPrimitive(this?.text.orEmpty()),
        "emoji_name" to JsonPrimitive(this?.emoji?.name.orEmpty()),
        "emoji_code" to JsonPrimitive(this?.emoji?.code.orEmpty()),
        "reaction_type" to JsonPrimitive(this?.emoji?.type.orEmpty()),
    ),
)

/** The other way round. */
internal fun statusOf(value: JsonElement): UserStatus {
    fun field(name: String) = (value as? JsonObject)?.get(name)?.jsonPrimitive?.content
    return UserStatus(field("status_text").orEmpty(), UserStatus.of(field("emoji_name"), field("emoji_code"), field("reaction_type")))
}

/** What it has for one of [ChangeKey.Channel.PROPERTIES]. */
internal fun Channel.valueOf(property: String): JsonPrimitive? = when (property) {
    ChangeKey.Channel.MUTED -> onOrOff(isMuted)

    ChangeKey.Channel.PINNED -> onOrOff(isPinned)

    ChangeKey.Channel.COLOR -> JsonPrimitive(color)

    // Null where nothing is set for the channel alone.
    else -> ChannelNotification.of(property)?.let { kind -> notifications[kind]?.let(::onOrOff) ?: JsonNull }
}

/** The events that say each of these has that value, as the server would send them: flags together, the rest one by one. */
internal fun eventsOf(
    values: Map<ChangeKey, JsonElement>,
    selfUserId: Int,
    /** Where the messages that become unread are, by ID. */
    places: Map<Long, Event.MessageDetail>,
): List<Event> {
    val events = ArrayList<Event>()
    val flags = LinkedHashMap<Pair<String, Boolean>, MutableList<Long>>()
    for ((key, value) in values) {
        when (key) {
            is ChangeKey.Flag -> flags.getOrPut(key.flag to value.isOn, ::ArrayList) += key.messageId

            is ChangeKey.Reaction -> {
                val emoji = key.emoji
                events += Event.Reaction(if (value.isOn) "add" else "remove", key.messageId, emoji.name, emoji.code, emoji.type, selfUserId)
            }

            is ChangeKey.Topic -> events += Event.UserTopic(key.topic.channelId, key.topic.topic, value.int)

            is ChangeKey.Channel -> events += Event.ChannelChanged(key.channelId, key.property, value)

            is ChangeKey.User -> events += Event.UserMuted(key.userId, value.isOn)

            ChangeKey.Status -> statusOf(value).let {
                events += Event.UserStatus(
                    selfUserId,
                    statusText = it.text,
                    emojiName = it.emoji?.name.orEmpty(),
                    emojiCode = it.emoji?.code.orEmpty(),
                    reactionType = it.emoji?.type.orEmpty(),
                )
            }

            is ChangeKey.Setting -> events += Event.UserSettingUpdated(key.name, value)
        }
    }
    for ((change, ids) in flags) {
        val (flag, isOn) = change
        val details = if (flag == MessageFlag.READ && !isOn) ids.mapNotNull { id -> places[id]?.let { id to it } }.toMap() else emptyMap()
        events += Event.UpdateFlags(if (isOn) "add" else "remove", flag, ids, details = details)
    }
    return events
}

/** What this says the server now has, for the changes that may wait for it, which are among [waiting]. */
internal fun Event.saidValues(selfUserId: Int, waiting: Set<ChangeKey>): Map<ChangeKey, JsonElement> = when (this) {
    is Event.UpdateFlags -> JsonPrimitive(op == "add").let { value -> messages.associate { ChangeKey.Flag(it, flag) to value } }

    is Event.Reaction ->
        if (userId == selfUserId) mapOf(ChangeKey.Reaction(messageId, Emoji(type, code, name)) to onOrOff(op == "add")) else emptyMap()

    is Event.UserTopic -> mapOf(ChangeKey.Topic(Conversation.Topic(channelId, topic)) to JsonPrimitive(visibilityPolicy))

    is Event.ChannelChanged ->
        if (property in ChangeKey.Channel.PROPERTIES) mapOf(ChangeKey.Channel(channelId, property) to value) else emptyMap()

    // It has everyone you muted, so it also says who isn't.
    is Event.MutedUsers ->
        waiting.filterIsInstance<ChangeKey.User>().associate { key -> key to onOrOff(users.any { it.id == key.userId }) }

    // With only one part, there's no telling the other.
    is Event.UserStatus -> if (userId == selfUserId && statusText != null && emojiName != null) {
        mapOf(ChangeKey.Status to UserStatus(statusText, UserStatus.of(emojiName, emojiCode, reactionType)).toJson())
    } else {
        emptyMap()
    }

    is Event.UserSettingUpdated -> mapOf(ChangeKey.Setting(property) to value)

    else -> emptyMap()
}

/** [this] without what it says of [keys], or null if nothing is left. */
internal fun Event.without(keys: Set<ChangeKey>): Event? = when (this) {
    is Event.UpdateFlags -> messages.filter { ChangeKey.Flag(it, flag) !in keys }.takeIf { it.isNotEmpty() }?.let { left ->
        copy(messages = left, details = details.filterKeys { ChangeKey.Flag(it, flag) !in keys })
    }

    // The others as it says, and these the other way round, as you left them.
    is Event.MutedUsers -> {
        val changed = keys.mapNotNullTo(LinkedHashSet()) { (it as? ChangeKey.User)?.userId }
        val said = users.mapTo(HashSet()) { it.id }
        copy(users = users.filter { it.id !in changed } + (changed - said).map { ApiMutedUser(it) })
    }

    else -> null
}

internal val ChangeKey.isRead get() = this is ChangeKey.Flag && flag == MessageFlag.READ

internal val JsonElement.isOn get() = this == ON

internal val JsonElement.int get() = jsonPrimitive.int

internal val ON = JsonPrimitive(true)
internal val OFF = JsonPrimitive(false)
internal fun onOrOff(isOn: Boolean) = if (isOn) ON else OFF

/** What you changed, for telling that the server refused it. */
enum class ChangeKind {
    READ,
    STAR,
    COLLAPSE,
    LINK_PREVIEWS,
    REACTION,
    TOPIC_VISIBILITY,
    CHANNEL,
    USER_MUTED,
    STATUS,
    SETTING,
    OTHER,
}

internal val ChangeKey.kind: ChangeKind
    get() = when (this) {
        is ChangeKey.Flag -> when (flag) {
            MessageFlag.READ -> ChangeKind.READ
            MessageFlag.STARRED -> ChangeKind.STAR
            MessageFlag.COLLAPSED -> ChangeKind.COLLAPSE
            MessageFlag.HIDE_LINK_PREVIEWS -> ChangeKind.LINK_PREVIEWS
            else -> ChangeKind.OTHER
        }

        is ChangeKey.Reaction -> ChangeKind.REACTION

        is ChangeKey.Topic -> ChangeKind.TOPIC_VISIBILITY

        is ChangeKey.Channel -> ChangeKind.CHANNEL

        is ChangeKey.User -> ChangeKind.USER_MUTED

        ChangeKey.Status -> ChangeKind.STATUS

        is ChangeKey.Setting -> ChangeKind.SETTING
    }

/** The server refused a change of yours, which was undone. */
class Refusal(val kind: ChangeKind, val error: ZulipException)
