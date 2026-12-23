package dev.ondt.zulix.push

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessaging
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.PushRegistration
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushLog
import dev.ondt.zulix.data.debug.StartTimes
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** Where the phone's push token comes from. Faked in tests. */
interface PushTokenSource {
    suspend fun token(): String
    suspend fun delete()
}

class FirebaseTokenSource @Inject constructor() : PushTokenSource {
    // Zulip's bouncer still sends to registration tokens. Once it accepts Firebase
    // installation IDs, move to register() and onRegistered().
    @Suppress("DEPRECATION")
    override suspend fun token(): String {
        FirebaseMessaging.getInstance().isAutoInitEnabled = true
        return FirebaseMessaging.getInstance().token.await()
    }

    @Suppress("DEPRECATION")
    override suspend fun delete() {
        FirebaseMessaging.getInstance().isAutoInitEnabled = false
        FirebaseMessaging.getInstance().deleteToken().await()
    }
}

/** Where the registration that was asked for last stands. */
enum class RegistrationProgress {
    /** It waits for a network, and wasn't tried yet. */
    WAITING,
    RUNNING,

    /** Nothing asked for one, or it's over, or it failed and will be tried again later. */
    NONE,
}

/**
 * Tells the Zulip server how to reach this phone. The server passes the
 * token, sealed so that it can't read it, on to Zulip's push bouncer.
 */
@Singleton
class PushRegistrar @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountStore,
    private val httpClient: HttpClient,
    private val tokens: PushTokenSource,
    private val log: PushLog? = null,
) {
    /** Registers in the background as soon as there's a network, then checks weekly that it still holds. */
    fun requestRegistration() {
        val network = Constraints(requiredNetworkType = NetworkType.CONNECTED)
        val now = OneTimeWorkRequestBuilder<PushRegistrationWorker>()
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val weekly = PeriodicWorkRequestBuilder<PushRegistrationWorker>(7, TimeUnit.DAYS)
            .setConstraints(network)
            .setInitialDelay(7, TimeUnit.DAYS)
            .build()
        WorkManager.getInstance(context).apply {
            enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.REPLACE, now)
            enqueueUniquePeriodicWork(WORK_WEEKLY, ExistingPeriodicWorkPolicy.UPDATE, weekly)
        }
    }

    val progress: Flow<RegistrationProgress>
        get() = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK_NOW).map { works ->
            when {
                works.any { it.state == WorkInfo.State.RUNNING } -> RegistrationProgress.RUNNING
                works.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> RegistrationProgress.WAITING
                else -> RegistrationProgress.NONE
            }
        }

    /** Does nothing if the server's record is already right. Throws if it couldn't be made right. */
    suspend fun register() {
        val account = accounts.account() ?: return
        val api = ZulipApi(httpClient, account.credentials)
        var hasToken = false
        try {
            val token = tokens.token()
            hasToken = true
            register(account, api, token)
            log?.add(PushEntry.What.REGISTERED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when {
                !hasToken -> log?.add(PushEntry.What.NO_TOKEN)
                e is PushUnavailableException || e is PushServiceException -> log?.add(PushEntry.What.SERVICE_REFUSED)
                else -> log?.add(PushEntry.What.REGISTRATION_FAILED, Trouble.of(e))
            }
            accounts.updatePush(account) { it?.copy(error = e.message ?: e.toString()) }
            throw e
        }
    }

    private suspend fun register(account: Account, api: ZulipApi, token: String) {
        var push = account.push
        var status = push?.let { api.pushDeviceStatus(it.deviceId) }
        if (push == null || status == null) {
            push = PushRegistration(
                deviceId = api.registerClientDevice(),
                keyId = PushCrypto.newPushKeyId(),
                key = Base64.encode(PushCrypto.newPushKey()),
            )
            accounts.updatePush(account) { push }
            status = null
        }

        val tokenId = Base64.encode(PushCrypto.tokenId(token))
        val age = status?.lastUpdated?.let { Clock.System.now().epochSeconds - it }
        val isCurrent = status?.tokenId == tokenId && status.errorCode == null &&
            (age == null || age < REFRESH_AFTER.inWholeSeconds)
        if (!isCurrent) {
            if (status?.pendingTokenId == null || status.errorCode != null) {
                val registration = buildJsonObject {
                    put("token_kind", "fcm")
                    put("token", token)
                    put("timestamp", Clock.System.now().epochSeconds)
                }
                val sealed = PushCrypto.sealToBouncer(
                    Base64.decode(bouncerPublicKey),
                    registration.toString().encodeToByteArray(),
                )
                api.registerPushDevice(push.deviceId, push.keyId, push.key, tokenId, bouncerPublicKey, Base64.encode(sealed))
            }
            awaitConfirmation(api, push.deviceId, tokenId)
        }
        accounts.updatePush(account) { push.copy(confirmedTokenId = tokenId, error = null, confirmedAt = System.currentTimeMillis()) }
    }

    /** The server forwards a registration in the background, which usually takes a few seconds. */
    private suspend fun awaitConfirmation(api: ZulipApi, deviceId: Int, tokenId: String) {
        repeat(CONFIRMATION_CHECKS) {
            delay(2.seconds)
            val status = api.pushDeviceStatus(deviceId) ?: throw IOException("The server lost this device's registration.")
            when {
                status.errorCode == "INVALID_BOUNCER_PUBLIC_KEY" -> throw PushUnavailableException(
                    "Zulip changed its push service key. The app needs an update.",
                )

                status.errorCode != null -> throw PushServiceException("Zulip's push service refused: ${status.errorCode}")

                status.tokenId == tokenId -> return
            }
        }
        throw PushServiceException("Zulip's push service hasn't answered yet.")
    }

    suspend fun sendTest() {
        val account = checkNotNull(accounts.account())
        val push = account.push ?: throw IOException("This phone isn't registered for notifications yet.")
        ZulipApi(httpClient, account.credentials).sendTestNotification(push.deviceId)
    }

    suspend fun unregister(account: Account) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(WORK_NOW)
            cancelUniqueWork(WORK_WEEKLY)
        }
        for (step in listOf<suspend () -> Unit>(
            { account.push?.let { ZulipApi(httpClient, account.credentials).removeClientDevice(it.deviceId) } },
            { tokens.delete() },
        )) {
            try {
                step()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PushRegistrar", "Couldn't fully unregister", e)
            }
        }
    }

    /** Replaced in tests with a key whose private half they know. */
    internal var bouncerPublicKey = PushConfig.BOUNCER_PUBLIC_KEY

    private companion object {
        const val WORK_NOW = "push"
        const val WORK_WEEKLY = "push-weekly"
        const val CONFIRMATION_CHECKS = 15

        /** Google asks apps to confirm their token at least monthly. */
        val REFRESH_AFTER = 30.days
    }
}

/** Zulip's push service, behind the server, didn't take the registration. */
private class PushServiceException(message: String) : IOException(message)

/** Retrying won't help. */
class PushUnavailableException(message: String) : Exception(message)

@HiltWorker
class PushRegistrationWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val registrar: PushRegistrar,
) : CoroutineWorker(context, params) {
    init {
        StartTimes.runsWithoutScreen()
    }

    override suspend fun doWork(): Result = try {
        registrar.register()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("PushRegistration", "Attempt $runAttemptCount failed", e)
        val isPermanent = e is PushUnavailableException || (e is ZulipException && e.httpStatus in 400..499 && e.retryAfter == null)
        if (isPermanent) Result.failure() else Result.retry()
    }
}
