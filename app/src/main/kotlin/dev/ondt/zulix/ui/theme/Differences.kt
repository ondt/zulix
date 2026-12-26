package dev.ondt.zulix.ui.theme

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What Zulix does more correctly than the web app. Each is on until it's turned off in the settings, which gives the web
 * app's behavior. Differences of layout or looks don't belong here. A new one needs a key in [WebDifferences] and a switch.
 */
data class Differences(
    /** Whether the icon behind a topic's name says that it's muted also when only its channel is. */
    val topicsFollowChannel: Boolean = true,
)

/** The [Differences] that are on, kept on this phone. */
@Singleton
class WebDifferences @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.DIFFERENCES]

    val chosen: StateFlow<Differences> = store.state { Differences(topicsFollowChannel = it[TOPICS_FOLLOW_CHANNEL] ?: true) }

    fun choose(differences: Differences) = store.change { it[TOPICS_FOLLOW_CHANNEL] = differences.topicsFollowChannel }

    private companion object {
        val TOPICS_FOLLOW_CHANNEL = booleanPreferencesKey("topics_follow_channel")
    }
}

@HiltViewModel
class DifferencesViewModel @Inject constructor(private val differences: WebDifferences) : ViewModel() {
    val chosen: StateFlow<Differences> = differences.chosen

    fun choose(chosen: Differences) = differences.choose(chosen)
}
