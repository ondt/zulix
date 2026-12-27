package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.UnreadableAnswerException
import dev.ondt.zulix.core.api.ZulipException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.time.Duration

/**
 * What happened to a [ZulipSession]'s connection, for a log of it. Only kinds, counts and times:
 * never a name, an address, or an error's own text, which may quote either.
 */
sealed interface ConnectionEvent {
    /** The session has looked for what an earlier run saved, and shows it if there was any. */
    data class Opened(val isFromSaved: Boolean, val took: Duration) : ConnectionEvent

    /** The server gave the account's whole state, with a new event queue. */
    data class Registered(val took: Duration) : ConnectionEvent

    /**
     * The first answer on the event queue: from here on, changes come as they happen. It [took]
     * that long from when the session began to connect, or lost the connection, with [failures] on the
     * way. If the queue [isResumed], none were missed, and [changes] came at once.
     */
    data class Connected(val isResumed: Boolean, val changes: Int, val took: Duration, val failures: Int) : ConnectionEvent

    /** A request failed [after] that long. While it keeps failing, each [trouble] is told only once. */
    data class Failed(val step: Step, val trouble: Trouble, val httpStatus: Int?, val after: Duration) : ConnectionEvent {
        enum class Step {
            /** It wasn't connected yet. */
            CONNECTING,

            /** It was waiting for the next change. */
            WAITING,
        }
    }

    /** The server no longer had the event queue: this run's, or with [isEarlier], one an earlier run left. */
    data class QueueExpired(val isEarlier: Boolean) : ConnectionEvent

    /** The saved messages took in the [count] changes that the queues of earlier runs held. */
    data class ChangesApplied(val count: Int, val took: Duration) : ConnectionEvent

    /** The [count] messages that came since the newest saved one are saved too. */
    data class MessagesCaughtUp(val count: Int, val took: Duration) : ConnectionEvent

    /** Nobody wants the connection for now, so it was closed. */
    data object Closed : ConnectionEvent
}

/** The kind of error that kept a request from being answered. */
enum class Trouble {
    NO_NETWORK,
    TIMEOUT,

    /** The server's name has no address, as far as the phone can find out. */
    NOT_FOUND,
    UNREACHABLE,

    /** No encrypted connection, for example because of a bad certificate. */
    NOT_SECURE,

    /** The connection broke while it was in use. */
    BROKEN,

    /** The server asks to wait, or its answer says it has trouble of its own. */
    SERVER_BUSY,
    SERVER_ERROR,
    REFUSED,
    UNREADABLE,
    OTHER,
    ;

    companion object {
        fun of(error: Throwable, isOnline: Boolean = true): Trouble = when {
            error is UnreadableAnswerException -> UNREADABLE

            error is ZulipException -> when {
                error.httpStatus == 429 || error.retryAfter != null -> SERVER_BUSY
                error.httpStatus >= 500 -> SERVER_ERROR
                else -> REFUSED
            }

            !isOnline && error is IOException -> NO_NETWORK

            error is HttpRequestTimeoutException || error is ConnectTimeoutException || error is SocketTimeoutException -> TIMEOUT

            error is UnknownHostException -> NOT_FOUND

            error is ConnectException || error is NoRouteToHostException -> UNREACHABLE

            error is SSLException -> NOT_SECURE

            error is IOException -> BROKEN

            else -> OTHER
        }
    }
}
