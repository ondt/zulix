package dev.ondt.zulix.data

import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.scopes.ActivityRetainedScoped
import dagger.hilt.android.scopes.ViewModelScoped
import java.lang.ref.WeakReference
import javax.inject.Inject

/** The logins an activity has shown, for [ShownLogin]. The screens keep those in use, this doesn't. */
@ActivityRetainedScoped
class ShownLogins @Inject constructor() {
    private val logins = HashMap<String, WeakReference<SessionState.LoggedIn>>()

    /** Before its screens show. */
    fun add(login: SessionState.LoggedIn) {
        logins[login.screensKey] = WeakReference(login)
    }

    operator fun get(screensKey: String): SessionState.LoggedIn? = logins[screensKey]?.get()
}

/**
 * The login that a view model's screen belongs to, whichever account is open or on screen otherwise: another one can open
 * meanwhile, two show while one fades in, and a bubble shows its own.
 */
@ViewModelScoped
class ShownLogin @Inject constructor(state: SavedStateHandle, logins: ShownLogins) {
    /** Null outside a login's screens. */
    val orNull: SessionState.LoggedIn? = state.get<String>(KEY)?.let(logins::get)

    fun get(): SessionState.LoggedIn = checkNotNull(orNull) { "Not logged in" }

    companion object {
        /** What the owner of a screen's view models has for them by default: the [SessionState.LoggedIn.screensKey]. */
        const val KEY = "dev.ondt.zulix.login"
    }
}
