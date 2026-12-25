package dev.ondt.zulix.push

import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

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
