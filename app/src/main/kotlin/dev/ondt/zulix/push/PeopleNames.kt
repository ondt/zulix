package dev.ondt.zulix.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.SavedAccounts
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.serializer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Everyone's full name, as a push about a group has only the ids of the people in it, besides the sender's name, and your own
 * picture, which no push has.
 */
@Singleton
class PeopleNames @Inject constructor(@ApplicationContext context: Context) {
    private val names = SavedByAccount(SavedAccounts.folder(context), "names", String.serializer())

    private val bots = SavedByAccount(SavedAccounts.folder(context), "bots", Boolean.serializer())

    /** Only the account's own. */
    private val pictures = SavedByAccount(SavedAccounts.folder(context), "pictures", String.serializer())

    /** Reads a file the first time, so call it off the main thread. */
    fun of(account: AccountKey, userId: Int): String? = names[account][userId]

    /** Whether it's surely someone's name, not a bot's. Reads a file too. */
    fun isPerson(account: AccountKey, userId: Int): Boolean = bots[account][userId] == false

    /** The address of the account's own profile picture. Reads a file too. */
    fun ownPicture(account: AccountKey): String? = pictures[account][account.userId]

    /** Saves the session's names whenever one changes, for as long as it runs. See [SavedById.keep] for [onChange]. */
    suspend fun keep(account: AccountKey, session: ZulipSession, onChange: suspend () -> Boolean) = coroutineScope {
        val users = session.state.filterNotNull()
            .map { it.users }
            // Most changes of the state leave the people as they were, so this spares going over all of them.
            .distinctUntilChanged { old, new -> old === new }
        launch { bots[account].keep(users.map { all -> all.mapValues { (_, user) -> user.isBot } }, onChange) }
        launch {
            pictures[account].keep(users.map { all -> listOfNotNull(all[account.userId]?.avatarUrl).associateBy { account.userId } })
        }
        launch { names[account].keep(users.map { all -> all.mapValues { (_, user) -> user.name } }, onChange) }
    }

    fun clearAllExcept(keep: Set<AccountKey>) {
        names.clearAllExcept(keep)
        bots.clearAllExcept(keep)
        pictures.clearAllExcept(keep)
    }
}
