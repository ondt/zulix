package dev.ondt.zulix.push

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.SecureRandom
import javax.inject.Inject
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** This installation of the app as Google's servers know it: a random name, and the proofs that it's the one with that name. */
@Serializable
data class Installation(
    val id: String,
    /** Never expires, and gets new [authToken]s. */
    val refreshToken: String,
    val authToken: String,
    /** In seconds since 1970. */
    val authExpiresAt: Long,
) {
    /** Whether [authToken] works, with an hour to spare. */
    val isFresh get() = Clock.System.now().epochSeconds < authExpiresAt - 1.hours.inWholeSeconds
}

/**
 * The Firebase Installations REST API, which every push token needs. What the requests look like is taken from
 * Google's firebase-installations library (licenses/THIRDPARTY.md). Google gets nothing about you or your account.
 */
class Installations @Inject constructor(private val client: HttpClient) {
    suspend fun create(): Installation {
        val answer = call(HttpMethod.Post, "") {
            contentType(ContentType.Application.Json)
            setBody(NewInstallation(newId(), PushConfig.FIREBASE_APP_ID, "FIS_v2", SDK))
        }.read<Created>()
        return Installation(answer.fid, answer.refreshToken, answer.authToken.token, answer.authToken.expiresAt())
    }

    /** With a new auth token, or null if Google no longer knows [installation]. */
    suspend fun refresh(installation: Installation): Installation? {
        val response = call(HttpMethod.Post, "/${installation.id}/authTokens:generate") {
            header("Authorization", "FIS_v2 ${installation.refreshToken}")
            contentType(ContentType.Application.Json)
            setBody(Refresh(SdkVersion(SDK)))
        }
        if (response.isUnknown) return null
        val auth = response.read<AuthToken>()
        return installation.copy(authToken = auth.token, authExpiresAt = auth.expiresAt())
    }

    suspend fun delete(installation: Installation) {
        val response = call(HttpMethod.Delete, "/${installation.id}") { header("Authorization", "FIS_v2 ${installation.refreshToken}") }
        if (!response.status.isSuccess() && !response.isUnknown) throw refusal(response)
    }

    private val HttpResponse.isUnknown get() = status == HttpStatusCode.Unauthorized || status == HttpStatusCode.NotFound

    private suspend fun call(method: HttpMethod, path: String, more: HttpRequestBuilder.() -> Unit) =
        client.request("https://firebaseinstallations.googleapis.com/v1/projects/${PushConfig.FIREBASE_PROJECT_ID}/installations$path") {
            this.method = method
            header("x-goog-api-key", PushConfig.FIREBASE_API_KEY)
            more()
        }

    private suspend inline fun <reified T> HttpResponse.read(): T {
        if (!status.isSuccess()) throw refusal(this)
        return try {
            body<T>()
        } catch (_: ContentConvertException) {
            // Without the cause, which quotes the answer.
            throw IOException("Google's answer about push notifications can't be read.")
        }
    }

    private fun refusal(response: HttpResponse) = IOException("Google refused to set up push notifications (${response.status.value}).")

    private fun AuthToken.expiresAt() =
        Clock.System.now().epochSeconds + (expiresIn.removeSuffix("s").toLongOrNull() ?: 1.hours.inWholeSeconds)

    /** 22 characters of URL-safe Base64, of which the first 4 bits are always 0111. */
    private fun newId(): String {
        val bytes = ByteArray(17).also(SecureRandom()::nextBytes)
        bytes[0] = (bytes[0].toInt() and 0x0F or 0x70).toByte()
        return Base64.UrlSafe.encode(bytes).take(22)
    }

    @Serializable
    private class NewInstallation(val fid: String, val appId: String, val authVersion: String, val sdkVersion: String)

    @Serializable
    private class Refresh(val installation: SdkVersion)

    @Serializable
    private class SdkVersion(val sdkVersion: String)

    @Serializable
    private class Created(val fid: String, val refreshToken: String, val authToken: AuthToken)

    @Serializable
    private class AuthToken(val token: String, val expiresIn: String)

    private companion object {
        /** The version of firebase-installations whose requests these are. */
        const val SDK = "a:20.0.0"
    }
}
