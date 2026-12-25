package dev.ondt.zulix.push

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.core.api.ZulipJson
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

private val Context.pushToken by preferencesDataStore("push_token", ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * Asks Play services or microG for the phone's push token, as Google's firebase-messaging does, but without it
 * (licenses/THIRDPARTY.md). Google documents none of this, so it may stop working.
 */
@Singleton
class PlayServicesTokenSource @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val installations: Installations,
    private val playServices: PlayServices,
    @param:AppScope private val appScope: CoroutineScope,
) : PushTokenSource {
    private val lock = Mutex()

    override suspend fun token(): String = lock.withLock {
        val saved = read()
        saved?.token?.takeIf { it.isCurrent }?.let { return it.value }
        PushVersion.obstacle(context)?.let { throw IOException(context.getString(it)) }
        val installation = saved?.installation?.let { if (it.isFresh) it else installations.refresh(it) }
        try {
            register(installation ?: installations.create())
        } catch (_: ResetException) {
            register(installations.create())
        }
    }

    /**
     * Also deletes what Google's servers know about this installation. Goes on when the caller stops waiting, as Google's
     * library does. What couldn't be deleted stays saved.
     */
    override suspend fun delete() = appScope.async { lock.withLock { deleteSaved() } }.await()

    private suspend fun deleteSaved() {
        val saved = read() ?: return
        val installation = if (saved.installation.isFresh) saved.installation else installations.refresh(saved.installation)
        if (installation != null) {
            if (saved.token != null) {
                try {
                    ask(installation) { putString("delete", "1") }
                } catch (_: ResetException) {
                    // The token is gone already.
                }
                // Forgotten at once: a login must not take it for a working one if the next step fails.
                save(Saved(installation))
            }
            installations.delete(installation)
        }
        context.pushToken.edit { it.clear() }
    }

    private suspend fun register(installation: Installation): String {
        // Saved first: asked again after a failure, it's the same installation.
        save(Saved(installation))
        val token = ask(installation).getString("registration_id") ?: throw IOException("Google gave no push token.")
        save(Saved(installation, Token(token, BuildConfig.VERSION_CODE, Clock.System.now().epochSeconds)))
        return token
    }

    private suspend fun ask(installation: Installation, more: Bundle.() -> Unit = {}): Bundle {
        val request = Bundle().apply {
            putString("scope", "*")
            putString("sender", PushConfig.FIREBASE_PROJECT_NUMBER)
            putString("subtype", PushConfig.FIREBASE_PROJECT_NUMBER)
            putString("gmp_app_id", PushConfig.FIREBASE_APP_ID)
            putString("gmsv", playServicesVersion())
            putString("osv", Build.VERSION.SDK_INT.toString())
            putString("app_ver", BuildConfig.VERSION_CODE.toString())
            putString("app_ver_name", BuildConfig.VERSION_NAME)
            putString("firebase-app-name-hash", APP_NAME_HASH)
            putString("Goog-Firebase-Installations-Auth", installation.authToken)
            putString("appid", installation.id)
            putString("cliv", CLIENT)
            more()
        }
        val answer = playServices.request(request)
        when (val error = answer.getString("error")) {
            null -> return answer
            "RST" -> throw ResetException()
            "SERVICE_NOT_AVAILABLE" -> throw IOException("Play services can't reach Google.")
            else -> throw IOException("Google refused a push token ($error).")
        }
    }

    private fun playServicesVersion(): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(PlayServices.PACKAGE, 0).versionCode.toString()
    } catch (_: PackageManager.NameNotFoundException) {
        "0"
    }

    private suspend fun read(): Saved? = context.pushToken.data.first()[SAVED]?.let { json ->
        runCatching { ZulipJson.decodeFromString<Saved>(json) }.getOrNull()
    }

    private suspend fun save(saved: Saved) {
        context.pushToken.edit { it[SAVED] = ZulipJson.encodeToString(saved) }
    }

    @Serializable
    private data class Saved(val installation: Installation, val token: Token? = null)

    @Serializable
    private data class Token(
        val value: String,
        val appVersion: Int,
        /** In seconds since 1970. */
        val savedAt: Long,
    ) {
        /** Google's library also asks again after an update and once a week. */
        val isCurrent
            get() = appVersion == BuildConfig.VERSION_CODE && Clock.System.now().epochSeconds - savedAt in 0..<7.days.inWholeSeconds
    }

    /** Google no longer accepts the installation, and wants a new one. */
    private class ResetException : IOException("Google wants a new installation.")

    private companion object {
        val SAVED = stringPreferencesKey("saved")

        /** The version of firebase-messaging whose requests these are. */
        const val CLIENT = "fcm-26.0.3"

        /** Of the name Firebase gives an app's only connection to it. */
        val APP_NAME_HASH = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode(MessageDigest.getInstance("SHA-1").digest("[DEFAULT]".encodeToByteArray()))
    }
}
