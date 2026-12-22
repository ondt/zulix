package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.dataStoreFile
import dev.ondt.zulix.core.api.Credentials
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class StoredState(val account: Account? = null, val pendingLogin: PendingLogin? = null)

@Serializable
data class Account(val realmUrl: String, val email: String, val apiKey: String, val userId: Int, val push: PushRegistration? = null) {
    val credentials get() = Credentials(realmUrl, email, apiKey)

    /** What to call the server on screen. Not the organization's name, because that can be blank. */
    val serverAddress get() = realmUrl.removePrefix("https://").trimEnd('/')

    /** Keeps the key out of logs. */
    override fun toString() = "Account($realmUrl, user $userId)"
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
data class PendingLogin(val realmUrl: String, val oneTimePad: String)

/** Stores the account encrypted. Excluded from backups in the manifest. */
@Singleton
class AccountStore @Inject constructor(private val store: DataStore<StoredState>) {
    companion object {
        /** Where it's kept. */
        fun file(context: Context): File = context.dataStoreFile("account.bin")
    }

    val account: Flow<Account?> = store.data.map { it.account }

    suspend fun account(): Account? = store.data.first().account
    suspend fun setAccount(account: Account?) {
        store.updateData { StoredState(account) }
    }

    suspend fun pendingLogin(): PendingLogin? = store.data.first().pendingLogin
    suspend fun setPendingLogin(login: PendingLogin?) {
        store.updateData { it.copy(pendingLogin = login) }
    }

    /** Does nothing if you logged out or switched account in the meantime. */
    suspend fun updatePush(of: Account, change: (PushRegistration?) -> PushRegistration?) {
        store.updateData { state ->
            val account = state.account
            if (account == null || account.credentials != of.credentials) {
                state
            } else {
                state.copy(account = account.copy(push = change(account.push)))
            }
        }
    }
}

class StoredStateSerializer(private val cipher: ByteCipher) : Serializer<StoredState> {
    override val defaultValue = StoredState()

    override suspend fun readFrom(input: InputStream): StoredState = try {
        json.decodeFromString(cipher.decrypt(input.readBytes()).decodeToString())
    } catch (e: GeneralSecurityException) {
        throw CorruptionException("Can't decrypt the account", e)
    } catch (e: SerializationException) {
        throw CorruptionException("Can't read the account", e)
    }

    override suspend fun writeTo(t: StoredState, output: OutputStream) =
        output.write(cipher.encrypt(json.encodeToString(t).encodeToByteArray()))

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
