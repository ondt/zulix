package dev.ondt.zulix.data

import android.net.Uri
import androidx.core.net.toUri
import dev.ondt.zulix.core.api.Credentials
import dev.ondt.zulix.core.api.Deactivation
import dev.ondt.zulix.core.api.ExternalAuthMethod
import dev.ondt.zulix.core.api.ServerSettings
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipPublicApi
import dev.ondt.zulix.core.content.isSameOrigin
import dev.ondt.zulix.core.content.resolveRealmUrl
import io.ktor.client.HttpClient
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.SecureRandom
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

class LoginException(message: String) : Exception(message)

/** Every login returns the account, which is open by then. */
class LoginRepository @Inject constructor(
    private val api: ZulipPublicApi,
    private val httpClient: HttpClient,
    private val accounts: AccountStore,
    private val sessions: SessionManager,
) {
    /** Whether nobody can log in there any more. Null also if the server doesn't say, as the login then does. */
    suspend fun deactivation(server: ServerSettings): Deactivation? = try {
        withTimeoutOrNull(5.seconds) { api.deactivation(server.realmUrl) }
    } catch (_: IOException) {
        null
    }

    suspend fun findServer(typed: String): ServerSettings {
        val settings = api.serverSettings(normalizeUrl(typed))
        if (settings.featureLevel < MIN_FEATURE_LEVEL) {
            throw LoginException("This server runs Zulip ${settings.zulipVersion}. The app needs Zulip 12 or newer.")
        }
        return settings
    }

    suspend fun logInWithPassword(server: ServerSettings, username: String, password: String): Account {
        val result = api.fetchApiKey(server.realmUrl, username, password)
        return logIn(Account(server.realmUrl, result.email, result.apiKey, result.userId, server.realmName))
    }

    /** For when the server's other login methods don't work on this phone. */
    suspend fun logInWithApiKey(server: ServerSettings, email: String, apiKey: String): Account =
        logIn(verifyApiKey(server, email.trim(), apiKey.trim()))

    private suspend fun logIn(account: Account) = account.also { sessions.logIn(it) }

    internal suspend fun verifyApiKey(server: ServerSettings, email: String, apiKey: String): Account {
        val user = ZulipApi(httpClient, Credentials(server.realmUrl, email, apiKey)).ownUser()
        return Account(server.realmUrl, user.deliveryEmail ?: email, apiKey, user.userId, server.realmName)
    }

    /**
     * Starts a login in the browser and returns the page to open. The server
     * encrypts the key it sends back with our one-time pad, so another app
     * that catches the redirect can't use it.
     */
    suspend fun startBrowserLogin(server: ServerSettings, method: ExternalAuthMethod): Uri {
        val pad = ByteArray(API_KEY_LENGTH).also { SecureRandom().nextBytes(it) }.toHexString()
        accounts.setPendingLogin(PendingLogin(server.realmUrl, pad, server.realmName))
        val page = resolveRealmUrl(server.realmUrl, method.loginUrl)
        return page.toUri().buildUpon().appendQueryParameter("mobile_flow_otp", pad).build()
    }

    /** Handles `zulip://login?…`, where the server sends the browser at the end. */
    suspend fun finishBrowserLogin(redirect: Uri): Account {
        val pending = accounts.pendingLogin() ?: throw LoginException("This login was already used. Try again.")
        val realm = redirect.getQueryParameter("realm").orEmpty()
        val encryptedKey = redirect.getQueryParameter("otp_encrypted_api_key").orEmpty()
        val email = redirect.getQueryParameter("email")
        val userId = redirect.getQueryParameter("user_id")?.toIntOrNull()
        if (!isSameOrigin(realm, pending.realmUrl) || email == null || userId == null) {
            throw LoginException("The server's response doesn't match this login. Try again.")
        }
        val apiKey = decryptApiKey(encryptedKey, pending.oneTimePad)
            ?: throw LoginException("The API key from the server couldn't be decrypted. Try again.")
        return logIn(Account(pending.realmUrl, email, apiKey, userId, pending.realmName))
    }

    companion object {
        /** First level with the push registration API this app uses (Zulip 12). */
        const val MIN_FEATURE_LEVEL = 468
        private const val API_KEY_LENGTH = 32

        fun isLoginRedirect(uri: Uri?) = uri?.scheme == "zulip" && uri.host == "login"

        fun normalizeUrl(typed: String): String {
            val url = typed.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
            if (!url.startsWith("https://")) throw LoginException("The server address must use https.")
            if (url.toUri().host.isNullOrEmpty()) throw LoginException("Invalid server address.")
            return url
        }

        fun decryptApiKey(encryptedHex: String, padHex: String): String? {
            val encrypted = runCatching { encryptedHex.hexToByteArray() }.getOrNull() ?: return null
            val pad = padHex.hexToByteArray()
            if (encrypted.size != pad.size) return null
            return ByteArray(pad.size) { (encrypted[it].toInt() xor pad[it].toInt()).toByte() }.decodeToString()
                .takeIf { key -> key.all { it.isLetterOrDigit() && it.code < 128 } }
        }
    }
}
