package dev.ondt.zulix.push

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.data.TwoAccounts
import dev.ondt.zulix.data.TwoAccounts.acme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidNamesTest {
    private val conversations = listOf(
        Conversation.Topic(7, "lunch"),
        Conversation.Topic(7, "test"),
        Conversation.Direct.of(listOf(8), 5),
        Conversation.Direct.of(listOf(8, 9), 5),
    )

    private fun AndroidNames.all() = listOf(account, serverTest, summary, channelShortcut(7)) +
        NotificationReason.entries.map(::channel) + conversations.map(::tag) + conversations.map(::testTag)

    @Test fun `no two things have the same name, in any account`() {
        val names = TwoAccounts.all.flatMap { AndroidNames(it.key).all() }
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun `an account knows its own from the others'`() {
        for (account in TwoAccounts.all) {
            val own = AndroidNames(account.key)
            for (other in TwoAccounts.all) {
                val names = AndroidNames(other.key)
                for (name in conversations.map(names::tag) + conversations.map(names::testTag)) {
                    assertEquals(account == other, own.isOwn(name))
                }
            }
            assertFalse(own.isOwn("topic:7:lunch"))
            assertFalse(own.isOwn(null))
        }
    }

    @Test fun `a name stays the same while the login changes`() {
        val renewed = acme.copy(apiKey = "new-key", email = "new@example.com", realmName = "Acme", push = null)
        assertEquals(AndroidNames(acme.key).all(), AndroidNames(renewed.key).all())
    }

    @Test fun `a channel's name says what it's for`() {
        for (account in TwoAccounts.all) {
            for (reason in NotificationReason.entries) assertEquals(reason, NotificationReason.of(AndroidNames(account.key).channel(reason)))
        }
    }

    @Test fun `they don't show the server's address`() = assertTrue(TwoAccounts.all.flatMap { AndroidNames(it.key).all() }.none { "example" in it })
}
