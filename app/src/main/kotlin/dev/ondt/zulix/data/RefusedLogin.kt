package dev.ondt.zulix.data

import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import io.ktor.client.HttpClient

/**
 * Finds out what became of a login that the server refused, see [AccountStore.onRefused], by asking the same server.
 * Throws if it can't be reached or can't tell now, and then the account stays as it is.
 */
suspend fun AccountStore.onRefused(refused: Account, refusal: ZulipException, httpClient: HttpClient) =
    onRefused(refused, refusal) { credentials ->
        try {
            ZulipApi(httpClient, credentials).ownUser().userId == refused.userId
        } catch (e: ZulipException) {
            if (!e.isLoginRefused) throw e
            false
        }
    }
