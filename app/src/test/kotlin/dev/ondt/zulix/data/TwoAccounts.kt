package dev.ondt.zulix.data

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64

/** Two organizations that number their people, channels and messages alike, and a second login in the first. */
object TwoAccounts {
    val acme = Account("https://acme.example.com", "alex@example.com", "acme-key", 5, push = push(1))
    val greenhouse = Account("https://greenhouse.example.com", "alex@example.com", "greenhouse-key", 5, push = push(2))
    val onCall = Account("https://acme.example.com", "oncall@example.com", "oncall-key", 6, push = push(3))
    val all = listOf(acme, greenhouse, onCall)

    private fun push(number: Int) = PushRegistration(deviceId = 1, keyId = 100L + number, key = Base64.encode(byteArrayOf(number.toByte())))
}

class MemoryStore<T>(value: T) : DataStore<T> {
    private val changing = Mutex()
    override val data = MutableStateFlow(value)
    override suspend fun updateData(transform: suspend (T) -> T) = changing.withLock { transform(data.value).also { data.value = it } }
}

/** With [accounts] logged in, the first of them open. */
fun accountStore(vararg accounts: Account) = AccountStore(savedState(*accounts))

fun savedState(vararg accounts: Account) = MemoryStore(StoredState(accounts.toList(), accounts.firstOrNull()?.key))
