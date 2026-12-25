package dev.ondt.zulix.ui.organizations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import dev.ondt.zulix.data.OrganizationList
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.LeftScreens
import dev.ondt.zulix.ui.home.HomeView

/**
 * An account opens with none of its earlier screens, on [tab], or on the one Zulix starts on.
 * [left] is what was open there in an earlier run of the app, and [isOnMore] whether that was on More, from [tab].
 */
class NewStart(val tab: HomeView?, val left: LeftScreens? = null, val isOnMore: Boolean = false)

/**
 * The screens of each account opened since the app started, by [SessionState.LoggedIn.screensKey]. They're kept as Android keeps
 * those of an app it ended, so that another account's take no memory to speak of, and you come back to where you were.
 */
class AccountScreens internal constructor(private val holder: SaveableStateHolder, private val visits: Visits) {
    /** Those on screen, two while one fades in. */
    private val logins = mutableStateMapOf<String, SessionState.LoggedIn>()

    private class Arrival(val isReturn: Boolean, val newStart: NewStart?)

    /** How the accounts opened, until their screens are made, which may be a few frames later. */
    private val arrivals = HashMap<String, Arrival>()

    /**
     * To have it for [Content], also once another is open. As it opens after another, or first of all, [newStart] says
     * whether it starts over. It's told whether there are screens of it, and whether it's the first.
     */
    @Composable
    fun show(login: SessionState.LoggedIn, newStart: (hasScreens: Boolean, isFirst: Boolean) -> NewStart?) {
        val key = login.screensKey
        if (visits.last != key) {
            val hasScreens = key in visits.accounts
            val start = newStart(hasScreens, visits.last == null)
            arrivals[key] = Arrival(hasScreens && start == null, start)
        }
        if (logins[key] !== login) logins[key] = login
        SideEffect {
            visits.last = key
            visits.accounts[key] = login.account.key.id
        }
    }

    /**
     * [content] gets the login, whether another was open since it last showed, the tab to open on, if not the usual one, and how
     * it starts over, if it does.
     */
    @Composable
    fun Content(key: String, content: @Composable (SessionState.LoggedIn, Boolean, HomeView?, NewStart?) -> Unit) {
        val login = logins[key] ?: return
        var built by remember { mutableStateOf(login) }
        // If the app was left while they faded out, they're still there with a session that's over when the account opens
        // again. Without them for a frame, they're made anew from their saved state. A key would lose that.
        if (built !== login) return SideEffect { built = login }
        val arrival = remember { arrivals.remove(key).also { if (it?.newStart != null) holder.removeState(key) } }
        holder.SaveableStateProvider(key) {
            val firstTab by rememberSaveable { mutableStateOf(arrival?.newStart?.tab) }
            content(login, arrival?.isReturn == true, firstTab, arrival?.newStart)
            // A session holds a lot, which may go once its screens have.
            DisposableEffect(login) { onDispose { if (logins[key] === login) logins.remove(key) } }
        }
    }

    /** Forgets the screens of accounts that aren't logged in any more, as the same login may come back later. */
    internal fun forgetAllBut(accountIds: Set<String>) {
        for (key in visits.accounts.filterValues { it !in accountIds }.keys) {
            holder.removeState(key)
            visits.accounts.remove(key)
            logins.remove(key)
        }
    }

    internal class Visits(var last: String?, val accounts: MutableMap<String, String>) {
        companion object {
            val Saver = listSaver<Visits, String>(
                save = { listOf(it.last.orEmpty()) + it.accounts.flatMap { (key, account) -> listOf(key, account) } },
                restore = { saved -> Visits(saved.first(), saved.drop(1).chunked(2).associateTo(mutableMapOf()) { it[0] to it[1] }) },
            )
        }
    }
}

@Composable
fun rememberAccountScreens(organizations: OrganizationList): AccountScreens {
    val holder = rememberSaveableStateHolder()
    val visits = rememberSaveable(saver = AccountScreens.Visits.Saver) { AccountScreens.Visits(null, mutableMapOf()) }
    val screens = remember(holder, visits) { AccountScreens(holder, visits) }
    LaunchedEffect(organizations) { screens.forgetAllBut(organizations.all.filterNot { it.hasEnded }.mapTo(mutableSetOf()) { it.key.id }) }
    return screens
}
