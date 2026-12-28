package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.PushDeviceStatus
import dev.ondt.zulix.core.content.CodePlayground
import dev.ondt.zulix.core.content.Linkifier
import dev.ondt.zulix.core.model.AccountRules
import dev.ondt.zulix.core.model.BotRules
import dev.ondt.zulix.core.model.CallSettings
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.model.GifSettings
import dev.ondt.zulix.core.model.GroupsRules
import dev.ondt.zulix.core.model.InviteRules
import dev.ondt.zulix.core.model.MessageRules
import dev.ondt.zulix.core.model.NewChannelRules
import dev.ondt.zulix.core.model.ProfileField
import dev.ondt.zulix.core.model.Reminder
import dev.ondt.zulix.core.model.ScheduledMessage
import dev.ondt.zulix.core.model.Snippet
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserGroup
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.model.UserStatus
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.toPersistentHashMap
import kotlinx.collections.immutable.toPersistentHashSet
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.zip.CRC32
import kotlin.time.Duration

/**
 * Where a session keeps what the next start shows until the server answers. Every call blocks,
 * and may throw. What's written belongs to one account and never holds its login.
 */
interface SavedParts {
    enum class Part {
        /** The account's state, see [SavedRealm]. */
        STATE,

        /** What you changed that the server may not know of yet, see [SavedChanges]. */
        CHANGES,

        /** The names of the standard emoji, see [SavedEmoji]. */
        EMOJI,
    }

    /** What was last written, or null if there's nothing. */
    fun read(part: Part): ByteArray?

    /** Replaces [part] in one step, so that a killed app leaves the old one or the new one. Null deletes it. */
    fun write(part: Part, bytes: ByteArray?)
}

/** The server's list of standard emoji: each one's code, and its names. [url] has a checksum of it, so it's the same as long as that is. */
@Serializable
internal class SavedEmoji(val url: String, val names: Map<String, List<String>>)

/** Which moment a saved state is of. */
@Serializable
internal data class SavedPoint(
    /** The event queue whose events it includes, and the last of them. */
    val queueId: String,
    val eventId: Long,
    /** The build of the app that applied them, as another one may understand events differently. */
    val build: String,
    /** When the server last gave the whole state, by the phone's clock, in milliseconds. */
    val downloadedAt: Long,
    /** Something came since that no event tells in full, so the whole state is to be downloaded again soon. */
    val needsRefresh: Boolean = false,
)

/**
 * A [RealmState] as it's saved. It has what register said and events changed since, so nothing of
 * the login, and nothing that's only true for a moment: who is around or typing isn't in it, nor
 * what you changed that the server hasn't confirmed ([SavedChanges]).
 *
 * It's never migrated. One written by a version with other fields, or damaged, reads as null,
 * and that start asks the server first, as a first login does.
 */
@Serializable
internal class SavedRealm(
    private val point: SavedPoint?,
    private val selfUserId: Int,
    private val realmIconUrl: String?,
    private val featureLevel: Int,
    private val emptyTopicName: String,
    private val mandatoryTopics: Boolean,
    private val maxMessageLength: Int,
    private val maxTopicLength: Int,
    private val users: List<User>,
    private val channels: List<Channel>,
    private val otherChannels: List<Channel>,
    private val folders: List<ChannelFolder>,
    private val topicVisibility: List<SavedVisibility>,
    private val mutedUserIds: Set<Int>,
    private val mutedAt: Map<Int, Long>,
    private val unreads: List<SavedUnread>,
    private val unreadMentions: List<Long>,
    private val oldUnreadsMissing: Boolean,
    private val starred: List<Long>,
    private val recentDirect: List<SavedDirect>,
    private val settings: UserSettings,
    private val customEmoji: Map<String, CustomEmoji>,
    private val emojiDataUrl: String,
    private val isPresenceOff: Boolean,
    private val presenceInterval: Duration,
    private val presenceOfflineAfter: Duration,
    private val userGroups: List<UserGroup>,
    private val mediaPreviewSize: Int,
    private val guestIndicator: Boolean,
    private val alertWords: List<String>,
    private val userStatus: Map<Int, UserStatus>,
    private val codePlaygrounds: List<CodePlayground>,
    private val messageRules: MessageRules,
    private val reminders: List<Reminder>,
    private val scheduledMessages: List<ScheduledMessage>,
    private val snippets: List<Snippet>,
    private val profileFields: List<ProfileField>,
    private val accountUrls: Map<String, String>,
    private val stopWords: Set<String>,
    private val defaultCodeLanguage: String,
    private val maxUploadSize: Int,
    private val linkifiers: List<Linkifier>,
    private val guestWarning: Boolean,
    private val onboardingSteps: Set<String>,
    private val gifs: GifSettings,
    private val calls: CallSettings,
    private val realmName: String,
    private val typingTimes: TypingTimes,
    private val accountRules: AccountRules,
    private val botRules: BotRules,
    private val newChannelRules: NewChannelRules,
    private val inviteRules: InviteRules,
    private val groupsRules: GroupsRules,
    private val avatarSource: String,
    private val server: ServerVersion,
    private val devices: Map<Int, PushDeviceStatus>?,
) {
    @Serializable
    class SavedVisibility(val channelId: Int, val topic: String, val visibility: TopicVisibility)

    /** The unread messages of a topic, or, without a channel, of the direct conversation with [users]. */
    @Serializable
    class SavedUnread(val channelId: Int? = null, val topic: String = "", val users: List<Int> = emptyList(), val ids: List<Long>)

    @Serializable
    class SavedDirect(val users: List<Int>, val newest: Long)

    private fun toState(): RealmState {
        val unread = HashMap<Conversation, PersistentSet<Long>>()
        for (saved in unreads) {
            val conversation = saved.channelId?.let { Conversation.Topic(it, saved.topic) }
                ?: Conversation.Direct.of(saved.users, selfUserId)
            unread[conversation] = saved.ids.toPersistentHashSet()
        }
        return RealmState(
            selfUserId = selfUserId,
            realmIconUrl = realmIconUrl,
            featureLevel = featureLevel,
            emptyTopicName = emptyTopicName,
            mandatoryTopics = mandatoryTopics,
            maxMessageLength = maxMessageLength,
            maxTopicLength = maxTopicLength,
            users = users.associateBy { it.id }.toPersistentHashMap(),
            channels = channels.associateBy { it.id }.toPersistentHashMap(),
            folders = folders.associateBy { it.id }.toPersistentHashMap(),
            topicVisibility = topicVisibility.associate { Conversation.Topic(it.channelId, it.topic) to it.visibility }
                .toPersistentHashMap(),
            mutedUserIds = mutedUserIds,
            mutedAt = mutedAt,
            unreads = Unreads.of(unread, unreadMentions),
            oldUnreadsMissing = oldUnreadsMissing,
            starred = starred.toPersistentHashSet(),
            recentDirect = recentDirect.associate { Conversation.Direct.of(it.users, selfUserId) to it.newest }.toPersistentHashMap(),
            settings = settings,
            customEmoji = customEmoji,
            emojiDataUrl = emojiDataUrl,
            isPresenceOff = isPresenceOff,
            presenceInterval = presenceInterval,
            presenceOfflineAfter = presenceOfflineAfter,
            mediaPreviewSize = mediaPreviewSize,
            otherChannels = otherChannels.associateBy { it.id }.toPersistentHashMap(),
            guestIndicator = guestIndicator,
            alertWords = alertWords,
            userStatus = userStatus.toPersistentHashMap(),
            codePlaygrounds = codePlaygrounds,
            messageRules = messageRules,
            reminders = reminders.associateBy { it.id }.toPersistentHashMap(),
            scheduledMessages = scheduledMessages.associateBy { it.id }.toPersistentHashMap(),
            snippets = snippets.associateBy { it.id }.toPersistentHashMap(),
            profileFields = profileFields,
            accountUrls = accountUrls,
            stopWords = stopWords,
            defaultCodeLanguage = defaultCodeLanguage,
            maxUploadSize = maxUploadSize,
            linkifiers = linkifiers,
            guestWarning = guestWarning,
            onboardingSteps = onboardingSteps,
            gifs = gifs,
            calls = calls,
            realmName = realmName,
            typingTimes = typingTimes,
            accountRules = accountRules,
            botRules = botRules,
            newChannelRules = newChannelRules,
            inviteRules = inviteRules,
            groupsRules = groupsRules,
            avatarSource = avatarSource,
            server = server,
            devices = devices,
        ).withUserGroups(userGroups.associateBy { it.id }.toPersistentHashMap())
    }

    companion object {
        /** Raise it when what a field means changes, or its default does: [shape] notices the rest. */
        private const val FORMAT = 1

        /** Strict, unlike the server's answers: anything unexpected means it isn't ours to read. */
        private val json = Json

        /** The names and types of everything saved, so that a version with other fields doesn't read it. */
        private val shape: String by lazy { checksum(describe(serializer().descriptor, HashSet()).encodeToByteArray()) }

        @OptIn(ExperimentalSerializationApi::class)
        private fun describe(descriptor: SerialDescriptor, seen: MutableSet<String>): String = buildString {
            // Not its kind, whose name is that of a class, which R8 may change with every build.
            append(descriptor.serialName)
            // Lists and maps share their names, whatever is in them.
            val isNamed = !descriptor.serialName.startsWith("kotlin.collections.")
            if (isNamed && !seen.add(descriptor.serialName)) return@buildString
            append('(')
            descriptor.elementNames.zip(descriptor.elementDescriptors).forEachIndexed { index, (name, element) ->
                append(name).append(if (descriptor.isElementOptional(index)) "=" else ":").append(describe(element, seen)).append(',')
            }
            append(')')
        }

        private fun checksum(bytes: ByteArray): String = CRC32().apply { update(bytes) }.value.toString(16)

        /** One line that says what follows, with its checksum, then the state. */
        fun encode(state: RealmState, point: SavedPoint): ByteArray {
            val body = json.encodeToString(serializer(), of(state, point)).encodeToByteArray()
            return "zulix $FORMAT $shape ${checksum(body)}\n".encodeToByteArray() + body
        }

        /** Null if it was written by a version with another format, or is damaged. */
        fun decode(bytes: ByteArray): Pair<RealmState, SavedPoint>? {
            val end = bytes.indexOf('\n'.code.toByte())
            if (end < 0) return null
            val body = bytes.copyOfRange(end + 1, bytes.size)
            if (bytes.decodeToString(0, end) != "zulix $FORMAT $shape ${checksum(body)}") return null
            return try {
                val saved = json.decodeFromString(serializer(), body.decodeToString())
                saved.point?.let { saved.toState() to it }
            } catch (_: IllegalArgumentException) { // SerializationException is one
                null
            }
        }

        /**
         * How many things differ between two states of an account at the same point, by the names of the fields they're in,
         * and nothing of what they say. Only the order of lists the server keeps in one counts, and not what no event tells.
         */
        fun differences(one: RealmState, other: RealmState): Map<String, Int> {
            val before = json.encodeToJsonElement(serializer(), of(one.comparable(), null)).jsonObject
            val after = json.encodeToJsonElement(serializer(), of(other.comparable(), null)).jsonObject
            return (before.keys + after.keys).associateWith { name ->
                val isOrdered = name in ORDERED
                differences(before[name].inOneOrder(isOrdered), after[name].inOneOrder(isOrdered))
            }.filterValues { it > 0 }
        }

        /**
         * With topics in lower case, as it doesn't matter to the server, and without what you chose for those of channels you
         * can't see, as nothing tells when one of them is archived. Neither does any event tell when someone turns their presence off,
         * which nothing here reads from their status.
         */
        private fun RealmState.comparable() = copy(
            userStatus = userStatus.mapValues { it.value.copy(away = false) }.filterValues { !it.isEmpty }.toPersistentHashMap(),
            topicVisibility = topicVisibility.entries.filter { channel(it.key.channelId) != null }
                .associate { (topic, visibility) -> Conversation.Topic(topic.channelId, topic.topic.lowercase()) to visibility }
                .toPersistentHashMap(),
            unreads = Unreads.of(
                unreads.byConversation.entries.associateTo(HashMap()) { (conversation, ids) ->
                    when (conversation) {
                        is Conversation.Topic -> Conversation.Topic(conversation.channelId, conversation.topic.lowercase())
                        is Conversation.Direct -> conversation
                    } to ids
                },
                unreads.mentions,
            ),
        )

        private val ORDERED = setOf("codePlaygrounds", "profileFields", "linkifiers")

        /** Without the averages of a channel's messages, which change by themselves, and what only events tell. */
        private fun JsonElement?.inOneOrder(isOrdered: Boolean): JsonElement? = when (this) {
            is JsonArray -> map { it.inOneOrder(isOrdered = false)!! }.let { if (isOrdered) it else it.sortedBy(JsonElement::toString) }
                .let(::JsonArray)

            is JsonObject -> JsonObject(
                filterKeys { it != "weeklyTraffic" && it != "isNewlySubscribed" }.mapValues { it.value.inOneOrder(isOrdered = false)!! },
            )

            else -> this
        }

        private fun differences(one: JsonElement?, other: JsonElement?): Int = when {
            one == other -> 0

            one is JsonArray && other is JsonArray -> {
                val before = one.toSet()
                val after = other.toSet()
                maxOf(before.count { it !in after }, after.count { it !in before }, 1)
            }

            one is JsonObject && other is JsonObject -> (one.keys + other.keys).count { one[it] != other[it] }

            else -> 1
        }

        private fun of(state: RealmState, point: SavedPoint?) = with(state) {
            SavedRealm(
                point = point,
                selfUserId = selfUserId,
                realmIconUrl = realmIconUrl,
                featureLevel = featureLevel,
                emptyTopicName = emptyTopicName,
                mandatoryTopics = mandatoryTopics,
                maxMessageLength = maxMessageLength,
                maxTopicLength = maxTopicLength,
                users = users.values.toList(),
                channels = channels.values.toList(),
                otherChannels = otherChannels.values.toList(),
                folders = folders.values.toList(),
                topicVisibility = topicVisibility.map { (topic, visibility) -> SavedVisibility(topic.channelId, topic.topic, visibility) },
                mutedUserIds = mutedUserIds,
                mutedAt = mutedAt,
                unreads = unreads.byConversation.map { (conversation, ids) ->
                    when (conversation) {
                        is Conversation.Topic -> SavedUnread(conversation.channelId, conversation.topic, ids = ids.toList())
                        is Conversation.Direct -> SavedUnread(users = conversation.otherUserIds, ids = ids.toList())
                    }
                },
                unreadMentions = unreads.mentions.toList(),
                oldUnreadsMissing = oldUnreadsMissing,
                starred = starred.toList(),
                recentDirect = recentDirect.map { (conversation, newest) -> SavedDirect(conversation.otherUserIds, newest) },
                settings = settings,
                customEmoji = customEmoji,
                emojiDataUrl = emojiDataUrl,
                isPresenceOff = isPresenceOff,
                presenceInterval = presenceInterval,
                presenceOfflineAfter = presenceOfflineAfter,
                userGroups = userGroups.values.toList(),
                mediaPreviewSize = mediaPreviewSize,
                guestIndicator = guestIndicator,
                alertWords = alertWords,
                userStatus = userStatus.toMap(),
                codePlaygrounds = codePlaygrounds,
                messageRules = messageRules,
                reminders = reminders.values.toList(),
                scheduledMessages = scheduledMessages.values.toList(),
                snippets = snippets.values.toList(),
                profileFields = profileFields,
                accountUrls = accountUrls,
                stopWords = stopWords,
                defaultCodeLanguage = defaultCodeLanguage,
                maxUploadSize = maxUploadSize,
                linkifiers = linkifiers,
                guestWarning = guestWarning,
                onboardingSteps = onboardingSteps,
                gifs = gifs,
                calls = calls,
                realmName = realmName,
                typingTimes = typingTimes,
                accountRules = accountRules,
                botRules = botRules,
                newChannelRules = newChannelRules,
                inviteRules = inviteRules,
                groupsRules = groupsRules,
                avatarSource = avatarSource,
                server = server,
                devices = devices,
            )
        }
    }
}

/**
 * Whether anything changed since [saved] besides what messages change: unread and starred messages
 * and the newest of each direct conversation. Those change all the time, and the message store
 * has them too, so on their own they aren't worth writing the whole state for.
 */
internal fun RealmState.isWorthSaving(saved: RealmState?): Boolean {
    if (saved == null) return true
    if (this === saved) return false
    // Compared by identity, as going over thousands of people after each message adds up.
    val isSame = users === saved.users && channels === saved.channels && otherChannels === saved.otherChannels &&
        topicVisibility === saved.topicVisibility && userGroups === saved.userGroups && userStatus === saved.userStatus &&
        customEmoji === saved.customEmoji
    if (!isSame) return true
    return copy(unreads = saved.unreads, recentDirect = saved.recentDirect, starred = saved.starred) != saved
}
