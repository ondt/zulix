package dev.ondt.zulip.push

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.datastore.core.DataStore
import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import com.goterl.lazysodium.interfaces.Box
import dev.ondt.zulip.core.api.zulipHttpClient
import dev.ondt.zulip.core.model.Conversation
import dev.ondt.zulip.data.Account
import dev.ondt.zulip.data.AccountStore
import dev.ondt.zulip.data.StoredState
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.http.parseUrlEncodedParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.io.encoding.Base64

/** Plays the server and bouncer with their real cryptography. Nothing here contacts Google. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PushTest {
    private val app = RuntimeEnvironment.getApplication()
    private val sodium = LazySodiumJava(SodiumJava())
    private val bouncerPublic = ByteArray(Box.PUBLICKEYBYTES)
    private val bouncerSecret = ByteArray(Box.SECRETKEYBYTES)
    private val realm = "https://chat.example.com"
    private val accounts = AccountStore(MemoryStore())
    private val notifications = MessageNotifications(app)
    private val openConversation = OpenConversation()
    private val receiver = PushReceiver(accounts, notifications, openConversation)
    private val shown get() = app.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    private class MemoryStore : DataStore<StoredState> {
        override val data = MutableStateFlow(StoredState())
        override suspend fun updateData(transform: suspend (StoredState) -> StoredState) =
            transform(data.value).also { data.value = it }
    }

    private class FakeTokens(var token: String) : PushTokenSource {
        override suspend fun token() = token
        override suspend fun delete() { token = "" }
    }

    /** The server's record of this phone. */
    private var deviceCount = 0
    private var registered: Map<String, String>? = null
    private var confirms = true

    private val client = zulipHttpClient(MockEngine { request ->
        val params = request.body.toByteArray().decodeToString().parseUrlEncodedParameters()
            .entries().associate { it.key to it.value.first() }
        val body = when (request.url.encodedPath.removePrefix("/api/v1/")) {
            "register_client_device" -> """{"device_id":${++deviceCount}}"""
            "mobile_push/register" -> { registered = params; "{}" }
            "register" -> registered.let { r ->
                val status = when {
                    r == null -> """{"push_token_id":null,"pending_push_token_id":null}"""
                    confirms -> """{"push_token_id":"${r["token_id"]}","pending_push_token_id":null,"push_registration_error_code":null}"""
                    else -> """{"push_token_id":null,"pending_push_token_id":"${r["token_id"]}","push_registration_error_code":"INVALID_BOUNCER_PUBLIC_KEY"}"""
                }
                """{"queue_id":"q","devices":{"1":$status}}"""
            }
            else -> "{}"
        }
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }, "test")

    @Before fun setUp() {
        PushCrypto.sodium = { sodium }
        sodium.cryptoBoxKeypair(bouncerPublic, bouncerSecret)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.createChannel()
    }

    private fun registrar(tokens: PushTokenSource) = PushRegistrar(app, accounts, client, tokens)
        .apply { bouncerPublicKey = Base64.encode(bouncerPublic) }

    private suspend fun logIn() = accounts.setAccount(Account(realm, "Example", "me@example.com", "k", 5))

    private fun openRegistration(): Map<String, String> {
        val sealed = Base64.decode(registered!!.getValue("encrypted_push_registration"))
        val plain = ByteArray(sealed.size - 48)
        assertTrue(sodium.cryptoBoxSealOpen(plain, sealed, sealed.size.toLong(), bouncerPublic, bouncerSecret))
        return Json.parseToJsonElement(plain.decodeToString()).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    private suspend fun push(payload: String, userId: Int = 5): Map<String, String> {
        val push = accounts.account()!!.push!!
        val text = payload.replaceFirst("{", """{"realm_url":"$realm","realm_name":"Example","user_id":$userId,""").encodeToByteArray()
        val nonce = ByteArray(24) { it.toByte() }
        val box = ByteArray(text.size + 16)
        sodium.cryptoSecretBoxEasy(box, text, text.size.toLong(), nonce, Base64.decode(push.key).copyOfRange(1, 33))
        return mapOf("push_key_id" to "${push.keyId}", "encrypted_data" to Base64.encode(nonce + box))
    }

    private suspend fun message(id: Long, text: String, topic: String = "lunch") = push(
        """{"type":"message","message_id":$id,"time":1700000000,"content":"$text","sender_id":8,"sender_full_name":"Aaron",
        "recipient_type":"channel","channel_id":7,"channel_name":"design","topic":"$topic"}""")

    private suspend fun registeredReceiver() { logIn(); registrar(FakeTokens("token-1")).register() }

    @Test fun registersATokenOnlyTheBouncerCanRead() = runTest {
        logIn()
        registrar(FakeTokens("token-1")).register()
        val registration = openRegistration()
        assertEquals(listOf("fcm", "token-1"), listOf(registration["token_kind"], registration["token"]))
        assertEquals(setOf("token_kind", "token", "timestamp"), registration.keys)
        val push = accounts.account()!!.push!!
        assertEquals(registered!!["token_id"], push.confirmedTokenId)
        assertEquals(33, Base64.decode(registered!!.getValue("push_key")).size)
    }

    @Test fun registersAgainOnlyWhenTheTokenChanges() = runTest {
        logIn()
        val tokens = FakeTokens("token-1")
        registrar(tokens).register()
        val keyId = registered!!["push_key_id"]
        registered = registered!! + ("marker" to "untouched")
        registrar(tokens).register()
        assertEquals("untouched", registered!!["marker"])
        tokens.token = "token-2"
        registrar(tokens).register()
        assertEquals("token-2", openRegistration()["token"])
        assertEquals(keyId, registered!!["push_key_id"])
        assertEquals(1, deviceCount)
    }

    @Test fun explainsARotatedBouncerKey() = runTest {
        logIn()
        confirms = false
        val failure = runCatching { registrar(FakeTokens("token-1")).register() }.exceptionOrNull()
        assertTrue(failure is PushUnavailableException)
        assertEquals(failure!!.message, accounts.account()!!.push!!.error)
    }

    @Test fun groupsMessagesByConversation() = runTest {
        registeredReceiver()
        receiver.receive(message(1, "Pizza?"))
        receiver.receive(message(2, "Or sushi?"))
        receiver.receive(message(2, "Or sushi?")) // Google may deliver twice
        receiver.receive(message(3, "Other topic", topic = "dinner"))
        assertEquals(2, shown.size)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            shown.single { it.tag == "topic:7:lunch" }.notification)!!
        assertEquals(listOf("Pizza?", "Or sushi?"), style.messages.map { it.text.toString() })
        assertEquals("#design > lunch", style.conversationTitle.toString())
    }

    @Test fun clearsWhatYouReadElsewhere() = runTest {
        registeredReceiver()
        receiver.receive(message(1, "one")); receiver.receive(message(2, "two"))
        receiver.receive(push("""{"type":"remove","message_ids":[1]}"""))
        val left = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown.single().notification)!!
        assertEquals(listOf("two"), left.messages.map { it.text.toString() })
        receiver.receive(push("""{"type":"remove","message_ids":[2]}"""))
        assertEquals(emptyList<Any>(), shown)
    }

    @Test fun tappingOpensTheConversation() = runTest {
        registeredReceiver()
        receiver.receive(push("""{"type":"message","message_id":4,"time":1,"content":"hi","sender_id":8,"sender_full_name":"Aaron",
            "recipient_type":"direct","recipient_user_ids":[5,8]}"""))
        val intent: Intent = shadowOf(shown.single().notification.contentIntent).savedIntent
        assertEquals(Conversation.Direct.of(listOf(8), 5), MessageNotifications.conversation(intent))
    }

    @Test fun staysQuietForTheConversationOnScreen() = runTest {
        registeredReceiver()
        openConversation.current.value = Conversation.Topic(7, "Lunch")
        receiver.receive(message(1, "seen already"))
        assertEquals(emptyList<Any>(), shown)
    }

    @Test fun refusesPushesThatArentForThisLogin() = runTest {
        registeredReceiver()
        receiver.receive(push("""{"type":"test"}""", userId = 6))
        receiver.receive(message(1, "x") + ("push_key_id" to "1"))
        assertEquals(emptyList<Any>(), shown)
        val tampered = message(1, "x").toMutableMap()
        val bytes = Base64.decode(tampered.getValue("encrypted_data")).also { it[50] = (it[50] + 1).toByte() }
        tampered["encrypted_data"] = Base64.encode(bytes)
        assertTrue(runCatching { receiver.receive(tampered) }.isFailure)
        assertEquals(emptyList<Any>(), shown)
    }

    @Test fun secretsStayOutOfLogs() = runTest {
        registeredReceiver()
        val account = accounts.account()!!
        assertFalse(account.push!!.key in account.toString() || account.push!!.key in account.push.toString())
        assertNull(Regex("apiKey").find(account.toString()))
    }

    @Test fun theRealBouncerKeyIsValid() {
        assertEquals(32, Base64.decode(PushConfig.BOUNCER_PUBLIC_KEY).size)
        assertThrows(IllegalArgumentException::class.java) { PushCrypto.decrypt(ByteArray(33), ByteArray(60)) }
    }
}
