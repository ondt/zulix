package dev.ondt.zulix.push

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.data.AccountStore
import kotlinx.coroutines.flow.MutableStateFlow
import dev.ondt.zulix.core.model.Conversation
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64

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

class PushReceiver @Inject constructor(
    private val accounts: AccountStore,
    private val notifications: MessageNotifications,
    private val openConversation: OpenConversation,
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
            "message" -> if (!openConversation.isShowing(payload.conversation)) notifications.show(payload)
            "remove" -> notifications.clear(payload.messageIds)
            "test" -> notifications.showTest()
        }
    }
}
