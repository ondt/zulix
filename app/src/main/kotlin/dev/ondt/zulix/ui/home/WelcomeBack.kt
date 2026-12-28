package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.NoticeCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offers to mark everything as read to someone who comes back to more than [MANY_UNREAD] unread messages after [AWAY]
 * (navbar_alerts.ts should_show_bankruptcy_banner). The web app asks the server when you last read anything, which only its
 * page can. Here it's when Zulix was last open, unless a message that came since then was read elsewhere.
 */
@Singleton
class WelcomeBack @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.OPENING]
    private val offered = MutableStateFlow<Set<AccountKey>>(emptySet())

    /** Those that may get it once it's known what came meanwhile. */
    private val awaited = MutableStateFlow<Set<AccountKey>>(emptySet())

    /** Stays, once offered, until [end], so that the list below it doesn't move by itself. */
    fun isOffered(account: AccountKey): Flow<Boolean> = offered.map { account in it }

    /** Whether it's offered or may be in a moment. */
    fun isExpected(account: AccountKey): Boolean = account in offered.value || account in awaited.value

    fun end(account: AccountKey) = offered.update { it - account }

    /** Call while Zulix is on screen with [login]. */
    suspend fun watch(login: SessionState.LoggedIn) {
        val account = login.account.key
        val now = Instant.now()
        val last = store.flow { saved -> saved[key(account)]?.toLongOrNull() }.first()?.let(Instant::ofEpochMilli)
        use(account)
        val since = now - AWAY
        if (last == null || last > since) return
        val session = login.session
        awaited.update { it + account }
        try {
            session.store.caughtUpFlow.first { it }
            val realm = session.state.value ?: return
            val readElsewhere = session.store.newest.value.orEmpty().values
                .any { it.isRead && it.senderId != realm.selfUserId && it.sentAt > since }
            if (realm.unreads.ids.size > MANY_UNREAD && !readElsewhere) offered.update { it + account }
        } finally {
            awaited.update { it - account }
        }
    }

    /** Zulix is open with [account] now, or was until now. */
    fun use(account: AccountKey) = store.change { it[key(account)] = "${System.currentTimeMillis()}" }

    suspend fun delete(account: AccountKey) {
        end(account)
        store.change { it -= key(account) }
        store.save()
    }

    private fun key(account: AccountKey) = stringPreferencesKey("last_use ${account.name}")

    private companion object {
        const val MANY_UNREAD = 500
        val AWAY: Duration = Duration.ofDays(2)
    }
}

/** At the top of the Inbox: see [WelcomeBack]. */
@Composable
internal fun WelcomeBackCard(realm: RealmState, onMarkRead: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) = NoticeCard(
    stringResource(R.string.welcome_back),
    modifier.padding(top = 4.dp),
    onClose = onClose,
    buttons = { MainButton(stringResource(R.string.inbox_mark_all_read), onMarkRead) },
) {
    val count = realm.unreads.ids.size
    // The server lists only the newest ones if there are very many.
    Text(pluralStringResource(if (realm.oldUnreadsMissing) R.plurals.welcome_back_at_least else R.plurals.welcome_back_count, count, count))
}

/** Brings the card into view as it comes, but only as long as the list wasn't scrolled. Otherwise it's above what's being read. */
@Composable
internal fun ShowAtTop(list: LazyListState, isShown: Boolean) = LaunchedEffect(list, isShown) {
    if (isShown && !list.lastScrolledForward && !list.lastScrolledBackward) list.requestScrollToItem(0)
}
