package dev.ondt.zulix.ui.channel

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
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
class ResolvedChecks @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("resolved_check") }

    private val _place = MutableStateFlow(ResolvedCheck.AT_END)
    val place: StateFlow<ResolvedCheck> = _place.asStateFlow()

    private val loading = scope.launch {
        try {
            store.data.first()[PLACE]?.let { name -> ResolvedCheck.entries.find { it.name == name } }?.let { _place.value = it }
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun set(place: ResolvedCheck) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _place.value = place
            store.edit { it[PLACE] = place.name }
        }
    }

    private companion object {
        val PLACE = stringPreferencesKey("place")
    }
}

@HiltViewModel
class ResolvedCheckViewModel @Inject constructor(private val checks: ResolvedChecks) : ViewModel() {
    val place: StateFlow<ResolvedCheck> = checks.place

    fun set(place: ResolvedCheck) = checks.set(place)
}
