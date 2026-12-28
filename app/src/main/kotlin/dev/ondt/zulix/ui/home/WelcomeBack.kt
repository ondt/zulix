package dev.ondt.zulix.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.SessionState
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.TextAction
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

    /** Stays, once offered, until [end], so that the list below it doesn't move by itself. */
    fun isOffered(account: AccountKey): Flow<Boolean> = offered.map { account in it }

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
        session.store.caughtUpFlow.first { it }
        val realm = session.state.value ?: return
        val readElsewhere = session.store.newest.value.orEmpty().values
            .any { it.isRead && it.senderId != realm.selfUserId && it.sentAt > since }
        if (realm.unreads.ids.size > MANY_UNREAD && !readElsewhere) offered.update { it + account }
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WelcomeBackCard(realm: RealmState, onMarkRead: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) = Card(
    modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, top = 4.dp, bottom = GroupMargin),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    val count = realm.unreads.ids.size
    // The buttons have 4 dp of their own touch area below them.
    Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.welcome_back),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            // The server lists only the newest ones if there are very many.
            pluralStringResource(
                if (realm.oldUnreadsMissing) R.plurals.welcome_back_at_least else R.plurals.welcome_back_count,
                count,
                count,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextAction(stringResource(R.string.dismiss), onDismiss)
            Button(onMarkRead, ButtonDefaults.shapes()) { Text(stringResource(R.string.inbox_mark_all_read)) }
        }
    }
}

/** Brings the card into view as it comes, but only as long as the list wasn't scrolled. Otherwise it's above what's being read. */
@Composable
internal fun ShowAtTop(list: LazyListState, isShown: Boolean) = LaunchedEffect(list, isShown) {
    if (isShown && !list.lastScrolledForward && !list.lastScrolledBackward) list.requestScrollToItem(0)
}
