package dev.ondt.zulix.data.debug

import android.os.SystemClock
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DebugOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/** What the debug page can simulate about the network. [name] is what's saved. */
enum class Simulation(val delayMillis: Long = 0) {
    NORMAL,
    OFFLINE,
    UNREACHABLE,
    SLOW_1500(1_500),
    SLOW_5000(5_000),

    /** Still well within the 15 seconds that the first event request waits (ZulipApi.events), or it would look like a failure. */
    SLOW_10000(10_000),
    ;

    /** Whether no request gets an answer. */
    val isCutOff get() = this == OFFLINE || this == UNREACHABLE
}

/**
 * Makes the app's own requests fail or wait, as [DebugOptions] says, to try how it copes. It sits
 * in the one OkHttpClient that every other is made from (see AppModule), above everything that
 * sends, so a request that it fails was never sent, and one that it delays is sent once, afterwards.
 * Pushes come through Google's library, which this doesn't touch, and what a push fetches
 * carries [EXEMPT].
 */
@Singleton
class NetworkSimulation @Inject constructor(private val options: DebugOptions, @AppScope scope: CoroutineScope) : Interceptor {
    /** What's simulated now. Always normal while debugging is off. */
    val mode: Simulation get() = options.effective.value.simulation

    /** [mode], to follow. */
    val modes: Flow<Simulation> = options.effective.map { it.simulation }.distinctUntilChanged()

    /** Whether the options were read from the phone. */
    @Volatile private var isLoaded = false

    /** Those of every client, for the requests under way, each with its usual limit of them per server. */
    private val dispatchers = CopyOnWriteArrayList<Pair<Dispatcher, Int>>()

    init {
        scope.launch {
            modes.collect { mode ->
                for ((dispatcher, usual) in dispatchers) dispatcher.limit(usual)
                if (mode.isCutOff) cutOff()
            }
        }
    }

    /** Has the requests that [dispatcher] runs cut off along with the others. */
    fun follow(dispatcher: Dispatcher): Dispatcher = dispatcher.also {
        val usual = it.maxRequestsPerHost
        dispatchers += it to usual
        it.limit(usual)
    }

    /**
     * Requests that wait here take up places that others would then queue for, and a request's
     * timeout counts its time in the queue too. So that no request waits twice, there are more
     * places while the network is slow.
     */
    private fun Dispatcher.limit(usual: Int) {
        val limit = if (mode.delayMillis > 0) maxOf(usual, maxRequests) else usual
        if (maxRequestsPerHost != limit) maxRequestsPerHost = limit
    }

    /** Ends the requests under way, but only those that ask: one that changes something may have reached the server already. */
    private fun cutOff() {
        for (call in dispatchers.flatMap { (dispatcher) -> dispatcher.runningCalls() }) {
            if (call.request().method == "GET" && call.request().header(EXEMPT) == null) call.cancel()
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(EXEMPT) != null) return chain.proceed(request.newBuilder().removeHeader(EXEMPT).build())
        if (!isLoaded) {
            // At most the first requests after a start wait here, for a small file that's being read already.
            runBlocking { options.loaded() }
            isLoaded = true
        }
        if (mode != Simulation.NORMAL) simulate(chain.call())
        return chain.proceed(request)
    }

    /** Returns once the request may go ahead. On a background thread, as every request is. */
    private fun simulate(call: Call) {
        val began = SystemClock.elapsedRealtime()
        while (true) {
            if (call.isCanceled()) throw IOException("Canceled")
            val mode = mode // may change while it waits
            if (mode == Simulation.OFFLINE) throw UnknownHostException("Simulating being offline")
            if (mode == Simulation.UNREACHABLE) throw ConnectException("Simulating that the server can't be reached")
            val left = mode.delayMillis - (SystemClock.elapsedRealtime() - began)
            if (left <= 0) return
            try {
                Thread.sleep(minOf(left, CHECK_EVERY))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
    }

    companion object {
        /** A header that lets a request through as it is. It's taken off before the request is sent. */
        const val EXEMPT = "X-Zulix-Exempt"

        /** How soon a waiting request notices that it's no longer wanted, or needn't wait, in milliseconds. */
        private const val CHECK_EVERY = 100L
    }
}
