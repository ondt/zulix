package dev.ondt.zulix.data

import dev.ondt.zulix.core.content.loginIn
import dev.ondt.zulix.core.content.sendsLoginTo
import dev.ondt.zulix.core.content.withLoginOf
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

/**
 * Uploaded files need a login. Sends the one that the address names ([withLoginOf]), and only to
 * that account's own server, never to other hosts. An address that names none gets none. When the
 * server sends the request on to another host, OkHttp takes the login off again.
 */
class UploadAuthInterceptor @Inject constructor(private val accounts: AccountStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val userId = loginIn(request.url.encodedFragment) ?: return chain.proceed(request)
        val account = runBlocking { accounts.all() } // in memory
            .find { it.userId == userId && !it.hasEnded && sendsLoginTo(request.url.toString(), it.realmUrl) }
            ?: return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", Credentials.basic(account.email, account.apiKey))
                .build(),
        )
    }
}
