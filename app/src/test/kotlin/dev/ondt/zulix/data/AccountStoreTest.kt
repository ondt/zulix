package dev.ondt.zulix.data

import dev.ondt.zulix.data.TwoAccounts.acme
import dev.ondt.zulix.data.TwoAccounts.greenhouse
import dev.ondt.zulix.data.TwoAccounts.onCall
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountStoreTest {
    @Test fun `each account has names of its own`() {
        assertEquals(3, TwoAccounts.all.map { it.key.id }.toSet().size)
        assertEquals(3, TwoAccounts.all.map { it.key.name }.toSet().size)
    }

    @Test fun `an account is only found by its whole key`() = runTest {
        val store = accountStore(acme, onCall)
        assertEquals(acme, store.loggedIn(acme.key))
        assertEquals(onCall, store.loggedIn(onCall.key))
        // Not the open one in its place, though the number is the same.
        assertNull(store.loggedIn(greenhouse.key))
    }

    @Test fun `adding one opens it and leaves the others`() = runTest {
        val store = accountStore(acme)
        store.add(greenhouse.copy(push = null))
        assertEquals(greenhouse.key, store.open()?.key)
        assertEquals(acme, store.all().first())
    }

    @Test fun `logging in again renews the login in its place`() = runTest {
        val store = accountStore(acme, greenhouse)
        store.end(acme)
        assertNull(store.loggedIn(acme.key))
        assertTrue(store.open()!!.hasEnded)
        store.add(acme.copy(apiKey = "new-key", push = null))
        assertEquals("new-key", store.loggedIn(acme.key)?.apiKey)
        assertEquals(listOf(acme.key, greenhouse.key), store.all().map { it.key })
    }

    @Test fun `the end of an earlier login doesn't end the new one`() = runTest {
        val store = accountStore(acme.copy(apiKey = "new-key"))
        store.end(acme)
        assertEquals("new-key", store.loggedIn(acme.key)?.apiKey)
    }

    @Test fun `logging out of one leaves the others and opens the one used last`() = runTest {
        val store = accountStore(greenhouse.copy(openedAt = 3), onCall.copy(openedAt = 1), acme.copy(openedAt = 2))
        store.remove(greenhouse.key)
        assertEquals(acme.key, store.open()?.key)
        assertEquals(onCall.copy(openedAt = 1), store.loggedIn(onCall.key))
        store.remove(onCall.key)
        assertEquals(acme.key, store.open()?.key)
    }

    @Test fun `what's registered for one stays with it`() = runTest {
        val store = accountStore(acme, greenhouse, onCall)
        store.updatePush(greenhouse) { it?.copy(deviceId = 9) }
        assertEquals(listOf(1, 9, 1), store.all().map { it.push?.deviceId })
    }
}
