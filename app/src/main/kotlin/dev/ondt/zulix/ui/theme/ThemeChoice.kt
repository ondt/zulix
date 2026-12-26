package dev.ondt.zulix.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.core.model.ColorScheme
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/** Which theme Zulix has on this phone, in all organizations. */
enum class ThemeChoice {
    PHONE,
    LIGHT,
    DARK,

    /** The account's own `color_scheme`, which the web app follows. */
    DESKTOP,
    ;

    /** [account] is the account's own. */
    fun scheme(account: ColorScheme): ColorScheme = when (this) {
        PHONE -> ColorScheme.AUTOMATIC
        LIGHT -> ColorScheme.LIGHT
        DARK -> ColorScheme.DARK
        DESKTOP -> account
    }
}

/** The chosen [ThemeChoice], kept on this phone. */
@Singleton
class ThemeChoices @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.THEME]

    /** Null until read. */
    val chosen: StateFlow<ThemeChoice?> =
        store.stateOnceRead { saved -> ThemeChoice.entries.find { it.name == saved[CHOICE] } ?: ThemeChoice.PHONE }

    /** The open account's own theme as last heard, for while nothing of an account is there yet. */
    val ofAccount: StateFlow<ColorScheme> =
        store.state { saved -> ColorScheme.entries.find { it.name == saved[ACCOUNT] } ?: ColorScheme.AUTOMATIC }

    fun choose(choice: ThemeChoice) = store.change { it[CHOICE] = choice.name }

    /** Keeps [ofAccount] up to date with the open account's [session], for as long as it runs. */
    suspend fun keep(session: ZulipSession) =
        session.state.mapNotNull { it?.settings?.colorScheme }.distinctUntilChanged().collect { scheme ->
            if (scheme != ofAccount.value) store.change { it[ACCOUNT] = scheme.name }
        }

    private companion object {
        val CHOICE = stringPreferencesKey("choice")
        val ACCOUNT = stringPreferencesKey("account_theme") // ChoiceFile.THEME knows it
    }
}

@HiltViewModel
class ThemeViewModel @Inject constructor(private val themes: ThemeChoices) : ViewModel() {
    val chosen: StateFlow<ThemeChoice?> = themes.chosen
    val ofAccount: StateFlow<ColorScheme> = themes.ofAccount

    fun choose(choice: ThemeChoice) = themes.choose(choice)
}

/** The theme for the screens of an account whose own is [account], null while that isn't known. Null until the choice is read. */
@Composable
fun chosenScheme(account: ColorScheme?): ColorScheme? {
    val themes = hiltViewModel<ThemeViewModel>()
    val chosen by themes.chosen.collectAsStateWithLifecycle()
    val last by themes.ofAccount.collectAsStateWithLifecycle()
    return chosen?.scheme(account ?: last)
}
