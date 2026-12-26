package dev.ondt.zulix.ui

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Where web pages open that no other app is made for. */
enum class LinkBrowser {
    /** A tab of the browser on top of Zulix (a Custom Tab). */
    TAB,

    /** The browser itself, as an app of its own. */
    APP,
}

/** The chosen [LinkBrowser], kept on this phone. */
@Singleton
class LinkBrowsers @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.LINKS]

    val chosen: StateFlow<LinkBrowser> =
        store.state { saved -> LinkBrowser.entries.find { it.name == saved[BROWSER] } ?: LinkBrowser.TAB }

    fun choose(browser: LinkBrowser) = store.change { it[BROWSER] = browser.name }

    private companion object {
        val BROWSER = stringPreferencesKey("browser")
    }
}

@HiltViewModel
class LinkBrowserViewModel @Inject constructor(private val browsers: LinkBrowsers) : ViewModel() {
    val chosen: StateFlow<LinkBrowser> = browsers.chosen

    fun choose(browser: LinkBrowser) = browsers.choose(browser)
}
