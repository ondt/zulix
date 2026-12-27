package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.dataStoreFile
import dev.ondt.zulix.core.api.Credentials
import dev.ondt.zulix.core.api.ZulipException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class StoredState(
    /** In the order they were added. */
    val accounts: List<Account> = emptyList(),
    /** The one that's open. One of [accounts], unless there are none. */
    val openKey: AccountKey? = null,
    val pendingLogin: PendingLogin? = null,
    /** Those you logged out of that still have something on the phone, in case the app ends before it's deleted. */
    val leaving: Set<AccountKey> = emptySet(),
) {
    val open: Account? get() = accounts.find { it.key == openKey }
}

/** What tells accounts apart. Compare it whole wherever something is sent. */
@Serializable
data class AccountKey(val realmUrl: String, val userId: Int) {
    /** For what the app keeps about the account by name. */
    val name get() = "$realmUrl $userId"

    /**
     * The same in short, showing neither the address nor the person. Organizations number their people, channels and
     * messages alike, so whatever outlives the open screens, or is told to Android, has this in its name.
     */
    @Transient val id: String = MessageDigest.getInstance("SHA-256")
        .digest(name.encodeToByteArray()).take(12).toByteArray().toHexString()

    override fun toString() = "AccountKey($id)"
}

@Serializable
data class Account(
    val realmUrl: String,
    val email: String,
    val apiKey: String,
    val userId: Int,
    /** What the organization is called, or empty until that's known. */
    val realmName: String = "",
    val push: PushRegistration? = null,
    /** When it was last opened, in milliseconds since 1970. */
    val openedAt: Long = 0,
    /** The server ended the login. What you wrote is still here, for when you log in again. */
    val hasEnded: Boolean = false,
    /** Why, once it [hasEnded]. */
    val ending: Ending = Ending.LOGIN,
    /**
     * The IDs of mentions and direct messages that aren't read. It's all that's known of an account that isn't open, as only
     * the open one is connected: what was unread when another one opened, and the pushes since. For the open one, it's only
     * the pushes, as its session may not have heard of those yet when another one opens.
     */
    val news: Set<Long> = emptySet(),
    /**
     * The addresses you asked to have instead of [email] and may not have confirmed yet, the last one at the end. Once you
     * confirm one, which can be in a browser, the server takes only that one with the key.
     */
    val requestedEmails: List<String> = emptyList(),
) {
    @Transient val key = AccountKey(realmUrl, userId)

    /** The organization's name, or null if it has none besides its address, or it isn't known yet. */
    val organizationName get() = organizationName(realmName, realmUrl)

    /** The organization's name, or its address if there's no other. */
    val organization get() = organizationName ?: serverAddress

    val credentials get() = Credentials(realmUrl, email, apiKey)

    /** What to call the server on screen. Not the organization's name, because that can be blank. */
    val serverAddress get() = realmUrl.removePrefix("https://").trimEnd('/')

    /** Keeps the key out of logs. */
    override fun toString() = "Account($realmUrl, user $userId)"
}

/** Why a server ended a login. */
enum class Ending {
    /** The API key or address doesn't work any more. */
    LOGIN,

    /** Nobody can log in until an administrator reactivates the account. */
    ACCOUNT_DEACTIVATED,

    /** Nobody can log in to the organization at all. */
    ORGANIZATION_DEACTIVATED,

    ;

    companion object {
        fun of(refusal: ZulipException) = when {
            refusal.isAccountDeactivated -> ACCOUNT_DEACTIVATED
            refusal.isOrganizationDeactivated -> ORGANIZATION_DEACTIVATED
            else -> LOGIN
        }
    }
}

/** What this device registered with the server for push notifications. */
@Serializable
data class PushRegistration(
    val deviceId: Int,
    val keyId: Long,
    /** Base64. The server encrypts every notification with it. */
    val key: String,
    /** Identifies the FCM token the bouncer confirmed, or null if it hasn't yet. */
    val confirmedTokenId: String? = null,
    val error: String? = null,
    /** When that was last confirmed, in milliseconds since 1970, or null if no version that kept it did. */
    val confirmedAt: Long? = null,
) {
    override fun toString() = "PushRegistration(device $deviceId)"
}

/** A browser login under way. Kept on disk because Android may stop the app meanwhile. */
@Serializable
data class PendingLogin(val realmUrl: String, val oneTimePad: String, val realmName: String = "")

/** Stores the accounts encrypted. Excluded from backups in the manifest. */
@Singleton
class AccountStore @Inject constructor(private val store: DataStore<StoredState>) {
    companion object {
        /** Where it's kept. */
        fun file(context: Context): File = context.dataStoreFile("account.bin")

        /** Each one costs a request once the login is refused. */
        private const val MOST_REQUESTED = 3
    }

    /** Held while the server is asked for another key, or whether a login still works. */
    private val changingLogin = Mutex()

    /** Those logged in and those whose login has ended, in the order they were added. */
    val all: Flow<List<Account>> = store.data.map { it.accounts }.distinctUntilChanged()

    val open: Flow<Account?> = store.data.map { it.open }.distinctUntilChanged()

    suspend fun all(): List<Account> = store.data.first().accounts

    suspend fun open(): Account? = store.data.first().open

    /** The account with this [key], if it's logged in. Never another one in its place. */
    suspend fun loggedIn(key: AccountKey): Account? = all().find { it.key == key && !it.hasEnded }

    /** Adds [account] and opens it. One that's there already gets the new login, in its old place. */
    suspend fun add(account: Account) {
        store.updateData { state ->
            val old = state.accounts.find { it.key == account.key }
            // The server gives every login of a person the same key, so what it knows of the phone still holds.
            val new =
                account.copy(push = old?.push.takeIf { old?.credentials == account.credentials }, openedAt = System.currentTimeMillis())
            val accounts = if (old == null) state.accounts + new else state.accounts.map { if (it.key == new.key) new else it }
            StoredState(accounts, new.key, leaving = state.leaving - new.key)
        }
    }

    /** Does nothing if there's no account with this [key]. */
    suspend fun open(key: AccountKey) {
        store.updateData { state ->
            if (state.openKey == key || state.accounts.none { it.key == key }) state else state.opening(key)
        }
    }

    private fun StoredState.opening(key: AccountKey?) = copy(
        accounts = accounts.map { if (it.key == key) it.copy(openedAt = System.currentTimeMillis()) else it },
        openKey = key,
    )

    suspend fun setRealmName(account: Account, name: String) = change(account) { it.copy(realmName = name) }

    /**
     * Has the server make another API key with [renew], which also makes it forget what it knew of the phone. The server
     * refuses the old key from then on, so [onRefused] waits until the new one is here.
     */
    suspend fun renewApiKey(account: Account, renew: suspend () -> String) = changingLogin.withLock {
        val apiKey = renew()
        // The address may have changed meanwhile.
        changeIf({ it.key == account.key && it.apiKey == account.apiKey }) { it.copy(apiKey = apiKey, push = null) }
    }

    /** Remembers [email] as one that the server may take from now on, see [Account.requestedEmails]. */
    suspend fun addRequestedEmail(account: Account, email: String) =
        change(account) { it.copy(requestedEmails = (it.requestedEmails - email + email).takeLast(MOST_REQUESTED)) }

    /** The person has another address, which is half of the login. The key may have changed meanwhile. */
    suspend fun setEmail(account: Account, email: String) = changeIf({ it.key == account.key && !it.hasEnded }) {
        it.copy(email = email, requestedEmails = emptyList())
    }

    /**
     * The server refused the login of [refused] with [refusal]. It gets the address you asked for if the login [works] with
     * that one, and ends if none does. Does nothing if it has changed already. Throws what [works] does, and then nothing is known yet.
     */
    suspend fun onRefused(refused: Account, refusal: ZulipException, works: suspend (Credentials) -> Boolean) = changingLogin.withLock {
        val account = all().find { it.key == refused.key }?.takeIf { it.credentials == refused.credentials } ?: return@withLock
        val email = account.requestedEmails.asReversed().find { works(account.credentials.copy(email = it)) }
        if (email != null) setEmail(account, email) else end(account, Ending.of(refusal))
    }

    /** The server doesn't accept the login of [account] any more. Does nothing if you logged in again meanwhile. */
    suspend fun end(account: Account, ending: Ending = Ending.LOGIN) =
        change(account) { it.copy(apiKey = "", push = null, hasEnded = true, ending = ending, news = emptySet()) }

    /** Forgets the account, except that it's [leaving]. If it was open, the one opened last before it opens. */
    suspend fun remove(key: AccountKey) {
        store.updateData { state ->
            val left = state.copy(accounts = state.accounts.filter { it.key != key }, leaving = state.leaving + key)
            if (state.openKey != key) left else left.opening(left.accounts.maxByOrNull { it.openedAt }?.key)
        }
    }

    suspend fun leaving(): Set<AccountKey> = store.data.first().leaving

    /** Once nothing of the account is left on the phone. */
    suspend fun hasLeft(key: AccountKey) {
        store.updateData { it.copy(leaving = it.leaving - key) }
    }

    suspend fun pendingLogin(): PendingLogin? = store.data.first().pendingLogin
    suspend fun setPendingLogin(login: PendingLogin?) {
        store.updateData { it.copy(pendingLogin = login) }
    }

    /** Does nothing if you logged out or in again in the meantime. */
    suspend fun updatePush(of: Account, change: (PushRegistration?) -> PushRegistration?) = change(of) { it.copy(push = change(it.push)) }

    /** Remembers a mention or direct message. */
    suspend fun addNews(account: Account, messageId: Long) = updateNews(account) { it + messageId }

    suspend fun updateNews(account: Account, update: (Set<Long>) -> Set<Long>) = change(account) { it.copy(news = update(it.news)) }

    /** Once those messages were read somewhere. */
    suspend fun dropNews(account: Account, messageIds: Collection<Long>) {
        if (all().any { it.key == account.key && it.news.isNotEmpty() }) change(account) { it.copy(news = it.news - messageIds.toSet()) }
    }

    private suspend fun change(account: Account, change: (Account) -> Account) =
        changeIf({ it.key == account.key && it.credentials == account.credentials }, change)

    private suspend fun changeIf(isMeant: (Account) -> Boolean, change: (Account) -> Account) {
        store.updateData { state -> state.copy(accounts = state.accounts.map { if (isMeant(it)) change(it) else it }) }
    }
}

class StoredStateSerializer(private val cipher: ByteCipher) : Serializer<StoredState> {
    override val defaultValue = StoredState()

    override suspend fun readFrom(input: InputStream): StoredState = try {
        json.decodeFromString(cipher.decrypt(input.readBytes()).decodeToString())
    } catch (e: GeneralSecurityException) {
        throw CorruptionException("Can't decrypt the accounts", e)
    } catch (e: SerializationException) {
        throw CorruptionException("Can't read the accounts", e)
    }

    override suspend fun writeTo(t: StoredState, output: OutputStream) =
        output.write(cipher.encrypt(json.encodeToString(t).encodeToByteArray()))

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
