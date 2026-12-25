package dev.ondt.zulix.ui.home

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LeftScreens
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** What shows after you choose another organization in Zulix. */
enum class AfterSwitch {
    /** What a start of Zulix shows. */
    START,

    /** The tab you were on in the organization before. */
    SAME_TAB,

    /** The screens you left there. */
    LAST,
}

/** What a start of Zulix shows. */
sealed interface StartOn {
    /** The account's home view. */
    data object HomeOfAccount : StartOn

    /** The screens you left. */
    data object LastScreens : StartOn

    data class Tab(val view: HomeView) : StartOn
}

data class Opening(val start: StartOn = StartOn.HomeOfAccount, val afterSwitch: AfterSwitch = AfterSwitch.START)

/** The tab that was open, or the one before More if [isOnMore]. */
data class LastTab(val view: HomeView, val isOnMore: Boolean) {
    override fun toString() = if (isOnMore) "${view.name} $MORE" else view.name

    companion object {
        private val MORE = HomeView.MORE.name

        fun of(saved: String): LastTab? = tabOf(saved.substringBefore(' '))?.let { LastTab(it, saved.endsWith(" $MORE")) }
    }
}

private fun tabOf(name: String?) = HomeView.choosable.find { it.name == name }

/** What Zulix opens with, the same for every account, and the screens each account was last on. Kept on this phone. */
@Singleton
class OpeningSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.OPENING]

    /** Null for a moment at startup. */
    val choice: StateFlow<Opening?> = store.stateOnceRead(::read)

    /** The tab last shown in any account since Zulix started. */
    @Volatile var latestTab: HomeView? = null
        private set

    private fun read(saved: Preferences): Opening {
        val afterSwitch = AfterSwitch.entries.find { it.name == saved[AFTER_SWITCH] }
        val start = if (saved[START_TAB] == LAST) StartOn.LastScreens else tabOf(saved[START_TAB])?.let(StartOn::Tab)
        return Opening(start ?: StartOn.HomeOfAccount, afterSwitch ?: AfterSwitch.START)
    }

    fun change(change: (Opening) -> Opening) = store.change {
        val now = change(read(it))
        when (now.start) {
            StartOn.HomeOfAccount -> it -= START_TAB
            StartOn.LastScreens -> it[START_TAB] = LAST
            is StartOn.Tab -> it[START_TAB] = now.start.view.name
        }
        it[AFTER_SWITCH] = now.afterSwitch.name
    }

    fun lastTab(account: AccountKey): LastTab? = store.all.value?.get(lastTabKey(account))?.let(LastTab::of)

    /** You're on [tab] in [account]. */
    fun onTab(account: AccountKey, tab: LastTab) {
        latestTab = tab.view
        store.change { it[lastTabKey(account)] = tab.toString() }
    }

    /** Null if there are none, or none that this version can read. */
    fun lastScreens(account: AccountKey): LeftScreens? = store.all.value?.get(lastScreensKey(account))?.let(LeftScreens::decode)

    fun onScreens(account: AccountKey, screens: LeftScreens) {
        val saved = screens.encode()
        store.change { it[lastScreensKey(account)] = saved }
    }

    suspend fun delete(account: AccountKey) {
        store.change {
            it -= lastTabKey(account)
            it -= lastScreensKey(account)
        }
        store.save()
    }

    private fun lastTabKey(account: AccountKey) = stringPreferencesKey("last_tab ${account.name}")
    private fun lastScreensKey(account: AccountKey) = stringPreferencesKey("last_screens ${account.name}")

    private companion object {
        val START_TAB = stringPreferencesKey("start_tab")
        val AFTER_SWITCH = stringPreferencesKey("after_switch")

        /** Among the names of tabs, for [StartOn.LastScreens]. */
        const val LAST = "LAST_SCREENS"
    }
}

/** What the settings show of it. */
data class OpeningChoices(
    val opening: Opening = Opening(),
    /** The tabs there are, without More. */
    val tabs: List<HomeView> = HomeView.defaultTabs,
    /** What the account's home view opens now, or null before that's known. */
    val desktop: HomeView? = null,
)

@HiltViewModel
class OpeningViewModel @Inject constructor(shown: ShownLogin, private val settings: OpeningSettings, homeTabs: HomeTabs) : ViewModel() {
    private val realm = shown.get().session.state

    val choices: StateFlow<OpeningChoices> = combine(settings.choice, homeTabs.chosen, realm) { opening, layout, realm ->
        val tabs = layout?.tabs ?: HomeView.defaultTabs
        choices(opening, tabs, realm?.settings?.homeView)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        choices(settings.choice.value, homeTabs.chosen.value?.tabs ?: HomeView.defaultTabs, realm.value?.settings?.homeView),
    )

    /** A tab that was removed counts as not chosen, as when Zulix opens. */
    private fun choices(opening: Opening?, tabs: List<HomeView>, homeView: String?): OpeningChoices {
        val now = opening ?: Opening()
        val isGone = now.start is StartOn.Tab && now.start.view !in tabs
        return OpeningChoices(
            if (isGone) now.copy(start = StartOn.HomeOfAccount) else now,
            tabs,
            homeView?.let { HomeView.start(tabs, it) },
        )
    }

    fun setStart(start: StartOn) = settings.change { it.copy(start = start) }

    fun setAfterSwitch(choice: AfterSwitch) = settings.change { it.copy(afterSwitch = choice) }
}
