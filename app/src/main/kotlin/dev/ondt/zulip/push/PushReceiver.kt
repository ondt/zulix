package dev.ondt.zulip.push

import dev.ondt.zulip.core.api.ZulipJson
import dev.ondt.zulip.core.content.isSameOrigin
import dev.ondt.zulip.data.AccountStore
import kotlinx.coroutines.flow.MutableStateFlow
import dev.ondt.zulip.core.model.Conversation
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64

/** The conversation on screen right now. It needs no notifications. */
@Singleton
class OpenConversation @Inject constructor() {
    val current = MutableStateFlow<Conversation?>(null)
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
            "message" -> if (openConversation.current.value != payload.conversation) notifications.show(payload)
            "remove" -> notifications.clear(payload.messageIds)
            "test" -> notifications.showTest()
        }
    }
}
