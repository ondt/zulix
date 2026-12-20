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
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds

/**
 * The conversation on screen right now. It needs no notifications. Set by its feed while
 * resumed, so it's null whenever the app is in the background or the screen is off.
 */
@Singleton
class OpenConversation(private val isAppInFront: () -> Boolean) {
    @Inject constructor() : this({
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow.value.isAtLeast(Lifecycle.State.RESUMED)
    })

    val current = MutableStateFlow<Conversation?>(null)

    /** Checks that the app is in front too, so a stale value can never hold back a notification. */
    fun isShowing(conversation: Conversation): Boolean = current.value == conversation && isAppInFront()
}

/**
 * Zulip's push doesn't say why it came. For a channel message, the message's flags tell a
 * mention of you or of everyone from the rest. A followed topic can't be told from a channel
 * with notifications on without the whole account state, so those share a channel.
 */
class MessageFlagsLookup @Inject constructor(private val httpClient: HttpClient) {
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
        return when {
            "mentioned" in flags -> NotificationReason.MENTION
            flags.any { it in WILDCARD_FLAGS } -> NotificationReason.WILDCARD_MENTION
            else -> NotificationReason.CHANNEL
        }
    }

    private companion object {
        val WILDCARD_FLAGS = setOf("stream_wildcard_mentioned", "topic_wildcard_mentioned", "wildcard_mentioned")
    }
}

class PushReceiver @Inject constructor(
    private val accounts: AccountStore,
    private val notifications: MessageNotifications,
    private val openConversation: OpenConversation,
    /** Without it, only what the push says picks the channel. */
    private val flags: MessageFlagsLookup? = null,
) {
    suspend fun receive(data: Map<String, String>) {
        val encrypted = data["encrypted_data"] ?: return // the old unencrypted format, sent alongside
        val account = accounts.account() ?: return
        val push = account.push ?: return
        if (data["push_key_id"]?.toLongOrNull() != push.keyId) return // meant for an earlier login

        val plaintext = PushCrypto.decrypt(Base64.decode(push.key), Base64.decode(encrypted))
        val payload = ZulipJson.decodeFromString<PushPayload>(plaintext.decodeToString())
        if (payload.userId != account.userId || !isSameOrigin(payload.realmUrl, account.realmUrl)) return

        when (payload.type) {
            "message" -> if (!openConversation.isShowing(payload.conversation)) {
                notifications.show(payload) { flags?.reason(account, payload) ?: NotificationReason.of(payload) }
            }

            "remove" -> notifications.clear(payload.messageIds)

            "test" -> notifications.showTest()
        }
    }
}
