package dev.ondt.zulix.ui.channel

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Where a read topic in a channel's list of topics has its check once it's resolved. Everywhere else it's before the name. */
enum class ResolvedCheck {
    /** Among the row's other icons. */
    AT_END,

    /** As new topics have it. */
    BEFORE_NAME,
}

/**
 * The [ResolvedCheck] you chose, kept on this phone. Only the list of topics and its row in the settings read it.
 *
 * TODO: Only one of the two will stay. Then this file and its row in the settings (ResolvedCheckRow) go, and so does
 * the other one's branch in TopicRow.kt.
 */
@Singleton
class ResolvedChecks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.RESOLVED_CHECK]

    val place: StateFlow<ResolvedCheck> =
        store.state { saved -> ResolvedCheck.entries.find { it.name == saved[PLACE] } ?: ResolvedCheck.AT_END }

    fun set(place: ResolvedCheck) = store.change { it[PLACE] = place.name }

    private companion object {
        val PLACE = stringPreferencesKey("place")
    }
}

@HiltViewModel
class ResolvedCheckViewModel @Inject constructor(private val checks: ResolvedChecks) : ViewModel() {
    val place: StateFlow<ResolvedCheck> = checks.place

    fun set(place: ResolvedCheck) = checks.set(place)
}
