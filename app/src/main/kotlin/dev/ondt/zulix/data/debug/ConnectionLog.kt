package dev.ondt.zulix.data.debug

import dev.ondt.zulix.core.session.ConnectionEvent
import dev.ondt.zulix.core.session.Trouble
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** One line of the connection log. Which of the rest is set depends on [what] happened. */
@Serializable
data class ConnectionEntry(
    /** When, in milliseconds since 1970. */
    val at: Long,
    val what: What,
    /** How long it took, in milliseconds. */
    val took: Long? = null,
    /** Changes or messages. */
    val count: Int? = null,
    /** Failed tries before it. */
    val failures: Int? = null,
    val trouble: Trouble? = null,
    val httpStatus: Int? = null,
    val simulation: Simulation? = null,
) {
    enum class What {
        OPENED_SAVED,
        OPENED_WITHOUT_SAVED,
        REGISTERED,
        CONNECTED,
        RESUMED,
        COULD_NOT_CONNECT,
        LOST,
        QUEUE_EXPIRED,
        EARLIER_QUEUE_EXPIRED,
        CHANGES_APPLIED,
        MESSAGES_CAUGHT_UP,
        CLOSED,
        ON_SCREEN,
        OFF_SCREEN,
        ON_WIFI,
        ON_MOBILE_DATA,
        ON_OTHER_NETWORK,
        NO_NETWORK,
        NETWORK_BLOCKED,
        SIMULATING,
        NOT_RECORDED,
    }
}

/** Which network Zulix can use. */
enum class NetworkKind { WIFI, MOBILE_DATA, OTHER, NONE, BLOCKED }

/** Writes down what happens to the connection, as the session and the phone tell it. */
@Singleton
class ConnectionLog @Inject constructor(private val logs: DebugLogs) {
    fun add(event: ConnectionEvent) = when (event) {
        is ConnectionEvent.Opened ->
            add(if (event.isFromSaved) What.OPENED_SAVED else What.OPENED_WITHOUT_SAVED, took = event.took.inWholeMilliseconds)

        is ConnectionEvent.Registered -> add(What.REGISTERED, took = event.took.inWholeMilliseconds)

        is ConnectionEvent.Connected -> add(
            if (event.isResumed) What.RESUMED else What.CONNECTED,
            took = event.took.inWholeMilliseconds,
            count = event.changes,
            failures = event.failures,
        )

        is ConnectionEvent.Failed -> add(
            when (event.step) {
                ConnectionEvent.Failed.Step.CONNECTING -> What.COULD_NOT_CONNECT
                ConnectionEvent.Failed.Step.WAITING -> What.LOST
            },
            took = event.after.inWholeMilliseconds,
            trouble = event.trouble,
            httpStatus = event.httpStatus,
        )

        is ConnectionEvent.QueueExpired -> add(if (event.isEarlier) What.EARLIER_QUEUE_EXPIRED else What.QUEUE_EXPIRED)

        is ConnectionEvent.ChangesApplied -> add(What.CHANGES_APPLIED, took = event.took.inWholeMilliseconds, count = event.count)

        is ConnectionEvent.MessagesCaughtUp ->
            add(What.MESSAGES_CAUGHT_UP, took = event.took.inWholeMilliseconds, count = event.count)

        ConnectionEvent.Closed -> add(What.CLOSED)
    }

    fun add(network: NetworkKind) = add(
        when (network) {
            NetworkKind.WIFI -> What.ON_WIFI
            NetworkKind.MOBILE_DATA -> What.ON_MOBILE_DATA
            NetworkKind.OTHER -> What.ON_OTHER_NETWORK
            NetworkKind.NONE -> What.NO_NETWORK
            NetworkKind.BLOCKED -> What.NETWORK_BLOCKED
        },
    )

    fun addVisible(isVisible: Boolean) = add(if (isVisible) What.ON_SCREEN else What.OFF_SCREEN)

    /** Without it, the log would tell of trouble that was only asked for. */
    fun add(simulation: Simulation) =
        logs.connection.add(ConnectionEntry(System.currentTimeMillis(), What.SIMULATING, simulation = simulation))

    private fun add(
        what: What,
        took: Long? = null,
        count: Int? = null,
        failures: Int? = null,
        trouble: Trouble? = null,
        httpStatus: Int? = null,
    ) = logs.connection.add(ConnectionEntry(System.currentTimeMillis(), what, took, count, failures, trouble, httpStatus))
}

private typealias What = ConnectionEntry.What
