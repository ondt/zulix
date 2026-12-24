package dev.ondt.zulix.push

import android.Manifest
import android.app.NotificationManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.datastore.core.DataStore
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.Box
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.core.api.zulipHttpClient
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.StoredState
import dev.ondt.zulix.ui.theme.DarkColors
import dev.ondt.zulix.ui.theme.LightColors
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
import org.junit.Rule
import org.junit.Test
import kotlin.io.encoding.Base64

/** Plays the server and bouncer with their real cryptography. Nothing here contacts Google. */
class PushTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val sodium = LazySodiumAndroid(SodiumAndroid())
    private val bouncerPublic = ByteArray(Box.PUBLICKEYBYTES)
    private val bouncerSecret = ByteArray(Box.SECRETKEYBYTES)
    private val realm = "https://chat.example.com"

    /** Newer Android versions drop notifications for messages from weeks ago. */
    private val now = System.currentTimeMillis() / 1000
    private val names = AndroidNames(AccountKey(realm, 5))
    private val accounts = AccountStore(MemoryStore())
    private val notifications = MessageNotifications(app)
    private var isAppInFront = true
    private val openConversation = OpenConversation { isAppInFront }
    private val receiver = PushReceiver(accounts, notifications, openConversation)
    private val shown get() = app.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    /** Android shows and removes notifications in its own time. */
    private fun waitForShown(condition: List<StatusBarNotification>.() -> Boolean): List<StatusBarNotification> {
        val end = System.nanoTime() + 30_000_000_000
        while (!shown.condition() && System.nanoTime() < end) Thread.sleep(50)
        return shown.also { check(it.condition()) { "Showing $it" } }
    }
    private fun StatusBarNotification.texts() = NotificationCompat.MessagingStyle
        .extractMessagingStyleFromNotification(notification)?.messages?.map { it.text.toString() }
    private fun assertStaysEmpty() {
        Thread.sleep(1500)
        assertEquals(emptyList<Any>(), shown)
    }

    private class MemoryStore : DataStore<StoredState> {
        override val data = MutableStateFlow(StoredState())
        override suspend fun updateData(transform: suspend (StoredState) -> StoredState) = transform(data.value).also { data.value = it }
    }

    private class FakeTokens(var token: String) : PushTokenSource {
        override suspend fun token() = token
        override suspend fun delete() {
            token = ""
        }
    }

    /** The server's record of this phone. */
    private var deviceCount = 0
    private var registered: Map<String, String>? = null
    private var confirms = true

    private val client = zulipHttpClient(
        MockEngine { request ->
            val params = request.body.toByteArray().decodeToString().parseUrlEncodedParameters()
                .entries().associate { it.key to it.value.first() }
            val body = when (request.url.encodedPath.removePrefix("/api/v1/")) {
                "register_client_device" -> """{"device_id":${++deviceCount}}"""

                "mobile_push/register" -> {
                    registered = params
                    "{}"
                }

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
        },
        "test",
    )

    @Before fun setUp() {
        sodium.cryptoBoxKeypair(bouncerPublic, bouncerSecret)
        notifications.follow(emptyList())
        waitForShown { isEmpty() }
        // Android drops updates of notifications while an app posts more than a few in a second, as these tests together would.
        Thread.sleep(1500)
    }

    private fun registrar(tokens: PushTokenSource) = PushRegistrar(app, accounts, client, tokens)
        .apply { bouncerPublicKey = Base64.encode(bouncerPublic) }

    private suspend fun logIn() {
        accounts.add(Account(realm, "me@example.com", "k", 5))
        notifications.follow(accounts.all()) // as the app does
    }

    private fun openRegistration(): Map<String, String> {
        val sealed = Base64.decode(registered!!.getValue("encrypted_push_registration"))
        val plain = ByteArray(sealed.size - 48)
        assertTrue(sodium.cryptoBoxSealOpen(plain, sealed, sealed.size.toLong(), bouncerPublic, bouncerSecret))
        return Json.parseToJsonElement(plain.decodeToString()).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    private suspend fun push(payload: String, userId: Int = 5): Map<String, String> {
        val push = accounts.open()!!.push!!
        val text = payload.replaceFirst("{", """{"realm_url":"$realm","realm_name":"Example","user_id":$userId,""").encodeToByteArray()
        val nonce = ByteArray(24) { it.toByte() }
        val box = ByteArray(text.size + 16)
        sodium.cryptoSecretBoxEasy(box, text, text.size.toLong(), nonce, Base64.decode(push.key).copyOfRange(1, 33))
        return mapOf("push_key_id" to "${push.keyId}", "encrypted_data" to Base64.encode(nonce + box))
    }

    private suspend fun message(id: Long, text: String, topic: String = "lunch") = push(
        """{"type":"message","message_id":$id,"time":$now,"content":"$text","sender_id":8,"sender_full_name":"Aaron",
        "recipient_type":"channel","channel_id":7,"channel_name":"design","topic":"$topic"}""",
    )

    private suspend fun registeredReceiver() {
        logIn()
        registrar(FakeTokens("token-1")).registerAll()
    }

    @Test fun registersATokenOnlyTheBouncerCanRead() = runTest {
        logIn()
        registrar(FakeTokens("token-1")).registerAll()
        val registration = openRegistration()
        assertEquals(listOf("fcm", "token-1"), listOf(registration["token_kind"], registration["token"]))
        assertEquals(setOf("token_kind", "token", "timestamp"), registration.keys)
        val push = accounts.open()!!.push!!
        assertEquals(registered!!["token_id"], push.confirmedTokenId)
        assertEquals(33, Base64.decode(registered!!.getValue("push_key")).size)
    }

    @Test fun registersAgainOnlyWhenTheTokenChanges() = runTest {
        logIn()
        val tokens = FakeTokens("token-1")
        registrar(tokens).registerAll()
        val keyId = registered!!["push_key_id"]
        registered = registered!! + ("marker" to "untouched")
        registrar(tokens).registerAll()
        assertEquals("untouched", registered!!["marker"])
        tokens.token = "token-2"
        registrar(tokens).registerAll()
        assertEquals("token-2", openRegistration()["token"])
        assertEquals(keyId, registered!!["push_key_id"])
        assertEquals(1, deviceCount)
    }

    @Test fun explainsARotatedBouncerKey() = runTest {
        logIn()
        confirms = false
        val failure = runCatching { registrar(FakeTokens("token-1")).registerAll() }.exceptionOrNull()
        assertTrue(failure is PushUnavailableException)
        assertEquals(failure!!.message, accounts.open()!!.push!!.error)
    }

    @Test fun groupsMessagesByConversation() = runTest {
        registeredReceiver()
        receiver.receive(message(1, "Pizza?"))
        receiver.receive(message(2, "Or sushi?"))
        receiver.receive(message(2, "Or sushi?")) // Google may deliver twice
        receiver.receive(message(3, "Other topic", topic = "dinner"))
        val lunch = waitForShown { size == 2 && any { it.texts() == listOf("Pizza?", "Or sushi?") } }.single { it.tag == names.tag(Conversation.Topic(7, "lunch")) }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(lunch.notification)!!
        assertEquals("#design > lunch", style.conversationTitle.toString())
    }

    /** The color of the circle around the large icon's symbol, or null without a large icon. */
    private fun StatusBarNotification.largeIconColor(): Int? = notification.getLargeIcon()?.let { icon ->
        val drawable = icon.loadDrawable(app)!!
        val bitmap = drawable.toBitmap()
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0)) // round
        bitmap.getPixel(bitmap.width / 2, 4)
    }

    @Test fun theLargeIconTellsGroupsFromPeople() = runTest {
        registeredReceiver()
        fun direct(id: Long, people: String) = """{"type":"message","message_id":$id,"time":$now,"content":"m$id","sender_id":8,
            "sender_full_name":"Aaron","recipient_type":"direct","recipient_user_ids":[$people]}"""
        val dark = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val colors = if (dark) DarkColors else LightColors
        val group = colors.iconShade(colors.dmPartnersIcon).toArgb()
        val channel = colors.recipientBar("#c2c2c2").toArgb() // no saved look for it here
        receiver.receive(push(direct(1, "5,8")))
        assertNull(waitForShown { size == 1 }.single().largeIconColor()) // a person, here without a picture
        receiver.receive(push(direct(2, "5,8,9")))
        receiver.receive(message(3, "one"))
        receiver.receive(message(4, "two"))
        val shown = waitForShown { size == 3 && any { it.texts() == listOf("one", "two") } }
        assertEquals(group, shown.single { it.tag == names.tag(Conversation.Direct.of(listOf(8, 9), 5)) }.largeIconColor())
        assertEquals(channel, shown.single { it.tag == names.tag(Conversation.Topic(7, "lunch")) }.largeIconColor())
        receiver.receive(push("""{"type":"remove","message_ids":[3]}"""))
        val rebuilt = waitForShown { any { it.texts() == listOf("two") } }.single { it.tag == names.tag(Conversation.Topic(7, "lunch")) }
        assertEquals(channel, rebuilt.largeIconColor())
    }

    @Test fun clearsWhatYouReadElsewhere() = runTest {
        registeredReceiver()
        receiver.receive(message(1, "one"))
        receiver.receive(message(2, "two"))
        waitForShown { singleOrNull()?.texts() == listOf("one", "two") }
        receiver.receive(push("""{"type":"remove","message_ids":[1]}"""))
        waitForShown { singleOrNull()?.texts() == listOf("two") }
        receiver.receive(push("""{"type":"remove","message_ids":[2]}"""))
        waitForShown { isEmpty() }
    }

    /** Two organizations have the same channels, topics and message numbers. */
    @Test fun keepsAccountsApart() = runTest {
        registeredReceiver()
        val other = Account("https://greenhouse.example.com", "me@example.com", "k2", 5)
        val lunch = Conversation.Topic(7, "lunch")
        accounts.add(other)
        notifications.follow(accounts.all())
        fun payload(text: String) = PushPayload(
            type = "message", realmUrl = realm, userId = 5, messageId = 1, time = now, content = text, senderId = 8,
            senderName = "Aaron", channelId = 7, channelName = "design", topic = "lunch",
        )
        for (account in accounts.all()) notifications.show(account, payload(account.apiKey))
        // Each has its message, and what holds its notifications together.
        waitForShown { size == 4 && map { it.notification.channelId }.toSet().size == 2 }
        notifications.clear(other, listOf(1L))
        assertEquals(setOf(names.tag(lunch), names.summary), waitForShown { size == 2 }.map { it.tag }.toSet())
        assertEquals(emptyList<Long>(), notifications.shownMessageIds(other.key, lunch))
        assertEquals(listOf(1L), notifications.shownMessageIds(AccountKey(realm, 5), lunch))
        notifications.follow(listOf(other))
        waitForShown { isEmpty() }
        val groups = app.getSystemService(NotificationManager::class.java).notificationChannelGroups.map { it.id }
        assertEquals(listOf(other.key.id), groups)
    }

    @Test fun logoutDuringAPushShowsNothing() = runTest {
        registeredReceiver()
        val account = accounts.all().single()
        val payload = PushPayload(
            type = "message", realmUrl = realm, userId = 5, messageId = 1, time = now, content = "hi", senderId = 8,
            senderName = "Aaron", channelId = 7, channelName = "design", topic = "lunch",
        )
        val posted = notifications.show(account, payload) {
            notifications.follow(emptyList())
            NotificationReason.CHANNEL
        }
        assertNull(posted)
        waitForShown { isEmpty() }
        assertEquals(emptyList<String>(), app.getSystemService(NotificationManager::class.java).notificationChannelGroups.map { it.id })
    }

    /** Really taps it, and reads the intent the app's activity got. */
    @Test fun tappingOpensTheConversation() = runTest {
        registeredReceiver()
        receiver.receive(
            push(
                """{"type":"message","message_id":4,"time":$now,"content":"hi","sender_id":8,"sender_full_name":"Aaron",
            "recipient_type":"direct","recipient_user_ids":[5,8]}""",
            ),
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(ZulixActivity::class.java.name, null, false)
        val notification = waitForShown { size == 1 }.single().notification
        instrumentation.uiAutomation.executeShellCommand("cmd statusbar expand-notifications").close()
        val shade = UiDevice.getInstance(instrumentation)
        val text = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)!!.messages.single().text!!
        shade.wait(Until.findObject(By.text(text.toString())), 60_000).click()
        val opened = instrumentation.waitForMonitorWithTimeout(monitor, 60_000)
        assertEquals(Conversation.Direct.of(listOf(8), 5), MessageNotifications.conversation(opened.intent))
        assertEquals(AccountKey(realm, 5), ShortcutOwner.of(opened.intent)?.account)
        opened.finish()
    }

    @Test fun staysQuietForTheConversationOnScreen() = runTest {
        registeredReceiver()
        openConversation.set(this, AccountKey(realm, 5), Conversation.Topic(7, "Lunch"))
        receiver.receive(message(1, "seen already"))
        assertStaysEmpty()
    }

    @Test fun notifiesInTheBackgroundEvenForTheLastConversationOnScreen() = runTest {
        registeredReceiver()
        openConversation.set(this, AccountKey(realm, 5), Conversation.Topic(7, "Lunch"))
        isAppInFront = false
        receiver.receive(message(1, "while away"))
        waitForShown { size == 1 }
    }

    @Test fun refusesPushesThatArentForThisLogin() = runTest {
        registeredReceiver()
        receiver.receive(push("""{"type":"test"}""", userId = 6))
        receiver.receive(message(1, "x") + ("push_key_id" to "1"))
        assertStaysEmpty()
        val tampered = message(1, "x").toMutableMap()
        val bytes = Base64.decode(tampered.getValue("encrypted_data")).also { it[50] = (it[50] + 1).toByte() }
        tampered["encrypted_data"] = Base64.encode(bytes)
        assertTrue(runCatching { receiver.receive(tampered) }.isFailure)
        assertStaysEmpty()
    }

    @Test fun secretsStayOutOfLogs() = runTest {
        registeredReceiver()
        val account = accounts.open()!!
        assertFalse(account.push!!.key in account.toString() || account.push!!.key in account.push.toString())
        assertNull(Regex("apiKey").find(account.toString()))
    }

    @Test fun theRealBouncerKeyIsValid() {
        assertEquals(32, Base64.decode(PushConfig.BOUNCER_PUBLIC_KEY).size)
        assertThrows(IllegalArgumentException::class.java) { PushCrypto.decrypt(ByteArray(33), ByteArray(60)) }
    }
}
