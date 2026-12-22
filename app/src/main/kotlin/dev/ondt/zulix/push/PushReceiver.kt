package dev.ondt.zulix.push

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushLog
import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds

/**
 * The conversations on screen right now. They need no notifications. Each feed sets its own
 * while resumed, so there are none whenever the app is in the background or the screen is off.
 * There can be several: the app and a bubble over it.
 */
@Singleton
class OpenConversation(private val isAppInFront: () -> Boolean) {
    @Inject constructor() : this({
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow.value.isAtLeast(Lifecycle.State.RESUMED)
    })

    /** By the feed that shows each. */
    private val shown = MutableStateFlow<Map<Any, Conversation>>(emptyMap())

    /** What [feed] shows now, or null when it's off screen. */
    fun set(feed: Any, conversation: Conversation?) = shown.update { if (conversation == null) it - feed else it + (feed to conversation) }

    /** Checks that the app is in front too, so a stale value can never hold back a notification. */
    fun isShowing(conversation: Conversation): Boolean = conversation in shown.value.values && isAppInFront()
}

/**
 * Zulip's push doesn't say why it came. For a channel message, the message's flags tell a
 * mention of you or of everyone from the rest. A followed topic can't be told from a channel
 * with notifications on without the whole account state, so those share a channel.
 */
class MessageFlagsLookup @Inject constructor(httpClient: HttpClient) {
    /** Not held up by a network the debug page only simulates. */
    private val httpClient = httpClient.config { defaultRequest { header(NetworkSimulation.EXEMPT, "1") } }

    suspend fun reason(account: Account, payload: PushPayload): NotificationReason {
        val fromPush = NotificationReason.of(payload)
        val messageId = payload.messageId
        if (fromPush != NotificationReason.CHANNEL || messageId == null) return fromPush
        // Fetched while the avatar loads, and given no more time than it.
        val flags = try {
            withTimeoutOrNull(2.seconds) {
                ZulipApi(httpClient, account.credentials).messages(listOf(messageId)).firstOrNull()?.flags
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PushReceiver", "Couldn't fetch a message's flags: ${e::class.simpleName}")
            null
        } ?: return fromPush
        return NotificationReason.of(payload, flags)
    }
}

/** What Google says about a push: when it got it, and whether it took away its high priority. */
class PushDelivery(val googleAt: Long? = null, val wasLowered: Boolean = false)

class PushReceiver @Inject constructor(
    private val accounts: AccountStore,
    private val notifications: MessageNotifications,
    private val openConversation: OpenConversation,
    /** Without it, only what the push says picks the channel. */
    private val flags: MessageFlagsLookup? = null,
    private val log: PushLog? = null,
) {
    suspend fun receive(data: Map<String, String>, delivery: PushDelivery = PushDelivery()) {
        val account = accounts.account() ?: return
        // Filled in as more is known.
        var entry = PushEntry(
            System.currentTimeMillis(),
            PushEntry.What.UNREADABLE,
            googleAt = delivery.googleAt,
            wasLowered = delivery.wasLowered,
        )
        try {
            val payload = read(data, account) { entry = entry.copy(what = it) } ?: return
            entry = entry.copy(
                what = PushEntry.What.FAILED,
                kind = when (payload.type) {
                    "message" -> PushEntry.Kind.MESSAGE
                    "remove" -> PushEntry.Kind.REMOVE
                    "test" -> PushEntry.Kind.TEST
                    else -> PushEntry.Kind.UNKNOWN
                },
                messageAt = payload.time.takeIf { it > 0 }?.let { it * 1000 },
                messageId = payload.messageId,
                channelId = payload.channelId,
            )
            entry = act(account, payload, entry)
        } finally {
            log?.add(entry)
        }
    }

    /** The push, if it's one for this login. Else [refuse] hears why not. */
    private fun read(data: Map<String, String>, account: Account, refuse: (PushEntry.What) -> Unit): PushPayload? {
        // The old unencrypted format, sent alongside.
        val encrypted = data["encrypted_data"] ?: return null.also { refuse(PushEntry.What.OLD_FORMAT) }
        val push = account.push ?: return null.also { refuse(PushEntry.What.NOT_REGISTERED) }
        // Meant for an earlier login.
        if (data["push_key_id"]?.toLongOrNull() != push.keyId) return null.also { refuse(PushEntry.What.OTHER_LOGIN) }

        val plaintext = PushCrypto.decrypt(Base64.decode(push.key), Base64.decode(encrypted))
        val payload = ZulipJson.decodeFromString<PushPayload>(plaintext.decodeToString())
        if (payload.userId == account.userId && isSameOrigin(payload.realmUrl, account.realmUrl)) return payload
        return null.also { refuse(PushEntry.What.OTHER_LOGIN) }
    }

    /** Does what [payload] asks for. Returns [entry] with what came of it. */
    private suspend fun act(account: Account, payload: PushPayload, entry: PushEntry): PushEntry = when (payload.type) {
        "message" -> if (openConversation.isShowing(payload.conversation)) {
            entry.copy(what = PushEntry.What.HIDDEN_CONVERSATION_OPEN)
        } else {
            val posted = notifications.show(payload) { flags?.reason(account, payload) ?: NotificationReason.of(payload) }
            entry.copy(what = if (log?.isOn == true) outcome(posted) else PushEntry.What.SHOWN)
        }

        "remove" -> {
            val count = notifications.clear(payload.messageIds)
            entry.copy(what = if (count > 0) PushEntry.What.REMOVED else PushEntry.What.NOTHING_TO_REMOVE, count = count)
        }

        "test" -> {
            notifications.showTest()
            entry.copy(what = if (log?.isOn == true) outcome(Posted(NotificationReason.DIRECT_MESSAGE)) else PushEntry.What.SHOWN)
        }

        else -> entry.copy(what = PushEntry.What.UNKNOWN_KIND)
    }

    private fun outcome(posted: Posted?) = when {
        posted == null -> PushEntry.What.DUPLICATE
        !notifications.areAllowed() -> PushEntry.What.BLOCKED_BY_ANDROID
        notifications.isOff(posted.reason) -> PushEntry.What.CHANNEL_OFF
        posted.isSilent -> PushEntry.What.SHOWN_QUIETLY
        else -> PushEntry.What.SHOWN
    }
}
