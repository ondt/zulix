package dev.ondt.zulix.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** The organizations you're in with this app, [all] in the order they were added. */
data class OrganizationList(val all: List<Account>, val open: AccountKey?) {
    val hasSeveral get() = all.size > 1

    /** Whether there's a mention or direct message in one that isn't open. */
    val hasNews get() = all.any { it.key != open && it.news.isNotEmpty() }

    /** Where to go from the open one: to the one you were in before. */
    val previous: Account? get() = all.filter { it.key != open && !it.hasEnded }.maxByOrNull { it.openedAt }

    fun find(key: AccountKey?): Account? = all.find { it.key == key }

    /** Whether only the email tells it from another login in the same organization. */
    fun needsEmail(account: Account) = all.count { it.realmUrl == account.realmUrl } > 1

    /** For where only the name has room. The address stands in for it when another organization has the same. */
    fun nameOf(account: Account): String {
        val isAmbiguous = all.any { it.realmUrl != account.realmUrl && it.organization == account.organization }
        val name = if (isAmbiguous) account.serverAddress else account.organization
        return if (needsEmail(account)) "$name (${account.email})" else name
    }
}

@Singleton
class Organizations @Inject constructor(accounts: AccountStore, @AppScope scope: CoroutineScope) {
    /** Null until read, which is before anything of an account shows. */
    val list: StateFlow<OrganizationList?> = combine(accounts.all, accounts.open) { all, open -> OrganizationList(all, open?.key) }
        .stateIn(scope, SharingStarted.Eagerly, null)
}
