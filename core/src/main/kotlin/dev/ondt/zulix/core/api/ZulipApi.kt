package dev.ondt.zulix.core.api

import dev.ondt.zulix.core.content.resolveRealmUrl
import dev.ondt.zulix.core.model.BotType
import dev.ondt.zulix.core.model.CallProvider
import dev.ondt.zulix.core.model.ChannelChange
import dev.ondt.zulix.core.model.ChannelKind
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.GroupChange
import dev.ondt.zulix.core.model.Integration
import dev.ondt.zulix.core.model.Invitation
import dev.ondt.zulix.core.model.InviteTerms
import dev.ondt.zulix.core.model.Invitee
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.model.NewChannel
import dev.ondt.zulix.core.model.NewGroup
import dev.ondt.zulix.core.model.RefusedInvitee
import dev.ondt.zulix.core.model.WebhookFormat
import dev.ondt.zulix.core.statistics.ApiChart
import dev.ondt.zulix.core.statistics.ChartName
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.onUpload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.basicAuth
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.http.userAgent
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.exhausted
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** An error the server reported, or an answer that made no sense. Network failures surface as [IOException] instead. */
open class ZulipException(val code: String, override val message: String, val httpStatus: Int, val retryAfter: Duration? = null) :
    Exception(message) {
    /** The login doesn't work, or not any more. */
    val isLoginRefused get() = httpStatus == 401

    // To a request with an API key, the server answers both of these with the code UNAUTHORIZED (decorator.py
    // authenticated_rest_api_view), so only the message tells. It's in English unless a request asks for another language.

    /** An administrator, or you yourself, deactivated your account. */
    val isAccountDeactivated get() = code == "USER_DEACTIVATED" || (isLoginRefused && message == "Account is deactivated")

    /** The whole organization was deactivated. */
    val isOrganizationDeactivated
        get() = code == "REALM_DEACTIVATED" || (isLoginRefused && message == "This organization has been deactivated")

    companion object {
        /** An edit named the text it was made from, and the message has another one by now. */
        const val EXPECTATION_MISMATCH = "EXPECTATION_MISMATCH"
        const val TOPIC_WILDCARD_MENTION_NOT_ALLOWED = "TOPIC_WILDCARD_MENTION_NOT_ALLOWED"
        const val STREAM_WILDCARD_MENTION_NOT_ALLOWED = "STREAM_WILDCARD_MENTION_NOT_ALLOWED"

        /** A new channel's name is taken, maybe by one you don't know of. */
        const val CHANNEL_ALREADY_EXISTS = "CHANNEL_ALREADY_EXISTS"

        /** Zulip isn't connected to your account with the provider of calls, or not any more. */
        const val NO_CALL_ACCOUNT = "INVALID_VIDEO_CALL_PROVIDER_TOKEN"

        /** The organization's Zoom account has nobody with your email address. */
        const val UNKNOWN_ZOOM_USER = "UNKNOWN_ZOOM_USER"
    }
}

/**
 * Whether a request that ended with this surely changed nothing, as the server refused it or was never reached. Otherwise
 * it may have been carried out, and only the answer got lost.
 */
val Throwable.meansNotDone: Boolean
    get() = when (this) {
        is ZulipException -> httpStatus in 400..499
        else -> this is ConnectException || this is NoRouteToHostException || this is UnknownHostException
    }

/**
 * The server answered with success, but not with what was asked for: a field is missing, or it
 * isn't JSON at all, such as a page from a proxy in front of the server. The request may have been
 * carried out. Has no cause on purpose: those quote the answer, which may hold messages or keys.
 */
class UnreadableAnswerException(httpStatus: Int) : ZulipException(CODE, "The server's answer couldn't be read.", httpStatus) {
    companion object {
        const val CODE = "UNREADABLE_ANSWER"
    }
}

/** The answer has more bytes than the app can safely take in, so the rest of it wasn't read. */
class AnswerTooLargeException(httpStatus: Int, limit: Int) :
    ZulipException(CODE, "The server's answer is larger than ${limit / (1024 * 1024)} MB.", httpStatus) {
    companion object {
        const val CODE = "ANSWER_TOO_LARGE"
    }
}

/**
 * You asked to move a whole topic, and some of its messages are too old for you to move. Nothing
 * moved. To move the [allowed] newest of its [total] messages, ask again with
 * [PropagateMode.LATER] for the message [firstMovableId].
 */
class MovePartlyAllowedException(message: String, httpStatus: Int, val firstMovableId: Long, val allowed: Int, val total: Int) :
    ZulipException(CODE, message, httpStatus) {
    companion object {
        const val CODE = "MOVE_MESSAGES_TIME_LIMIT_EXCEEDED"
    }
}

/**
 * Some of the addresses to invite were refused, each with its reason, or all of them for the [message]'s. Whether
 * the others got their invitations is in [isPartlySent]: a wrong address stops them all, one that has an account doesn't.
 */
class InvitationFailedException(
    message: String,
    httpStatus: Int,
    val refused: List<RefusedInvitee>,
    val isPartlySent: Boolean,
    /** The organization pays by the number of people, and has no room for more. */
    val isLicenseLimit: Boolean,
    /** No more emails today. A link still works. */
    val isDailyLimit: Boolean,
) : ZulipException(CODE, message, httpStatus) {
    companion object {
        const val CODE = "INVITATION_FAILED"
    }
}

/**
 * A group can't be deactivated while it's in others, the [supergroupIds], or while it [hasPermissions]: settings of the
 * organization, a channel or a group name it.
 */
class GroupInUseException(message: String, httpStatus: Int, val supergroupIds: Set<Int>, val hasPermissions: Boolean) :
    ZulipException(CODE, message, httpStatus) {
    companion object {
        const val CODE = "CANNOT_DEACTIVATE_GROUP_IN_USE"
    }
}

/** Marking messages unread left those of these channels read, as you aren't subscribed to them. */
class SkippedChannelsException(val channelIds: Set<Int>, message: String = "You aren't subscribed to this channel.") :
    ZulipException("NOT_SUBSCRIBED", message, httpStatus = 200)

/** The topic to change has no messages, or none anymore, as someone else moved or deleted them. */
class EmptyTopicException : ZulipException("EMPTY_TOPIC", "There are no messages in this topic.", httpStatus = 400)

/** Which messages of a topic move together with the one named. */
enum class PropagateMode(val apiValue: String) {
    ONE("change_one"),

    /** It and all later ones. */
    LATER("change_later"),
    ALL("change_all"),
}

val ZulipJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

fun zulipHttpClient(engine: HttpClientEngine, userAgent: String) = HttpClient(engine) {
    followRedirects = false // never carry credentials to another host
    expectSuccess = false
    install(ContentNegotiation) { json(ZulipJson) }
    install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        requestTimeoutMillis = 60_000
        // The longest silence. Without this, OkHttp gives up after 10 seconds whatever the line above says.
        socketTimeoutMillis = 60_000
    }
    install(io.ktor.client.plugins.DefaultRequest) { userAgent(userAgent) }
}

/** A file just uploaded: its address on the server, and its name if the server told. */
@Serializable
data class UploadedFile(val url: String, val filename: String? = null)

data class Credentials(val realmUrl: String, val email: String, val apiKey: String)

/** Which message to fetch messages around. */
sealed interface Anchor {
    /** Where a feed can open. */
    sealed interface Opening : Anchor
    data object Newest : Opening
    data object FirstUnread : Opening
    data class At(val messageId: Long) : Opening
    data object Oldest : Anchor

    /** The first message from [start] on, or the newest if there's none since. */
    data class Since(val start: Instant) : Anchor
}

/** Endpoints that need no account. */
class ZulipPublicApi(private val client: HttpClient) {
    suspend fun serverSettings(baseUrl: String): ServerSettings = client.call(HttpMethod.Get, baseUrl, "server_settings")

    /**
     * Whether the organization was deactivated, and where it moved. No part of the API tells, only the page that the web app
     * shows in place of the login, which leads an active organization back to that.
     */
    suspend fun deactivation(realmUrl: String): Deactivation? {
        val response = client.get("${realmUrl.trimEnd('/')}/accounts/deactivated/")
        return if (response.status == HttpStatusCode.OK) deactivationOn(response.bodyAsText()) else null
    }

    suspend fun fetchApiKey(realmUrl: String, username: String, password: String): FetchApiKeyResult =
        client.call(HttpMethod.Post, realmUrl, "fetch_api_key") {
            form("username" to username, "password" to password)
        }

    /**
     * Whether the server has the page to set up two-factor authentication (zproject/urls.py). No setting in the API tells that,
     * but without a login the page leads to the login page, and is missing where the feature is off.
     */
    suspend fun hasTwoFactorPage(realmUrl: String): Boolean =
        client.get(URLBuilder(realmUrl).appendPathSegments("account", "two_factor", "").build()).status.value in 300..399
}

/**
 * The REST API as one logged-in user. Every call throws [ZulipException] or [IOException], the
 * former also for an answer it can't read ([UnreadableAnswerException]).
 */
class ZulipApi(
    private val client: HttpClient,
    val credentials: Credentials,
    /** What [Progress] updates are spaced by, and what times the steps of a request for the log. */
    val timeSource: TimeSource = TimeSource.Monotonic,
) {

    suspend fun ownUser(): OwnUser = call(HttpMethod.Get, "users/me")

    /**
     * Fetches the account's state and opens an event queue. With [idleQueueTimeout], in seconds,
     * the server keeps the queue that long while nobody asks for its events (feature level 481).
     * [onProgress] hears how far the answer has come: when it starts to arrive, as it does, a
     * few times a second at most, and when it's all here and being read.
     */
    suspend fun register(idleQueueTimeout: Int? = null, onProgress: (Progress) -> Unit = {}): InitialSnapshot =
        client.callWithProgress(HttpMethod.Post, credentials.realmUrl, "register", InitialSnapshot.serializer(), onProgress, timeSource) {
            basicAuth(credentials.email, credentials.apiKey)
            form(
                "event_types" to jsonList(EVENT_TYPES),
                "fetch_event_types" to jsonList(FETCH_TYPES),
                "client_capabilities" to buildJsonObject {
                    put("notification_settings_null", true)
                    put("bulk_message_deletion", true)
                    put("user_avatar_url_field_optional", false)
                    put("stream_typing_notifications", true)
                    put("user_settings_object", true)
                    put("empty_topic_name", true)
                    put("linkifier_url_template", true)
                    // As the web app: old messages still mention deactivated groups.
                    put("include_deactivated_groups", true)
                    // Without it, archiving a channel looks as if the channel and its messages were deleted.
                    put("archived_channels", true)
                }.toString(),
                "include_subscribers" to "false",
                "client_gravatar" to "false",
                "apply_markdown" to "true",
                "idle_queue_timeout" to idleQueueTimeout?.toString(),
            )
        }

    /** The server's API feature level, from the one endpoint that needs no login. */
    suspend fun featureLevel(): Int {
        @Serializable
        class Result(@SerialName("zulip_feature_level") val featureLevel: Int = 0)
        return client.call<Result>(HttpMethod.Get, credentials.realmUrl, "server_settings").featureLevel
    }

    /**
     * With [dontBlock], the server answers at once, waiting up to [answerWithin] for that. Throws [AnswerTooLargeException]
     * for more than [MAX_EVENTS_BYTES]. [onReceived] runs once the whole answer is here, before it's parsed.
     */
    @OptIn(ExperimentalSerializationApi::class) // decodeFromStream
    suspend fun events(
        queueId: String,
        lastEventId: Long,
        dontBlock: Boolean,
        longPoll: Duration,
        answerWithin: Duration = 15.seconds,
        onReceived: suspend () -> Unit = {},
    ): List<JsonObject> {
        @Serializable
        class Result(val events: List<JsonObject>) {
            init {
                events.forEach(Event::id) // without them there's no asking for the ones after
            }
        }
        return client.prepareCall(HttpMethod.Get, credentials.realmUrl, "events") {
            basicAuth(credentials.email, credentials.apiKey)
            parameter("queue_id", queueId)
            parameter("last_event_id", lastEventId)
            parameter("dont_block", dontBlock)
            timeout {
                // The server stays silent until something happens, or for just under a minute.
                val limit = if (dontBlock) answerWithin else longPoll + 15.seconds
                requestTimeoutMillis = limit.inWholeMilliseconds
                socketTimeoutMillis = limit.inWholeMilliseconds
            }
        }.execute { response ->
            if (!response.status.isSuccess()) throw zulipError(response)
            val body = response.readBody(limit = MAX_EVENTS_BYTES)
            onReceived()
            // Straight from the bytes, as a string of it all would take up to twice their memory again.
            response.reading { ZulipJson.decodeFromStream<Result>(body.array.inputStream(0, body.size)) }.events
        }
    }

    suspend fun deleteQueue(queueId: String) {
        call<JsonObject>(HttpMethod.Delete, "events") { form("queue_id" to queueId) }
    }

    /** A null [narrow] means every message, muted ones included. */
    suspend fun messages(
        narrow: Narrow?,
        selfUserId: Int,
        anchor: Anchor,
        before: Int,
        after: Int,
        includeAnchor: Boolean = true,
        /** A "has" operand, such as "image", to look only at the messages of [narrow] that have one. */
        has: String? = null,
        /** The same for those that don't have one. */
        hasNo: String? = null,
        /**
         * Whether to leave out what's in the history of [narrow]'s channel but never reached you, as the server does with any
         * `is:` term but `is:resolved` (narrow.py ok_to_include_history). `-is:dm` holds for every channel message.
         */
        onlyReceived: Boolean = false,
    ): MessagesResult = call(HttpMethod.Get, "messages") {
        val terms = narrow?.toApi(selfUserId).orEmpty() +
            listOfNotNull(has?.let { it to false }, hasNo?.let { it to true }).map { (operand, isNegated) ->
                buildJsonObject {
                    put("operator", "has")
                    put("operand", operand)
                    if (isNegated) put("negated", true)
                }
            } +
            listOfNotNull(
                buildJsonObject {
                    put("operator", "is")
                    put("operand", "dm")
                    put("negated", true)
                }.takeIf { onlyReceived },
            )
        if (terms.isNotEmpty()) parameter("narrow", JsonArray(terms))
        anchor(anchor)
        parameter("include_anchor", includeAnchor)
        parameter("num_before", before)
        parameter("num_after", after)
        parameter("client_gravatar", false)
        parameter("allow_empty_topic_name", true)
    }

    /**
     * Every message you received, muted ones included, for the saved history. Avatars come
     * only when they aren't Gravatar's, which is shorter, because the lists use the
     * sender's current avatar anyway.
     */
    suspend fun history(anchor: Anchor, before: Int, after: Int, includeAnchor: Boolean): MessagesResult =
        call(HttpMethod.Get, "messages") {
            anchor(anchor)
            parameter("include_anchor", includeAnchor)
            parameter("num_before", before)
            parameter("num_after", after)
            parameter("client_gravatar", true)
            parameter("allow_empty_topic_name", true)
        }

    /**
     * Up to 5000 messages by ID. Leaves out those that are gone or that you can't see.
     * Without a [narrow] naming a channel, the server looks only among the messages you
     * received, so it also leaves out those sent to a channel while you weren't in it.
     * With [Narrow.InChannel] it looks at the channel's whole history, where you may read it.
     * Any other [narrow] leaves out those that aren't in it.
     */
    suspend fun messages(ids: Collection<Long>, narrow: Narrow? = null, selfUserId: Int = 0): List<ApiMessage> =
        call<MessagesResult>(HttpMethod.Get, "messages") {
            // The server refuses this together with anchor, num_before and the like, but not with a narrow.
            parameter("message_ids", ids.joinToString(",", "[", "]"))
            narrow?.let { parameter("narrow", it.toApi(selfUserId)) }
            parameter("client_gravatar", false)
            parameter("allow_empty_topic_name", true)
        }.messages

    /** One message, wherever you may read it. If it's gone or you may not, the server refuses. */
    suspend fun message(messageId: Long): ApiMessage {
        @Serializable
        class Result(val message: ApiMessage)
        return call<Result>(HttpMethod.Get, "messages/$messageId") { parameter("allow_empty_topic_name", true) }.message
    }

    /** The Markdown a message was written in, for quoting and editing. */
    suspend fun messageSource(messageId: Long): String = call<SourceResult>(HttpMethod.Get, "messages/$messageId") {
        parameter("apply_markdown", false)
        parameter("allow_empty_topic_name", true)
    }.message.content

    /** The same for several messages, by their ID. Those that are gone, or that you may not read, are left out. */
    suspend fun messageSources(ids: Collection<Long>): Map<Long, String> = ids.chunked(SOURCES_AT_ONCE).flatMap { batch ->
        call<MessagesResult>(HttpMethod.Get, "messages") {
            parameter("message_ids", batch.joinToString(",", "[", "]"))
            parameter("apply_markdown", false)
            parameter("client_gravatar", false)
            parameter("allow_empty_topic_name", true)
        }.messages
    }.associate { it.id to it.content }

    @Serializable
    private class SourceResult(val message: Source)

    @Serializable
    private class Source(val content: String)

    /** The HTML a message written as [content] would have. Nothing is sent to anyone. */
    suspend fun render(content: String): String {
        @Serializable
        class Result(val rendered: String)
        return call<Result>(HttpMethod.Post, "messages/render") { form("content" to content) }.rendered
    }

    /** What the server's language model makes of the last messages in [topic], in HTML like a message's. */
    suspend fun summary(topic: Conversation.Topic, selfUserId: Int): String {
        @Serializable
        class Result(val summary: String)
        return call<Result>(HttpMethod.Get, "messages/summary") {
            parameter("narrow", Narrow.InConversation(topic).toApi(selfUserId))
            timeout { requestTimeoutMillis = 3.minutes.inWholeMilliseconds }
        }.summary
    }

    suspend fun sendMessage(
        to: Conversation,
        content: String,
        selfUserId: Int,
        queueId: String? = null,
        localId: String? = null,
    ): SendMessageResult = call(HttpMethod.Post, "messages") {
        form(
            *recipient(to, selfUserId),
            "content" to content,
            "queue_id" to queueId,
            "local_id" to localId,
            "read_by_sender" to "true",
        )
    }

    /** Has the server send a message at [at], which must be in the future. Returns the scheduled message's ID. */
    suspend fun scheduleMessage(to: Conversation, content: String, at: Instant, selfUserId: Int): Int {
        @Serializable
        class Result(@SerialName("scheduled_message_id") val id: Int)
        return call<Result>(HttpMethod.Post, "scheduled_messages") {
            form(
                *recipient(to, selfUserId),
                "content" to content,
                "scheduled_delivery_timestamp" to "${at.epochSecond}",
                // As with those sent now, but for a note to yourself, which is to be noticed when it comes.
                "read_by_sender" to "${to != Conversation.Direct.of(emptyList(), selfUserId)}",
            )
        }.id
    }

    suspend fun deleteScheduledMessage(id: Int) {
        call<JsonObject>(HttpMethod.Delete, "scheduled_messages/$id")
    }

    /** Saves text to write again. The session has all of it in [dev.ondt.zulix.core.session.RealmState.snippets]. */
    suspend fun createSnippet(title: String, content: String) {
        call<JsonObject>(HttpMethod.Post, "saved_snippets") { form("title" to title, "content" to content) }
    }

    suspend fun editSnippet(id: Int, title: String, content: String) {
        call<JsonObject>(HttpMethod.Patch, "saved_snippets/$id") { form("title" to title, "content" to content) }
    }

    suspend fun deleteSnippet(id: Int) {
        call<JsonObject>(HttpMethod.Delete, "saved_snippets/$id")
    }

    private fun recipient(to: Conversation, selfUserId: Int): Array<Pair<String, String?>> = when (to) {
        is Conversation.Topic -> arrayOf(
            "type" to "channel",
            "to" to "${to.channelId}",
            "topic" to to.topic,
        )

        is Conversation.Direct -> arrayOf(
            "type" to "direct",
            "to" to to.recipientIds(selfUserId).joinToString(",", "[", "]"),
        )
    }

    /**
     * Changes the text of a message you sent. [previousContent] is the Markdown the edit was made
     * from: if the message has another one by now, the server refuses with
     * [ZulipException.EXPECTATION_MISMATCH] (feature level 379). Saving nothing leaves "(deleted)".
     * That the time to edit has passed has no code of its own, only a message to show.
     * Returns the files you uploaded that no message has any more, which you may want to delete.
     */
    suspend fun editMessage(messageId: Long, content: String, previousContent: String): List<ApiAttachment> {
        @Serializable
        class Result(@SerialName("detached_uploads") val detachedUploads: List<ApiAttachment> = emptyList())
        return call<Result>(HttpMethod.Patch, "messages/$messageId") {
            form("content" to content, "prev_content_sha256" to sha256(previousContent))
        }.detachedUploads
    }

    /**
     * Moves a message, and with [mode] others of its topic, to another topic, channel or both.
     * Leave out what stays the same; an empty [topic] is general chat. The notices are messages
     * from Notification Bot saying where the messages went or came from.
     * Throws [MovePartlyAllowedException] when only the newer part of a whole topic may move.
     */
    suspend fun moveMessages(
        messageId: Long,
        mode: PropagateMode,
        topic: String? = null,
        channelId: Int? = null,
        notifyOldTopic: Boolean = false,
        notifyNewTopic: Boolean = true,
    ) {
        call<JsonObject>(HttpMethod.Patch, "messages/$messageId") {
            form(
                "stream_id" to channelId?.toString(),
                "topic" to topic,
                "propagate_mode" to mode.apiValue,
                "send_notification_to_old_thread" to notifyOldTopic.toString(),
                "send_notification_to_new_thread" to notifyNewTopic.toString(),
            )
        }
    }

    /** The channels someone is subscribed to, as far as you can see those, archived ones too. */
    suspend fun channelsOf(userId: Int): Set<Int> {
        @Serializable
        class Result(@SerialName("subscribed_channel_ids") val ids: Set<Int>)
        return call<Result>(HttpMethod.Get, "users/$userId/channels").ids
    }

    /** Everyone subscribed to a channel, deactivated users left out. */
    suspend fun subscribers(channelId: Int): List<Int> {
        @Serializable
        class Result(val subscribers: List<Int>)
        return call<Result>(HttpMethod.Get, "streams/$channelId/members").subscribers
    }

    /** Creates a channel and returns its ID. Nobody is told that they were subscribed. */
    suspend fun createChannel(channel: NewChannel): Int {
        @Serializable
        class Result(val id: Int)
        return call<Result>(HttpMethod.Post, "channels/create") {
            form(
                "name" to channel.name,
                "description" to channel.description,
                "subscribers" to channel.subscriberIds.joinToString(",", "[", "]"),
                "announce" to "${channel.isAnnounced}",
                "invite_only" to "${channel.kind == ChannelKind.PRIVATE}",
                "is_web_public" to "${channel.kind == ChannelKind.WEB_PUBLIC}",
                "history_public_to_subscribers" to channel.hasSharedHistory?.toString(),
                "folder_id" to channel.folderId?.toString(),
                "topics_policy" to channel.topicsPolicy?.let { JsonPrimitive(it.apiValue).toString() },
                *channel.permissions.map { (permission, setting) -> permission.apiName to setting.toJson().toString() }.toTypedArray(),
            )
        }.id
    }

    /** Changes a channel's settings. The server takes them one after another, so some may have changed even if this fails. */
    suspend fun updateChannel(channelId: Int, change: ChannelChange) {
        call<JsonObject>(HttpMethod.Patch, "streams/$channelId") {
            form(
                "new_name" to change.name,
                "description" to change.description,
                "is_private" to change.kind?.let { "${it == ChannelKind.PRIVATE}" },
                "is_web_public" to change.kind?.let { "${it == ChannelKind.WEB_PUBLIC}" },
                "history_public_to_subscribers" to change.hasSharedHistory?.toString(),
                "folder_id" to change.folder?.let { "${it.id}" },
                "topics_policy" to change.topicsPolicy?.let { JsonPrimitive(it.apiValue).toString() },
                *change.permissions.map { (permission, setting) ->
                    permission.apiName to setting.toJson().toString()
                }.toTypedArray(),
            )
        }
    }

    /** Archives a channel: nobody can write in it or change what's in it. */
    suspend fun archiveChannel(channelId: Int) {
        call<JsonObject>(HttpMethod.Delete, "streams/$channelId")
    }

    suspend fun unarchiveChannel(channelId: Int) {
        call<JsonObject>(HttpMethod.Patch, "streams/$channelId") { form("is_archived" to "false") }
    }

    /**
     * The address whose emails become messages in a channel. [senderId] sends them: you, a bot of yours, or the server's own bot for
     * that if it's null.
     */
    suspend fun channelEmailAddress(channelId: Int, senderId: Int?): String {
        @Serializable
        class Result(val email: String)
        return call<Result>(HttpMethod.Get, "streams/$channelId/email_address") { parameter("sender_id", senderId) }.email
    }

    /** Subscribes you to a channel, which the server only takes by its name. */
    suspend fun subscribe(channelName: String) {
        call<JsonObject>(HttpMethod.Post, "users/me/subscriptions") {
            form("subscriptions" to JsonArray(listOf(buildJsonObject { put("name", channelName) })).toString())
        }
    }

    /** Unsubscribes you from a channel, which the server only takes by its name. */
    suspend fun unsubscribe(channelName: String) {
        call<JsonObject>(HttpMethod.Delete, "users/me/subscriptions") {
            form("subscriptions" to JsonArray(listOf(JsonPrimitive(channelName))).toString())
        }
    }

    /** Unsubscribes someone else. */
    suspend fun unsubscribe(channelName: String, userId: Int) {
        call<JsonObject>(HttpMethod.Delete, "users/me/subscriptions") {
            form("subscriptions" to JsonArray(listOf(JsonPrimitive(channelName))).toString(), "principals" to "[$userId]")
        }
    }

    /** Sets something for yourself about a channel you're subscribed to: its color, or whether it's muted or pinned. */
    suspend fun setChannelProperty(channelId: Int, property: String, value: JsonElement) {
        val change = buildJsonObject {
            put("stream_id", channelId)
            put("property", property)
            put("value", value)
        }
        call<JsonObject>(HttpMethod.Post, "users/me/subscriptions/properties") {
            form("subscription_data" to JsonArray(listOf(change)).toString())
        }
    }

    /** Subscribes people to a channel, which the server only takes by its name. With [tells], Notification Bot tells them. */
    suspend fun subscribe(channelName: String, userIds: Collection<Int>, tells: Boolean = true) {
        call<JsonObject>(HttpMethod.Post, "users/me/subscriptions") {
            form(
                "subscriptions" to JsonArray(listOf(buildJsonObject { put("name", channelName) })).toString(),
                "principals" to userIds.joinToString(",", "[", "]"),
                "send_new_subscription_messages" to "$tells",
            )
        }
    }

    /** Deletes a message for everyone. */
    suspend fun deleteMessage(messageId: Long) {
        call<JsonObject>(HttpMethod.Delete, "messages/$messageId")
    }

    /** The numbers of one of the organization's usage statistics, for at least the last ten hours or days. Not for guests. */
    suspend fun chart(name: ChartName): ApiChart = call(HttpMethod.Get, "analytics/chart_data") {
        parameter("chart_name", name.id)
        parameter("min_length", 10)
    }

    /** Every file you uploaded. */
    suspend fun attachments(): ApiAttachments = call(HttpMethod.Get, "attachments")

    /** Deletes a file you uploaded. */
    suspend fun deleteAttachment(id: Int) {
        call<JsonObject>(HttpMethod.Delete, "attachments/$id")
    }

    /** Invites people by email. Throws an [InvitationFailedException] if that didn't work for some of them. */
    suspend fun invite(invitees: Collection<Invitee>, terms: InviteTerms, notifiesYou: Boolean) {
        call<JsonObject>(HttpMethod.Post, "invites") {
            form("invitee_emails" to invitees.joinToString(","), "notify_referrer_on_join" to "$notifiesYou", *terms.fields())
        }
    }

    /** Creates a link that anyone can join with, and returns it. */
    suspend fun createInviteLink(terms: InviteTerms): String {
        @Serializable
        class Result(@SerialName("invite_link") val link: String)
        return call<Result>(HttpMethod.Post, "invites/multiuse") { form(*terms.fields()) }.link
    }

    private fun InviteTerms.fields() = arrayOf(
        "invite_as" to "$role",
        // Without it, the server would take its default.
        "invite_expires_in_minutes" to "${expiresIn?.inWholeMinutes}",
        "include_realm_default_subscriptions" to "$hasDefaultChannels",
        "stream_ids" to channelIds.takeUnless { hasDefaultChannels }.orEmpty().joinToString(",", "[", "]"),
        "group_ids" to groupIds.joinToString(",", "[", "]"),
        "welcome_message_custom_text" to welcomeMessage,
    )

    /** The open invitations: yours, and for administrators everyone's. */
    suspend fun invitations(): List<Invitation> {
        @Serializable
        class Result(val invites: List<ApiInvitation>)
        return call<Result>(HttpMethod.Get, "invites").invites.map { it.toInvitation() }
    }

    /** Sends the email of an invitation again. Its expiry stays as it was. */
    suspend fun resendInvitation(id: Int) {
        call<JsonObject>(HttpMethod.Post, "invites/$id/resend")
    }

    /** Emails and links are counted apart, so the same ID can be one of each. */
    suspend fun revoke(invitation: Invitation) {
        call<JsonObject>(
            HttpMethod.Delete,
            if (invitation.link != null) "invites/multiuse/${invitation.id}" else "invites/${invitation.id}",
        )
    }

    /** Every version of a message, oldest first. Only the moves where the organization shows no more. */
    suspend fun messageHistory(messageId: Long): List<ApiMessageVersion> {
        @Serializable
        class Result(@SerialName("message_history") val versions: List<ApiMessageVersion>)
        return call<Result>(HttpMethod.Get, "messages/$messageId/history") { parameter("allow_empty_topic_name", true) }.versions
    }

    /** Who has read a message, as far as they share that: never its sender, nor anyone you muted or who muted you. */
    suspend fun readReceipts(messageId: Long): List<Int> {
        @Serializable
        class Result(@SerialName("user_ids") val userIds: List<Int>)
        return call<Result>(HttpMethod.Get, "messages/$messageId/read_receipts").userIds
    }

    /**
     * Reports a message to the moderators. [type] is the key of one of the
     * [dev.ondt.zulix.core.model.MessageRules.reportTypes]; "other" needs a [description].
     */
    suspend fun reportMessage(messageId: Long, type: String, description: String) {
        call<JsonObject>(HttpMethod.Post, "messages/$messageId/report") { form("report_type" to type, "description" to description) }
    }

    /**
     * Your reminders that weren't sent yet, the next one first (feature level 399). The session
     * keeps them in [dev.ondt.zulix.core.session.RealmState.reminders], so there's no need to ask.
     */
    suspend fun reminders(): List<ApiReminder> {
        @Serializable
        class Result(val reminders: List<ApiReminder>)
        return call<Result>(HttpMethod.Get, "reminders").reminders
    }

    /**
     * Has Notification Bot remind you of a message at [at], which must be in the future. The
     * [note] goes with it (feature level 415). Returns the reminder's ID.
     */
    suspend fun createReminder(messageId: Long, at: Instant, note: String = ""): Int {
        @Serializable
        class Result(@SerialName("reminder_id") val id: Int)
        return call<Result>(HttpMethod.Post, "reminders") {
            form("message_id" to "$messageId", "scheduled_delivery_timestamp" to "${at.epochSecond}", "note" to note)
        }.id
    }

    suspend fun deleteReminder(reminderId: Int) {
        call<JsonObject>(HttpMethod.Delete, "reminders/$reminderId")
    }

    /** Returns the channels whose messages stayed read, because only those of channels you're in can be unread. */
    suspend fun updateFlag(messageIds: Collection<Long>, flag: String, add: Boolean): Set<Int> {
        @Serializable
        class Answer(@SerialName("ignored_because_not_subscribed_channels") val ignored: Set<Int> = emptySet())
        return call<Answer>(HttpMethod.Post, "messages/flags") {
            form(
                "messages" to messageIds.joinToString(",", "[", "]"),
                "op" to if (add) "add" else "remove",
                "flag" to flag,
            )
        }.ignored
    }

    suspend fun setReaction(messageId: Long, emoji: Emoji, add: Boolean) {
        call<JsonObject>(if (add) HttpMethod.Post else HttpMethod.Delete, "messages/$messageId/reactions") {
            form("emoji_name" to emoji.name, "emoji_code" to emoji.code, "reaction_type" to emoji.type)
        }
    }

    /**
     * Adds to a message's submessages, as the web app does for a vote, a new option, a task and
     * so on (submessage.ts make_server_callback). [content] is the event as JSON.
     */
    suspend fun sendSubmessage(messageId: Long, msgType: String, content: String) {
        call<JsonObject>(HttpMethod.Post, "submessage") {
            form("message_id" to messageId.toString(), "msg_type" to msgType, "content" to content)
        }
    }

    /** Mutes, unmutes or follows a topic for you, or sets it back to its channel's default. Since feature level 170. */
    suspend fun setTopicVisibility(channelId: Int, topic: String, policy: Int) {
        call<JsonObject>(HttpMethod.Post, "user_topics") {
            form("stream_id" to channelId.toString(), "topic" to topic, "visibility_policy" to policy.toString())
        }
    }

    /** Sets your status, both parts at once. Empty ones clear it. */
    suspend fun setStatus(text: String, emoji: Emoji?) {
        call<JsonObject>(HttpMethod.Post, "users/me/status") {
            form(
                "status_text" to text,
                "emoji_name" to emoji?.name.orEmpty(),
                "emoji_code" to emoji?.code.orEmpty(),
                "reaction_type" to emoji?.type.orEmpty(),
            )
        }
    }

    /** Adds someone to a user group, or takes them out: for yourself, that's joining and leaving. Notification Bot tells others. */
    suspend fun setGroupMember(groupId: Int, userId: Int, isMember: Boolean) =
        changeGroupMembers(groupId, (if (isMember) "add" else "delete") to listOf(userId))

    /** Adds people and groups to a user group. The server refuses all of them if one is right in it already. */
    suspend fun addToGroup(groupId: Int, userIds: Collection<Int>, subgroupIds: Collection<Int>) =
        changeGroupMembers(groupId, "add" to userIds, "add_subgroups" to subgroupIds)

    /** Takes a group out of another one. */
    suspend fun removeSubgroup(groupId: Int, subgroupId: Int) = changeGroupMembers(groupId, "delete_subgroups" to listOf(subgroupId))

    private suspend fun changeGroupMembers(groupId: Int, vararg changes: Pair<String, Collection<Int>>) {
        call<JsonObject>(HttpMethod.Post, "user_groups/$groupId/members") {
            form(*changes.map { (name, ids) -> name to ids.takeIf { it.isNotEmpty() }?.toJson() }.toTypedArray())
        }
    }

    private fun Collection<Int>.toJson() = joinToString(",", "[", "]")

    /** Creates a user group, and returns its ID. */
    suspend fun createGroup(group: NewGroup): Int {
        @Serializable
        class Result(@SerialName("group_id") val id: Int)
        return call<Result>(HttpMethod.Post, "user_groups/create") {
            form(
                "name" to group.name,
                "description" to group.description,
                "members" to group.memberIds.toJson(),
                "subgroups" to group.subgroupIds.toJson(),
                *group.permissions.map { (permission, setting) -> permission.apiName to setting.toJson().toString() }.toTypedArray(),
            )
        }.id
    }

    suspend fun updateGroup(groupId: Int, change: GroupChange) {
        call<JsonObject>(HttpMethod.Patch, "user_groups/$groupId") {
            form(
                "name" to change.name,
                "description" to change.description,
                *change.permissions.map { (permission, setting) -> permission.apiName to setting.toJson().toString() }.toTypedArray(),
            )
        }
    }

    /** Throws a [GroupInUseException] while the group is in another one or has a permission. */
    suspend fun deactivateGroup(groupId: Int) {
        call<JsonObject>(HttpMethod.Post, "user_groups/$groupId/deactivate")
    }

    suspend fun reactivateGroup(groupId: Int) {
        call<JsonObject>(HttpMethod.Patch, "user_groups/$groupId") { form("deactivated" to "false") }
    }

    /** Changes your own settings, on every device. Each one's new value is sent the way the API documents it. */
    suspend fun updateSettings(vararg settings: Pair<String, String>) {
        call<JsonObject>(HttpMethod.Patch, "settings") { form(*settings) }
    }

    /** Sends a link to the new address, which changes it once it's opened. */
    suspend fun changeEmail(email: String) = updateSettings("email" to email)

    suspend fun changePassword(old: String, new: String) = updateSettings("old_password" to old, "new_password" to new)

    /**
     * Gives you a new API key, which it returns. From then on the server refuses the old one, which every app is logged in with,
     * and forgets the phones it sent notifications to.
     */
    suspend fun regenerateApiKey(): String = call<ApiKeyResult>(HttpMethod.Post, "users/me/api_key/regenerate").apiKey

    /** The outgoing webhooks among your bots, by the bot's ID. For an administrator, among all bots. */
    suspend fun botWebhooks(): Map<Int, ApiWebhook> {
        @Serializable
        class Bot(@SerialName("user_id") val id: Int, val services: List<ApiWebhook> = emptyList())

        @Serializable
        class Result(@SerialName("queue_id") val queueId: String? = null, @SerialName("realm_bots") val bots: List<Bot>)
        val result = snapshot<Result>("realm_bot") { it.queueId }
        return result.bots.mapNotNull { bot -> bot.services.firstOrNull { it.token != null }?.let { bot.id to it } }.toMap()
    }

    /** The services that incoming webhooks are made for. */
    suspend fun integrations(): List<Integration> {
        @Serializable
        class Result(
            @SerialName("queue_id") val queueId: String? = null,
            @SerialName("realm_incoming_webhook_bots") val integrations: List<Integration>,
        )
        return snapshot<Result>("realm_incoming_webhook_bots") { it.queueId }.integrations
    }

    /**
     * Creates a bot of yours, with the address [shortName] and [dev.ondt.zulix.core.model.BotRules.emailEnd]. Only an outgoing
     * webhook has a [webhookUrl] and [webhookFormat].
     */
    suspend fun createBot(
        type: BotType,
        name: String,
        shortName: String,
        webhookUrl: String?,
        webhookFormat: WebhookFormat?,
        picture: Picture?,
    ) {
        call<JsonObject>(HttpMethod.Post, "bots") {
            formWithPicture(
                picture,
                "bot_type" to "${type.apiValue}",
                "full_name" to name,
                "short_name" to shortName,
                "payload_url" to webhookUrl?.let { JsonPrimitive(it).toString() },
                "interface_type" to webhookFormat?.let { "${it.apiValue}" },
            )
        }
    }

    /** Changes what isn't null of a bot. The [webhookUrl] and [webhookFormat] only go together. */
    suspend fun updateBot(
        id: Int,
        name: String?,
        shortName: String?,
        webhookUrl: String?,
        webhookFormat: WebhookFormat?,
        picture: Picture?,
    ) {
        call<JsonObject>(HttpMethod.Patch, "bots/$id") {
            formWithPicture(
                picture,
                "full_name" to name,
                "short_name" to shortName,
                "service_payload_url" to webhookUrl?.let { JsonPrimitive(it).toString() },
                "service_interface" to webhookFormat?.let { "${it.apiValue}" },
            )
        }
    }

    suspend fun deactivateBot(id: Int) {
        call<JsonObject>(HttpMethod.Delete, "bots/$id")
    }

    suspend fun reactivateUser(id: Int) {
        call<JsonObject>(HttpMethod.Post, "users/$id/reactivate")
    }

    suspend fun botApiKey(id: Int): String = call<ApiKeyResult>(HttpMethod.Get, "bots/$id/api_key").apiKey

    /** Gives a bot a new API key, which it returns. The server refuses the old one from then on. */
    suspend fun regenerateBotApiKey(id: Int): String = call<ApiKeyResult>(HttpMethod.Post, "bots/$id/api_key/regenerate").apiKey

    @Serializable
    private class ApiKeyResult(@SerialName("api_key") val apiKey: String)

    /** Only an administrator can bring the account back. */
    suspend fun deactivateSelf() {
        call<JsonObject>(HttpMethod.Delete, "users/me")
    }

    /** Changes your name. A server that doesn't allow it ignores this without a word. */
    suspend fun setName(name: String) = updateSettings("full_name" to name)

    /** Gives you a picture of your own, which the server makes square and small. */
    suspend fun setAvatar(picture: Picture) {
        call<JsonObject>(HttpMethod.Post, "users/me/avatar") { formWithPicture(picture) }
    }

    /** Goes back to the picture the server makes up. */
    suspend fun removeAvatar() {
        call<JsonObject>(HttpMethod.Delete, "users/me/avatar")
    }

    /** Fills in a [dev.ondt.zulix.core.model.ProfileField]: a list of IDs for people, a text for all others. */
    suspend fun setProfileValue(fieldId: Int, value: JsonElement) {
        val change = buildJsonObject {
            put("id", fieldId)
            put("value", value)
        }
        call<JsonObject>(HttpMethod.Patch, "users/me/profile_data") { form("data" to JsonArray(listOf(change)).toString()) }
    }

    suspend fun removeProfileValue(fieldId: Int) {
        call<JsonObject>(HttpMethod.Delete, "users/me/profile_data") {
            form("data" to JsonArray(listOf(JsonPrimitive(fieldId))).toString())
        }
    }

    suspend fun addAlertWord(word: String) {
        call<JsonObject>(HttpMethod.Post, "users/me/alert_words") { form("alert_words" to jsonList(listOf(word))) }
    }

    suspend fun removeAlertWord(word: String) {
        call<JsonObject>(HttpMethod.Delete, "users/me/alert_words") { form("alert_words" to jsonList(listOf(word))) }
    }

    /** An explanation was read, and no Zulip app shows it again. */
    suspend fun markOnboardingStepRead(name: String) {
        call<JsonObject>(HttpMethod.Post, "users/me/onboarding_steps") { form("onboarding_step" to name) }
    }

    /** Every standard emoji: its code, and the names it can be found by. */
    suspend fun emojiNames(dataUrl: String): Map<String, List<String>> {
        @Serializable
        class Result(@SerialName("code_to_names") val names: Map<String, List<String>>)
        val response = client.get(resolveRealmUrl(credentials.realmUrl, dataUrl))
        if (!response.status.isSuccess()) throw ZulipException("", "HTTP ${response.status.value}", response.status.value)
        return response.reading { ZulipJson.decodeFromString<Result>(response.bodyAsText()) }.names
    }

    /**
     * Adds a custom emoji to the organization. The server makes the [picture] square and small. [onSent] is told how much of it
     * the server has, from 0 to 1, more or less.
     */
    suspend fun addCustomEmoji(name: String, picture: Picture, onSent: (Float) -> Unit) {
        call<JsonObject>(HttpMethod.Post, "realm/emoji/$name") {
            // As long as it takes, unless it stops moving.
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            onUpload { sent, total -> if (total != null && total > 0) onSent(sent.toFloat() / total) }
            formWithPicture(picture, fileName = "emoji")
        }
    }

    /** Deactivates a custom emoji: messages and reactions that have it keep it, but new ones can't. */
    suspend fun deactivateCustomEmoji(name: String) {
        call<JsonObject>(HttpMethod.Delete, "realm/emoji/$name")
    }

    /** When everyone was last around. This only reads; [reportPresence] says you're here. */
    suspend fun presence(): PresenceResult = call(HttpMethod.Get, "realm/presence")

    /** Mutes someone, or unmutes them. Muting also marks what they wrote as read. */
    suspend fun setUserMuted(userId: Int, muted: Boolean) {
        call<JsonObject>(if (muted) HttpMethod.Post else HttpMethod.Delete, "users/me/muted_users/$userId")
    }

    /**
     * When one person was last around, however long ago. The server refuses for bots, and for people
     * it has never seen.
     */
    suspend fun lastSeen(userId: Int): LastSeenResult = call(HttpMethod.Get, "users/$userId/presence")

    /**
     * Tells the server you're active now, and reads who was around since the answer with [lastUpdateId],
     * or in the last [historyDays] with -1. [newUserInput] says you touched or typed something since the last
     * report, which only feeds the server's activity statistics.
     */
    suspend fun reportPresence(newUserInput: Boolean, lastUpdateId: Long, historyDays: Int = 1): PresenceUpdate = call(
        HttpMethod.Post,
        "users/me/presence",
    ) {
        form(
            "status" to "active",
            "new_user_input" to newUserInput.toString(),
            "last_update_id" to lastUpdateId.toString(),
            "history_limit_days" to historyDays.toString(),
        )
    }

    /** Asks for an answer and nothing else, as the web app's /ping (zcommand.ts). */
    suspend fun ping() {
        call<JsonObject>(HttpMethod.Post, "zcommand") { form("command" to "/ping") }
    }

    /** Tells the others in a conversation that you started writing there, or stopped. */
    suspend fun reportTyping(to: Conversation, selfUserId: Int, isStart: Boolean) {
        call<JsonObject>(HttpMethod.Post, "typing") {
            when (to) {
                is Conversation.Topic ->
                    form("type" to "stream", "op" to typingOp(isStart), "stream_id" to "${to.channelId}", "topic" to to.topic)

                is Conversation.Direct -> form("op" to typingOp(isStart), *recipient(to, selfUserId))
            }
        }
    }

    /** The same for a message of yours that you're editing (feature level 361). */
    suspend fun reportTypingInEdit(messageId: Long, isStart: Boolean) {
        call<JsonObject>(HttpMethod.Post, "messages/$messageId/typing") { form("op" to typingOp(isStart)) }
    }

    private fun typingOp(isStart: Boolean) = if (isStart) "start" else "stop"

    /**
     * Marks up to 1000 messages after [anchor] as read, or as unread, and [anchor] itself with [includesAnchor]. Returns
     * where to continue, or null when done. [onSkipped] gets the channels whose messages stayed read, as in [updateFlag].
     */
    suspend fun markNarrow(
        narrow: Narrow,
        selfUserId: Int,
        anchor: Long?,
        isRead: Boolean,
        includesAnchor: Boolean = false,
        onSkipped: (Set<Int>) -> Unit = {},
    ): Long? {
        val result = call<NarrowFlagsResult>(HttpMethod.Post, "messages/flags/narrow") {
            form(
                "narrow" to narrow.toApi(selfUserId).toString(),
                "anchor" to (anchor?.toString() ?: "oldest"),
                "include_anchor" to includesAnchor.toString(),
                "num_before" to "0",
                "num_after" to "1000",
                "op" to if (isRead) "add" else "remove",
                "flag" to "read",
            )
        }
        onSkipped(result.ignored)
        return result.lastProcessedId.takeIf { !result.foundNewest }
    }

    @Serializable
    private class NarrowFlagsResult(
        @SerialName("last_processed_id") val lastProcessedId: Long? = null,
        @SerialName("found_newest") val foundNewest: Boolean,
        @SerialName("ignored_because_not_subscribed_channels") val ignored: Set<Int> = emptySet(),
    )

    suspend fun topics(channelId: Int): List<ApiTopic> {
        @Serializable
        class Result(val topics: List<ApiTopic>)
        return call<Result>(HttpMethod.Get, "users/me/$channelId/topics") {
            parameter("allow_empty_topic_name", true)
        }.topics
    }

    /** A short-lived URL for an uploaded file that works without logging in. */
    suspend fun temporaryFileUrl(uploadPath: String): String {
        @Serializable
        class Result(val url: String)
        val url = call<Result>(HttpMethod.Get, uploadPath.trimStart('/')).url
        return resolveRealmUrl(credentials.realmUrl, url)
    }

    /**
     * Returns once the small picture of the upload at [uploadPath] is made: when asked for one that isn't, the server makes
     * it before it answers (upload.py serve_file). It tells of one that's made only for pictures in messages.
     */
    suspend fun makeThumbnail(uploadPath: String) {
        val path = "/user_uploads/thumbnail/" + uploadPath.removePrefix("/user_uploads/") + "/" + THUMBNAIL
        client.prepareGet {
            url.takeFrom(credentials.realmUrl.trimEnd('/') + path)
            basicAuth(credentials.email, credentials.apiKey)
        }.execute { if (!it.status.isSuccess()) throw zulipError(it) }
    }

    /**
     * Starts uploading a file of [size] bytes, and returns where, for [continueUpload]. Uploads follow the tus protocol
     * (https://tus.io/protocols/resumable-upload), as the web app's do, so one that broke off can go on.
     */
    suspend fun startUpload(name: String, type: String?, size: Long): String {
        fun base64(text: String) = Base64.getEncoder().encodeToString(text.encodeToByteArray())
        val response = client.request {
            upload(HttpMethod.Post, UPLOADS)
            header("Upload-Length", size)
            header("Upload-Metadata", "filename ${base64(name)},filetype ${base64(type.orEmpty())}")
        }
        if (!response.status.isSuccess()) throw zulipError(response)
        // Only its path: the login goes nowhere but to this server.
        val path = response.headers[HttpHeaders.Location]?.let { runCatching { URI(it).rawPath }.getOrNull() }
        return path?.takeIf { it.startsWith(UPLOADS) } ?: throw UnreadableAnswerException(response.status.value)
    }

    /** How many bytes of the upload at [path] the server has. */
    suspend fun uploadedBytes(path: String): Long {
        val response = client.request { upload(HttpMethod.Head, path) }
        if (!response.status.isSuccess()) throw zulipError(response)
        return response.headers["Upload-Offset"]?.toLongOrNull() ?: throw UnreadableAnswerException(response.status.value)
    }

    /**
     * Sends the rest of the file from the byte [from] on, which [open] gives, and returns the file's address once the
     * server has all of its [size] bytes. [onSent] is told how many it has, more or less, from another thread.
     */
    suspend fun continueUpload(path: String, from: Long, size: Long, open: () -> InputStream, onSent: (Long) -> Unit): UploadedFile {
        // An empty file is there as soon as it's started.
        if (size == 0L) return UploadedFile(addressOf(path))
        val response = client.request {
            upload(HttpMethod.Patch, path)
            header("Upload-Offset", from)
            // As long as it takes, unless it stops moving.
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            setBody(FileContent(size - from, open) { onSent(from + it) })
        }
        if (!response.status.isSuccess()) throw zulipError(response)
        return response.reading { ZulipJson.decodeFromString(response.bodyAsText()) }
    }

    /**
     * The file made of the upload at [path], whose bytes are all there already: the answer to them got lost. Null if the
     * server failed to make a file of them, as then it has no more use for them (tusd.py handle_upload_pre_finish_hook).
     */
    suspend fun finishedUpload(path: String): UploadedFile? = try {
        addressOf(path).let {
            temporaryFileUrl(it)
            UploadedFile(it)
        }
    } catch (e: ZulipException) {
        if (e.httpStatus == HttpStatusCode.NotFound.value) null else throw e
    }

    /** The server names uploads as they'll be called (tusd.py). */
    private fun addressOf(uploadPath: String) = "/user_uploads/" + uploadPath.removePrefix(UPLOADS).substringBefore('+')

    /** Has the server forget the unfinished upload at [path]. */
    suspend fun cancelUpload(path: String) {
        client.request { upload(HttpMethod.Delete, path) }
    }

    private fun HttpRequestBuilder.upload(method: HttpMethod, path: String) {
        this.method = method
        url.takeFrom(credentials.realmUrl.trimEnd('/') + path)
        basicAuth(credentials.email, credentials.apiKey)
        header("Tus-Resumable", "1.0.0")
    }

    /**
     * Has [provider] make a new call, and returns its address, which can be one on the Zulip server. Those that name their
     * calls get it after [place], where the link is written (compose_call_ui.ts). Jitsi's are made without the server.
     */
    suspend fun createCall(provider: CallProvider, isVoice: Boolean, place: String): String {
        @Serializable
        class Result(val url: String)

        suspend fun create(path: String, vararg fields: Pair<String, String>) =
            call<Result>(HttpMethod.Post, "calls/$path/create") { form(*fields) }.url
        val isVideo = "is_video_call" to "${!isVoice}"
        return when (provider) {
            CallProvider.JITSI -> throw IllegalArgumentException("Needs no server")

            CallProvider.ZOOM, CallProvider.ZOOM_FOR_ALL -> create("zoom", isVideo)

            CallProvider.WEBEX -> create("webex", isVideo)

            CallProvider.GOOGLE_MEET -> create("google_meet", isVideo)

            CallProvider.CONSTRUCTOR_GROUPS -> create("constructorgroups")

            CallProvider.NEXTCLOUD_TALK -> create("nextcloud_talk", "room_name" to "$place conversation".trimStart())

            CallProvider.BIG_BLUE_BUTTON -> call<Result>(HttpMethod.Get, "calls/bigbluebutton/create") {
                parameter("meeting_name", "$place meeting".trimStart())
                parameter("voice_only", isVoice)
            }.url
        }
    }

    suspend fun registerClientDevice(): Int {
        @Serializable
        class Result(@SerialName("device_id") val id: Int)
        return call<Result>(HttpMethod.Post, "register_client_device").id
    }

    suspend fun removeClientDevice(deviceId: Int) {
        call<JsonObject>(HttpMethod.Post, "remove_client_device") { form("device_id" to "$deviceId") }
    }

    suspend fun registerPushDevice(
        deviceId: Int,
        pushKeyId: Long,
        pushKey: String,
        tokenId: String,
        bouncerPublicKey: String,
        encryptedRegistration: String,
    ) {
        call<JsonObject>(HttpMethod.Post, "mobile_push/register") {
            form(
                "device_id" to "$deviceId",
                "push_key_id" to "$pushKeyId",
                "push_key" to pushKey,
                "token_kind" to "fcm",
                "token_id" to tokenId,
                "bouncer_public_key" to bouncerPublicKey,
                "encrypted_push_registration" to encryptedRegistration,
            )
        }
    }

    /** This device's push registration, or null if the server doesn't know the device. */
    suspend fun pushDeviceStatus(deviceId: Int): PushDeviceStatus? {
        @Serializable
        class Result(@SerialName("queue_id") val queueId: String? = null, val devices: Map<Int, PushDeviceStatus> = emptyMap())
        return snapshot<Result>("device") { it.queueId }.devices[deviceId]
    }

    /** What register says of one [type]. No event queue is left behind: [queueId] is the one it made. */
    private suspend inline fun <reified T> snapshot(type: String, queueId: (T) -> String?): T {
        val result = call<T>(HttpMethod.Post, "register") {
            form("event_types" to jsonList(listOf(type)), "fetch_event_types" to jsonList(listOf(type)))
        }
        queueId(result)?.let { runCatching { deleteQueue(it) } }
        return result
    }

    suspend fun sendTestNotification(deviceId: Int) {
        call<JsonObject>(HttpMethod.Post, "mobile_push/e2ee/test_notification") { form("device_id" to "$deviceId") }
    }

    private suspend inline fun <reified T> call(
        method: HttpMethod,
        path: String,
        crossinline block: HttpRequestBuilder.() -> Unit = {},
    ): T = client.call(method, credentials.realmUrl, path) {
        basicAuth(credentials.email, credentials.apiKey)
        block()
    }

    companion object {
        private const val UPLOADS = "/api/v1/tus/"

        /**
         * The most that's taken in of one answer with events, uncompressed. Parsed, it takes several times that, and Android
         * may give an app as little as 128 MB. Many days of events are less, and downloading the whole state is
         * usually less than this too.
         */
        private const val MAX_EVENTS_BYTES = 8 * 1024 * 1024

        private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString()

        private fun jsonList(values: List<String>) = JsonArray(values.map(::JsonPrimitive)).toString()

        /** One of the server's formats (thumbnail.py THUMBNAIL_OUTPUT_FORMATS). With one, it makes all of them. */
        private const val THUMBNAIL = "840x560.webp"

        private val EVENT_TYPES = listOf(
            "message", "update_message", "update_message_flags", "delete_message",
            "subscription", "stream", "channel_folder", "realm_user", "user_topic", "muted_users",
            "user_settings", "typing", "typing_edit_message", "reaction", "realm_emoji", "user_group", "submessage", "alert_words", "realm",
            "user_status", "realm_playgrounds", "realm_linkifiers", "reminders", "custom_profile_fields",
            "scheduled_messages", "saved_snippets", "onboarding_steps", "attachment", "device", "presence",
            "invites_changed", "default_streams", "has_zoom_token", "has_webex_token", "has_google_meet_token", "restart",
        )
        private val FETCH_TYPES = listOf(
            "message", "update_message_flags", "subscription", "channel_folders",
            "realm", "realm_user", "user_topic", "muted_users", "user_settings", "recent_private_conversations",
            "realm_emoji", "starred_messages", "realm_user_groups", "alert_words",
            "user_status", "realm_playgrounds", "realm_linkifiers", "reminders", "custom_profile_fields", "stop_words",
            "scheduled_messages", "saved_snippets", "onboarding_steps", "tenor", "klipy", "giphy", "device",
            "default_streams", "video_calls",
        )
    }
}

private fun HttpRequestBuilder.anchor(anchor: Anchor) {
    parameter(
        "anchor",
        when (anchor) {
            Anchor.Newest -> "newest"
            Anchor.FirstUnread -> "first_unread"
            is Anchor.At -> anchor.messageId
            Anchor.Oldest -> "oldest"
            is Anchor.Since -> "date"
        },
    )
    if (anchor is Anchor.Since) parameter("anchor_date", anchor.start.toString())
}

/** A picture to send, of the MIME [type]. */
class Picture(val bytes: ByteArray, val type: String)

/** The same as [form], with a file if there's a [picture]. */
private fun HttpRequestBuilder.formWithPicture(picture: Picture?, vararg fields: Pair<String, String?>, fileName: String = "avatar") {
    if (picture == null) return form(*fields)
    val headers = Headers.build {
        append(HttpHeaders.ContentType, picture.type)
        append(HttpHeaders.ContentDisposition, "filename=\"$fileName.${picture.type.substringAfter('/')}\"")
    }
    val data = formData {
        for ((name, value) in fields) if (value != null) append(name, value)
        append("file", picture.bytes, headers)
    }
    setBody(MultiPartFormDataContent(data))
}

private fun HttpRequestBuilder.form(vararg fields: Pair<String, String?>) {
    setBody(
        FormDataContent(
            Parameters.build {
                for ((name, value) in fields) if (value != null) append(name, value)
            },
        ),
    )
}

private suspend inline fun <reified T> HttpClient.call(
    httpMethod: HttpMethod,
    baseUrl: String,
    path: String,
    crossinline block: HttpRequestBuilder.() -> Unit = {},
): T {
    val response = request {
        method = httpMethod
        url.takeFrom(URLBuilder(baseUrl).appendPathSegments("api", "v1").appendPathSegments(path.split('/')))
        block()
    }
    if (response.status.isSuccess()) return response.reading { response.body() }
    throw zulipError(response)
}

/**
 * Runs [read], which makes sense of this answer. Ktor and the JSON parser throw many kinds of
 * exceptions when they can't, so all but a lost connection count as [UnreadableAnswerException].
 */
internal inline fun <T> HttpResponse.reading(read: () -> T): T = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    throw e
} catch (_: Exception) {
    throw UnreadableAnswerException(status.value)
}

/** How far an answer has come, for the requests that tell. */
sealed interface Progress {
    /**
     * The answer is arriving: [received] bytes so far, of [total] where the server said so and
     * that's what arrives here. When it's compressed, it's counted as it's uncompressed.
     */
    data class Receiving(val received: Long, val total: Long?) : Progress

    /** All [size] bytes are here, and being read. */
    data class Reading(val size: Long) : Progress
}

/** Updates of [Progress.Receiving] are at least this far apart, besides the first and the last. */
private val PROGRESS_INTERVAL = 100.milliseconds

/**
 * As [call], telling [onProgress] how far the answer has come. The body is read into one
 * array, sized by its length where that's known, as [call] would buffer it too, and only then
 * parsed, so that the time each takes can be told apart.
 */
private suspend fun <T> HttpClient.callWithProgress(
    httpMethod: HttpMethod,
    baseUrl: String,
    path: String,
    deserializer: DeserializationStrategy<T>,
    onProgress: (Progress) -> Unit,
    timeSource: TimeSource,
    block: HttpRequestBuilder.() -> Unit,
): T = prepareCall(httpMethod, baseUrl, path, block).execute { response ->
    // Here once the headers are: the server has done its part.
    if (!response.status.isSuccess()) throw zulipError(response)
    val body = response.readBody(onProgress = onProgress, timeSource = timeSource)
    onProgress(Progress.Reading(body.size.toLong()))
    response.reading { ZulipJson.decodeFromString(deserializer, body.array.decodeToString(0, body.size)) }
}

/** For answers that are read as they come, in its execute. */
private suspend fun HttpClient.prepareCall(httpMethod: HttpMethod, baseUrl: String, path: String, block: HttpRequestBuilder.() -> Unit) =
    prepareRequest {
        method = httpMethod
        url.takeFrom(URLBuilder(baseUrl).appendPathSegments("api", "v1").appendPathSegments(path.split('/')))
        block()
    }

/** The whole body, telling [onProgress] of it. Throws [AnswerTooLargeException] once there's more of it than [limit], however long it says it is. */
private suspend fun HttpResponse.readBody(
    limit: Int = Int.MAX_VALUE,
    onProgress: (Progress) -> Unit = {},
    timeSource: TimeSource = TimeSource.Monotonic,
): GrowingBuffer {
    // OkHttp unzips what it asked to be zipped and drops the length then, which would be the
    // zipped one. One that comes with another encoding isn't the length of what's read here.
    val encoding = headers[HttpHeaders.ContentEncoding]
    val total = headers[HttpHeaders.ContentLength]?.toLongOrNull()
        ?.takeIf { (encoding == null || encoding.equals("identity", ignoreCase = true)) && it in 0..MAX_PRESIZE }
    if (total != null && total > limit) throw AnswerTooLargeException(status.value, limit)
    val body = GrowingBuffer(total?.toInt() ?: UNKNOWN_SIZE)
    val channel = reading { bodyAsChannel() }
    onProgress(Progress.Receiving(0, total))
    var told = timeSource.markNow()
    while (true) {
        // Full, which with the stated length is when it's all here: grown only if more comes.
        if (body.size == body.array.size) {
            if (channel.exhausted()) break
            body.grow()
        }
        val read = channel.readAvailable(body.array, body.size, body.array.size - body.size)
        if (read < 0) break
        body.size += read
        if (body.size > limit) throw AnswerTooLargeException(status.value, limit)
        if (told.elapsedNow() >= PROGRESS_INTERVAL) {
            onProgress(Progress.Receiving(body.size.toLong(), total?.takeIf { body.size <= it }))
            told = timeSource.markNow()
        }
    }
    val size = body.size.toLong()
    onProgress(Progress.Receiving(size, total?.takeIf { size <= it }))
    return body
}

/** The room for a body whose length isn't known, to begin with. */
private const val UNKNOWN_SIZE = 64 * 1024

/** The most a body's stated length makes room for up front, against a wrong one. */
private const val MAX_PRESIZE = 64L * 1024 * 1024

private class GrowingBuffer(capacity: Int) {
    var array = ByteArray(capacity.coerceAtLeast(1))
    var size = 0

    fun grow() {
        array = array.copyOf(array.size * 2)
    }
}

/** A file's bytes as a request's body, [size] of them. */
private class FileContent(size: Long, private val open: () -> InputStream, private val onSent: (Long) -> Unit) :
    OutgoingContent.WriteChannelContent() {
    override val contentLength = size
    override val contentType = ContentType("application", "offset+octet-stream")

    override suspend fun writeTo(channel: ByteWriteChannel) = withContext(Dispatchers.IO) {
        open().use { file ->
            val buffer = ByteArray(64 * 1024)
            var sent = 0L
            while (sent < contentLength) {
                val read = file.read(buffer, 0, minOf(buffer.size.toLong(), contentLength - sent).toInt())
                if (read < 0) throw EOFException("The file is shorter than it was")
                channel.writeFully(buffer, 0, read)
                channel.flush()
                sent += read
                onSent(sent)
            }
        }
    }
}

private suspend fun zulipError(response: HttpResponse): ZulipException {
    val error = try {
        response.reading { ZulipJson.parseToJsonElement(response.bodyAsText()) as? JsonObject }
    } catch (_: UnreadableAnswerException) {
        null // a proxy's error page, for example
    }
    fun field(name: String) = error?.get(name) as? JsonPrimitive
    val code = field("code")?.contentOrNull ?: "HTTP_${response.status.value}"
    // Refused uploads have it as "message".
    val message = (field("msg") ?: field("message"))?.contentOrNull
        ?: "The server answered with HTTP ${response.status.value}."
    if (code == MovePartlyAllowedException.CODE) {
        fun number(name: String) = field(name)?.longOrNull
        // The API allows for null here, for when nothing may move: then it's an error like any other.
        val first = number("first_message_id_allowed_to_move")
        val allowed = number("total_messages_allowed_to_move")
        val total = number("total_messages_in_topic")
        if (first != null && allowed != null && total != null) {
            return MovePartlyAllowedException(message, response.status.value, first, allowed.toInt(), total.toInt())
        }
    }
    if (error != null && code == InvitationFailedException.CODE) {
        fun flag(name: String) = field(name)?.booleanOrNull == true
        val refused = (error["errors"] as? JsonArray).orEmpty().mapNotNull { line ->
            val parts = (line as? JsonArray)?.map { it as? JsonPrimitive } ?: return@mapNotNull null
            val address = parts.getOrNull(0)?.contentOrNull ?: return@mapNotNull null
            RefusedInvitee(address, parts.getOrNull(1)?.contentOrNull.orEmpty(), parts.getOrNull(2)?.booleanOrNull == true)
        }
        return InvitationFailedException(
            message,
            response.status.value,
            refused,
            isPartlySent = flag("sent_invitations"),
            isLicenseLimit = flag("license_limit_reached"),
            isDailyLimit = flag("daily_limit_reached"),
        )
    }
    if (error != null && code == GroupInUseException.CODE) {
        val objections = (error["objections"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val (nested, named) = objections.partition { (it["type"] as? JsonPrimitive)?.contentOrNull == "subgroup" }
        val supergroupIds = nested.flatMap { (it["supergroup_ids"] as? JsonArray).orEmpty() }
            .mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.intOrNull }
        return GroupInUseException(message, response.status.value, supergroupIds, hasPermissions = named.isNotEmpty())
    }
    return ZulipException(
        code = code,
        message = message,
        httpStatus = response.status.value,
        retryAfter = (field("retry-after")?.doubleOrNull ?: response.headers[HttpHeaders.RetryAfter]?.toDoubleOrNull())
            ?.takeIf { it >= 0 }?.seconds,
    )
}

/** So that the address of the request doesn't get too long. */
private const val SOURCES_AT_ONCE = 100
