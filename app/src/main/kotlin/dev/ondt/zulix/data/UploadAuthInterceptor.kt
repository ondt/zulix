package dev.ondt.zulix.data

import dev.ondt.zulix.core.content.isSameOrigin
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Provider

/** Uploaded images need a login. Sends it to your own server only, never to other hosts. */
class UploadAuthInterceptor @Inject constructor(
    private val sessions: Provider<SessionManager>,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val account = (sessions.get().state.value as? SessionState.LoggedIn)?.account
        if (account == null || !request.url.encodedPath.startsWith("/user_uploads/") ||
            !isSameOrigin(request.url.toString(), account.realmUrl)) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder()
            .header("Authorization", Credentials.basic(account.email, account.apiKey))
            .build())
    }
}
