package dev.ondt.zulix.ui.organizations

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.defaultViewModelCreationExtras
import androidx.lifecycle.defaultViewModelProviderFactory
import androidx.lifecycle.viewmodel.ViewModelStoreProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.savedstate.savedState
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.data.ShownLogin

/**
 * The view models of each login's screens, for as long as those show, and through a turn of the phone. The activity's own
 * store would keep what it has for a login until the activity ends, and with it the whole session.
 */
class LoginStores : ViewModel() {
    private class Entry(val login: SessionState.LoggedIn) {
        val store = ViewModelStore()
    }

    /** By [SessionState.LoggedIn.screensKey]. */
    private val entries = HashMap<String, Entry>()

    /** Clears those of an earlier session of the same login. */
    internal fun of(login: SessionState.LoggedIn): ViewModelStore {
        val old = entries[login.screensKey]
        if (old?.login === login) return old.store
        old?.store?.clear()
        return Entry(login).also { entries[login.screensKey] = it }.store
    }

    internal fun clear(login: SessionState.LoggedIn) {
        if (entries[login.screensKey]?.login === login) entries.remove(login.screensKey)?.store?.clear()
    }

    override fun onCleared() = entries.values.forEach { it.store.clear() }
}

/** For the view models of the screens of [login], which find it as their [ShownLogin]. They're cleared when it leaves the screen. */
@Composable
fun rememberLoginStores(login: SessionState.LoggedIn): ViewModelStoreProvider {
    val stores = viewModel { LoginStores() }
    val activity = LocalActivity.current
    val parent = LocalViewModelStoreOwner.current
    DisposableEffect(stores, login) {
        onDispose { if (activity?.isChangingConfigurations != true) stores.clear(login) }
    }
    return remember(stores, login, parent) {
        ViewModelStoreProvider(
            parentStore = stores.of(login),
            defaultArgs = savedState { putString(ShownLogin.KEY, login.screensKey) },
            defaultCreationExtras = parent.defaultViewModelCreationExtras,
            defaultFactory = parent.defaultViewModelProviderFactory,
        )
    }
}
