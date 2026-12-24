package dev.ondt.zulix.push

import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.TwoAccounts
import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import dev.ondt.zulix.data.debug.PushEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.io.encoding.Base64

class ReadPushTest {
    /** The key is the first byte, in place of encryption. */
    private fun decrypt(key: ByteArray, encrypted: ByteArray): ByteArray {
        check(key.contentEquals(encrypted.copyOf(1))) { "Wrong key" }
        return encrypted.copyOfRange(1, encrypted.size)
    }

    /** As the server of [from] sends it, about [to]. */
    private fun push(from: Account, to: Account = from) = mapOf(
        "push_key_id" to "${from.push!!.keyId}",
        "encrypted_data" to Base64.encode(
            Base64.decode(from.push.key) +
                """{"type":"message","realm_url":"${to.realmUrl}","user_id":${to.userId},"message_id":10,"recipient_user_ids":[5,8]}"""
                    .encodeToByteArray(),
        ),
    )

    private val refused = mutableListOf<PushEntry.What>()
    private fun read(data: Map<String, String>, accounts: List<Account> = TwoAccounts.all) = readPush(data, accounts, ::decrypt) { refused += it }?.first

    @Test fun `a push finds its account, whichever comes first`() {
        for (accounts in listOf(TwoAccounts.all, TwoAccounts.all.reversed())) {
            for (account in accounts) assertEquals(account, read(push(account), accounts))
        }
    }

    @Test fun `one for no account is dropped`() {
        assertNull(read(push(greenhouse), listOf(acme, onCall)))
        assertNull(read(mapOf("push_key_id" to "7", "encrypted_data" to "AAAA")))
        assertNull(read(mapOf("encrypted_data" to "AAAA")))
        assertEquals(List(3) { PushEntry.What.OTHER_LOGIN }, refused)
    }

    @Test fun `one that says another account inside is dropped`() {
        assertNull(read(push(from = acme, to = greenhouse)))
        assertNull(read(push(from = acme, to = onCall)))
        assertEquals(List(2) { PushEntry.What.OTHER_LOGIN }, refused)
    }
}
