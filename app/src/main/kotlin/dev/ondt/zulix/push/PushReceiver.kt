package dev.ondt.zulix.push

import android.util.Log
import androidx.lifecycle.Lifecycle
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppLifecycle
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
        AppLifecycle.state.value.isAtLeast(Lifecycle.State.RESUMED)
    })

    /** By the feed that shows each. */
    private val shown = MutableStateFlow<Map<Any, Pair<AccountKey, Conversation>>>(emptyMap())

    /** What [feed] shows now, or null when it's off screen. */
    fun set(feed: Any, account: AccountKey, conversation: Conversation?) =
        shown.update { if (conversation == null) it - feed else it + (feed to (account to conversation)) }

    /** Checks that the app is in front too, so a stale value can never hold back a notification. */
    fun isShowing(account: AccountKey, conversation: Conversation): Boolean =
        (account to conversation) in shown.value.values && isAppInFront()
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
        val all = accounts.all().ifEmpty { return }
        // Filled in as more is known.
        var entry = PushEntry(
            System.currentTimeMillis(),
            PushEntry.What.UNREADABLE,
            googleAt = delivery.googleAt,
            wasLowered = delivery.wasLowered,
        )
        try {
            val (account, payload) = readPush(data, all) { entry = entry.copy(what = it) } ?: return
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

    /** Does what [payload] asks for. Returns [entry] with what came of it. */
    private suspend fun act(account: Account, payload: PushPayload, entry: PushEntry): PushEntry = when (payload.type) {
        "message" -> if (openConversation.isShowing(account.key, payload.conversation)) {
            entry.copy(what = PushEntry.What.HIDDEN_CONVERSATION_OPEN)
        } else {
            var reason: NotificationReason? = null
            val posted = notifications.show(account, payload) {
                (flags?.reason(account, payload) ?: NotificationReason.of(payload)).also { reason = it }
            }
            if (reason != null && reason != NotificationReason.CHANNEL) payload.messageId?.let { accounts.addNews(account, it) }
            entry.copy(what = if (log?.isOn == true) outcome(account, posted) else PushEntry.What.SHOWN)
        }

        "remove" -> {
            val count = notifications.clear(account, payload.messageIds)
            accounts.dropNews(account, payload.messageIds)
            entry.copy(what = if (count > 0) PushEntry.What.REMOVED else PushEntry.What.NOTHING_TO_REMOVE, count = count)
        }

        "test" -> {
            notifications.showTest(account)
            entry.copy(what = if (log?.isOn == true) outcome(account, Posted(NotificationReason.DIRECT_MESSAGE)) else PushEntry.What.SHOWN)
        }

        else -> entry.copy(what = PushEntry.What.UNKNOWN_KIND)
    }

    private fun outcome(account: Account, posted: Posted?) = when {
        posted == null -> PushEntry.What.DUPLICATE
        !notifications.areAllowed() -> PushEntry.What.BLOCKED_BY_ANDROID
        notifications.isOff(account.key, posted.reason) -> PushEntry.What.CHANNEL_OFF
        posted.isSilent -> PushEntry.What.SHOWN_QUIETLY
        else -> PushEntry.What.SHOWN
    }
}

/**
 * The push in [data] and the one of [accounts] it's for. Outside, a push only names the key it's encrypted with, which
 * this phone made up for one account; inside, it says the account too. Null if it isn't surely for one of them, and
 * [refuse] hears why.
 */
internal fun readPush(
    data: Map<String, String>,
    accounts: List<Account>,
    decrypt: (key: ByteArray, encrypted: ByteArray) -> ByteArray = PushCrypto::decrypt,
    refuse: (PushEntry.What) -> Unit = {},
): Pair<Account, PushPayload>? {
    // The old unencrypted format, sent alongside.
    val encrypted = data["encrypted_data"] ?: return null.also { refuse(PushEntry.What.OLD_FORMAT) }
    val registered = accounts.filter { it.push != null }.ifEmpty { return null.also { refuse(PushEntry.What.NOT_REGISTERED) } }
    val keyId = data["push_key_id"]?.toLongOrNull()
    // One for none of them is meant for an earlier login.
    val account = registered.find { it.push?.keyId == keyId } ?: return null.also { refuse(PushEntry.What.OTHER_LOGIN) }
    val plaintext = decrypt(Base64.decode(account.push!!.key), Base64.decode(encrypted))
    val payload = ZulipJson.decodeFromString<PushPayload>(plaintext.decodeToString())
    if (payload.userId == account.userId && isSameOrigin(payload.realmUrl, account.realmUrl)) return account to payload
    return null.also { refuse(PushEntry.What.OTHER_LOGIN) }
}
