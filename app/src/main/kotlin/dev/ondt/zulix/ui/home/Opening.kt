package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.LeftScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
class OpeningSettings @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("opening") }

    private val _choice = MutableStateFlow<Opening?>(null)

    /** Null for a moment at startup. Changes show at once and are saved in the background. */
    val choice: StateFlow<Opening?> = _choice.asStateFlow()

    /** By [AccountKey.name]. */
    private val lastTabs = ConcurrentHashMap<String, LastTab>()

    /** By [AccountKey.name], as [LeftScreens.encode] writes them. */
    private val lastScreens = ConcurrentHashMap<String, String>()

    /** The tab last shown in any account since Zulix started. */
    @Volatile var latestTab: HomeView? = null
        private set

    val loading = scope.launch {
        val saved = try {
            store.data.first()
        } catch (_: IOException) {
            emptyPreferences() // the defaults
        }
        for ((key, value) in saved.asMap()) {
            if (key.name.startsWith(LAST_TAB)) {
                LastTab.of(value as String)?.let {
                    lastTabs.putIfAbsent(key.name.removePrefix(LAST_TAB), it)
                }
            }
            if (key.name.startsWith(LAST_SCREENS)) lastScreens.putIfAbsent(key.name.removePrefix(LAST_SCREENS), value as String)
        }
        val afterSwitch = AfterSwitch.entries.find { it.name == saved[AFTER_SWITCH] }
        val start = if (saved[START_TAB] == LAST) StartOn.LastScreens else tabOf(saved[START_TAB])?.let(StartOn::Tab)
        _choice.value = Opening(start ?: StartOn.HomeOfAccount, afterSwitch ?: AfterSwitch.START)
    }

    fun change(change: (Opening) -> Opening) {
        _choice.update { it?.let(change) }
        scope.launch {
            store.edit {
                val now = _choice.value ?: return@edit
                when (now.start) {
                    StartOn.HomeOfAccount -> it -= START_TAB
                    StartOn.LastScreens -> it[START_TAB] = LAST
                    is StartOn.Tab -> it[START_TAB] = now.start.view.name
                }
                it[AFTER_SWITCH] = now.afterSwitch.name
            }
        }
    }

    fun lastTab(account: AccountKey): LastTab? = lastTabs[account.name]

    /** You're on [tab] in [account]. */
    fun onTab(account: AccountKey, tab: LastTab) {
        latestTab = tab.view
        if (lastTabs.put(account.name, tab) == tab) return
        scope.launch { store.edit { saved -> lastTabs[account.name]?.let { saved[lastTabKey(account)] = it.toString() } } }
    }

    /** Null if there are none, or none that this version can read. */
    fun lastScreens(account: AccountKey): LeftScreens? = lastScreens[account.name]?.let(LeftScreens::decode)

    fun onScreens(account: AccountKey, screens: LeftScreens) {
        val saved = screens.encode()
        if (lastScreens.put(account.name, saved) == saved) return
        scope.launch { store.edit { all -> lastScreens[account.name]?.let { all[lastScreensKey(account)] = it } } }
    }

    suspend fun delete(account: AccountKey) {
        choice.first { it != null } // or it would be read again from before
        lastTabs -= account.name
        lastScreens -= account.name
        store.edit {
            it -= lastTabKey(account)
            it -= lastScreensKey(account)
        }
    }

    private fun lastTabKey(account: AccountKey) = stringPreferencesKey("$LAST_TAB${account.name}")
    private fun lastScreensKey(account: AccountKey) = stringPreferencesKey("$LAST_SCREENS${account.name}")

    private companion object {
        val START_TAB = stringPreferencesKey("start_tab")
        val AFTER_SWITCH = stringPreferencesKey("after_switch")

        /** Among the names of tabs, for [StartOn.LastScreens]. */
        const val LAST = "LAST_SCREENS"
        const val LAST_TAB = "last_tab "
        const val LAST_SCREENS = "last_screens "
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
