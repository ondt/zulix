package dev.ondt.zulix.data

import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject

/**
 * The login that an activity's screens belong to, set just before they show. Their view models
 * take it from here rather than ask which account is open: that can change while a screen opens,
 * and a bubble shows its own.
 */
@ActivityRetainedScoped
class ShownLogin @Inject constructor() {
    /** Null on the login screen. */
    var latest: SessionState.LoggedIn? = null
        private set

    fun set(login: SessionState.LoggedIn) {
        latest = login
    }

    fun get(): SessionState.LoggedIn = checkNotNull(latest) { "Not logged in" }
}
