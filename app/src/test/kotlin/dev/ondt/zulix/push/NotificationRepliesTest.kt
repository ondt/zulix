package dev.ondt.zulix.push

import dev.ondt.zulix.core.clientFor
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.SessionsWorld
import dev.ondt.zulix.data.TwoAccounts
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationRepliesTest {
    @get:Rule val folder = TemporaryFolder()
    private val lunch = Conversation.Topic(7, "lunch")

    /** Every account's notification of a conversation shows messages 1 and 2. */
    private class Notifications : RepliedTo {
        val replies = ArrayList<Triple<AccountKey, String, Boolean>>()
        override fun shownMessageIds(account: AccountKey, conversation: Conversation) = listOf(1L, 2L)
        override suspend fun showReply(owner: ShortcutOwner, conversation: Conversation, text: String, isSent: Boolean) {
            replies += Triple(owner.account, text, isSent)
        }
        override fun close(owner: ShortcutOwner, conversation: Conversation) = Unit
    }

    private inner class World(test: TestScope, vararg accounts: Account) {
        val sessions = SessionsWorld(test, folder.newFolder(), *accounts)
        val notifications = Notifications()

        suspend fun reply(account: Account) {
            // As on the phone, one client talks to all servers. The two accounts on one server are told apart by their login.
            val client = clientFor(sessions.dispatcher, sessions.servers.getValue(account))
            NotificationReplies(sessions.store, client, notifications) { sessions.sessions }.send(ShortcutOwner(account), lunch, "Soup")
        }

        fun sent(account: Account) = sessions.requests(account).count { it == "POST messages" }
        fun markedRead(account: Account) = sessions.servers.getValue(account).requests.filter { it.first.startsWith("POST messages/flags") }
    }

    private fun world(vararg accounts: Account, test: suspend TestScope.(World) -> Unit) = runTest {
        val world = World(this, *accounts)
        runCurrent()
        test(world)
    }

    private fun assertOnly(world: World, account: Account) {
        for (each in TwoAccounts.all) {
            assertEquals(if (each == account) 1 else 0, world.sent(each))
            assertEquals(each == account, world.markedRead(each).isNotEmpty())
        }
        val server = world.sessions.servers.getValue(account)
        assertEquals(setOf<String?>(Credentials.basic(account.email, account.apiKey)), server.logins.toSet())
        assertEquals("[1,2]", world.markedRead(account).first().second["messages"])
        assertEquals(listOf(Triple(account.key, "Soup", true)), world.notifications.replies)
    }

    @Test fun `a reply goes to its own account while another is open`() = world(acme, greenhouse, onCall) { world ->
        world.sessions.show(acme)
        advanceTimeBy(3.seconds)
        world.reply(greenhouse)
        assertEquals(0, world.sent(acme))
        assertTrue(world.markedRead(acme).isEmpty())
        assertEquals(1, world.sent(greenhouse))
        assertTrue(world.markedRead(greenhouse).isNotEmpty())
        assertEquals(0, world.sessions.connections(greenhouse))
    }

    @Test fun `a reply goes out with the login it belongs to`() {
        for (account in TwoAccounts.all) {
            world(acme, greenhouse, onCall) { world ->
                world.reply(account)
                assertOnly(world, account)
            }
        }
    }

    @Test fun `without its login a reply isn't sent, and says so`() = world(acme, greenhouse) { world ->
        world.sessions.show(acme)
        advanceTimeBy(3.seconds)
        world.sessions.store.end(greenhouse)
        runCurrent()
        // One logged out by the server, and one that isn't there, whose server has another account.
        world.reply(greenhouse)
        world.reply(onCall)
        for (account in TwoAccounts.all) {
            assertEquals(0, world.sent(account))
            assertTrue(world.markedRead(account).isEmpty())
        }
        assertEquals(listOf(Triple(greenhouse.key, "Soup", false), Triple(onCall.key, "Soup", false)), world.notifications.replies)
    }
}
