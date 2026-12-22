package dev.ondt.zulix.core.session

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.io.IOException

/**
 * Asks with [request] until the server answers. When the server can't be reached, it tells
 * [onUnreachable] and asks again once the connection is back, and never in between. A refusal is an
 * answer, and thrown.
 */
suspend fun <T> StateFlow<ConnectionStatus>.untilAnswered(onUnreachable: (IOException) -> Unit, request: suspend () -> T): T {
    while (true) {
        val wasConnected = value == ConnectionStatus.LIVE
        try {
            return request()
        } catch (e: IOException) {
            onUnreachable(e)
        }
        // Not before it has been away: a request can also fail while the connection is fine.
        if (wasConnected) first { it != ConnectionStatus.LIVE }
        first { it == ConnectionStatus.LIVE }
    }
}
