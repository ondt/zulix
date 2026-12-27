package dev.ondt.zulix.push

import android.content.Context
import android.os.SystemClock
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
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.api.PushDeviceStatus
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.session.Trouble
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.PushRegistration
import dev.ondt.zulix.data.debug.PushEntry
import dev.ondt.zulix.data.debug.PushLog
import dev.ondt.zulix.data.debug.StartTimes
import dev.ondt.zulix.data.onRefused
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Where the phone's push token comes from. Faked in tests. */
interface PushTokenSource {
    suspend fun token(): String
    suspend fun delete()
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
    private val replacingToken = Mutex()
    private val network = Constraints(requiredNetworkType = NetworkType.CONNECTED)
    private val isWeeklySure = AtomicBoolean()

    /** When [check] last asked for a registration, since the phone started. */
    private val lastAsked = ConcurrentHashMap<AccountKey, Duration>()

    /** Registers [account] in the background as soon as there's a network. A weekly look at all of them sees that they still hold. */
    fun requestRegistration(account: AccountKey) {
        val now = OneTimeWorkRequestBuilder<PushRegistrationWorker>()
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(
                workDataOf(PushRegistrationWorker.REALM_URL to account.realmUrl, PushRegistrationWorker.USER_ID to account.userId),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workNow(account), ExistingWorkPolicy.REPLACE, now)
        lookWeekly()
    }

    /** Asking again keeps the time of the next look. */
    private fun lookWeekly() {
        val weekly = PeriodicWorkRequestBuilder<PushRegistrationWorker>(7, TimeUnit.DAYS)
            .setConstraints(network)
            .setInitialDelay(7, TimeUnit.DAYS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_WEEKLY, ExistingPeriodicWorkPolicy.UPDATE, weekly)
    }

    /** The same for every account, as after Google gave the phone another token, which they share. */
    suspend fun requestRegistrations() = accounts.all().filterNot { it.hasEnded }.forEach { requestRegistration(it.key) }

    /**
     * Registers the accounts again whose pushes may not come, whatever the reason: a token that changed unnoticed, a
     * registration that gave up, work that Android dropped. For whenever Zulix comes on screen, as it asks no server unless
     * something is wrong. [devices] is what the server of the [open] account said of its phones, and [hasPushes] whether it can
     * send any. Of the others only the token is known.
     */
    suspend fun check(open: AccountKey, devices: Map<Int, PushDeviceStatus>, hasPushes: Boolean) {
        // Once is enough in each run. It also starts WorkManager, which then takes up what a force stop ended.
        if (isWeeklySure.compareAndSet(false, true)) lookWeekly()
        val tokenId = try {
            idOf(tokens.token())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return // Without a token there's nothing to tell a server.
        }
        for (account in accounts.all()) {
            if (account.hasEnded) continue
            val push = account.push
            val isFine = push != null && push.confirmedTokenId == tokenId
            val isRight = if (account.key == open && hasPushes) {
                isFine && push.error == null && devices[push.deviceId]?.has(tokenId) == true
            } else {
                // What failed is tried again by its own work, or by the weekly look.
                isFine || push?.error != null
            }
            if (!isRight) askAgain(account.key)
        }
    }

    /** Not while it's under way, and at most once an hour, as a server may refuse every time. */
    private suspend fun askAgain(account: AccountKey) {
        if (progress(account).first() != RegistrationProgress.NONE) return
        val now = SystemClock.elapsedRealtime().milliseconds
        if (lastAsked[account]?.let { now - it < 1.hours } == true) return
        lastAsked[account] = now
        requestRegistration(account)
    }

    fun progress(account: AccountKey): Flow<RegistrationProgress> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(workNow(account)).map { works ->
            when {
                works.any { it.state == WorkInfo.State.RUNNING } -> RegistrationProgress.RUNNING
                works.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> RegistrationProgress.WAITING
                else -> RegistrationProgress.NONE
            }
        }

    /** Registers those of the accounts that the server's record isn't right for. Throws the last failure once all were tried. */
    suspend fun registerAll() {
        var failure: Exception? = null
        for (account in accounts.all()) {
            try {
                register(account.key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
        }
        failure?.let { throw it }
    }

    /** Does nothing if the server's record is already right. Throws if it couldn't be made right. */
    suspend fun register(key: AccountKey) {
        val account = accounts.loggedIn(key) ?: return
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
            if (e is ZulipException && e.isLoginRefused) {
                accounts.onRefused(account, e, httpClient)
                // It's there only if it has changed.
                if (accounts.loggedIn(key) != null) return register(key)
            } else {
                accounts.updatePush(account) { it?.copy(error = e.message ?: e.toString()) }
            }
            throw e
        }
    }

    private suspend fun register(account: Account, api: ZulipApi, saved: String) {
        var token = saved
        var push = account.push
        var status = push?.let { api.pushDeviceStatus(it.deviceId) }
        if (push == null || status == null) {
            push = PushRegistration(
                deviceId = api.registerClientDevice(),
                keyId = newKeyId(),
                key = Base64.encode(PushCrypto.newPushKey()),
            )
            accounts.updatePush(account) { push }
            status = null
        }

        // Nothing but Google's answer that the token is dead makes the server drop a confirmed one. Google's library may keep it for days.
        val dropped = push.confirmedTokenId
        if (status != null && status.isEmpty && dropped != null && dropped == idOf(token)) {
            token = tokenAfter(token)
            // They all had the same one.
            accounts.all().filter { !it.hasEnded && it.key != account.key && it.push?.confirmedTokenId == dropped }
                .forEach { requestRegistration(it.key) }
        }

        val tokenId = idOf(token)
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

    private fun idOf(token: String) = Base64.encode(PushCrypto.tokenId(token))

    /** The phone's token once [dead] isn't it any more. */
    private suspend fun tokenAfter(dead: String): String = replacingToken.withLock {
        // Another account may have replaced it meanwhile.
        tokens.token().takeIf { it != dead }?.let { return it }
        tokens.delete()
        tokens.token()
    }

    /** One that no other account has, as it's all that tells their pushes apart from outside. */
    private suspend fun newKeyId(): Long {
        val taken = accounts.all().mapNotNull { it.push?.keyId }
        return generateSequence(PushCrypto::newPushKeyId).first { it !in taken }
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

    suspend fun sendTest(key: AccountKey) {
        val account = checkNotNull(accounts.loggedIn(key))
        val push = account.push ?: throw IOException("This phone isn't registered for push notifications.")
        ZulipApi(httpClient, account.credentials).sendTestNotification(push.deviceId)
    }

    /** Once [account] is gone from this phone. The token goes with the last one. */
    suspend fun unregister(account: Account) {
        suspend fun isLast() = accounts.all().all { it.hasEnded }
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(workNow(account.key))
            if (isLast()) cancelUniqueWork(WORK_WEEKLY)
        }
        for (step in listOf<suspend () -> Unit>(
            { account.push?.let { ZulipApi(httpClient, account.credentials).removeClientDevice(it.deviceId) } },
            // You may have logged in again meanwhile.
            { if (isLast()) tokens.delete() },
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
        fun workNow(account: AccountKey) = "push/${account.id}"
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
        val realmUrl = inputData.getString(REALM_URL)
        if (realmUrl == null) registrar.registerAll() else registrar.register(AccountKey(realmUrl, inputData.getInt(USER_ID, 0)))
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("PushRegistration", "Attempt $runAttemptCount failed", e)
        val isPermanent = e is PushUnavailableException || (e is ZulipException && e.httpStatus in 400..499 && e.retryAfter == null)
        if (isPermanent) Result.failure() else Result.retry()
    }

    companion object {
        /** Without them, it's for all accounts. */
        const val REALM_URL = "realm_url"
        const val USER_ID = "user_id"
    }
}
