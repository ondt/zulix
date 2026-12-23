package dev.ondt.zulix.ui.channel

import android.content.Context
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

/** How the switch between a channel's topics and its feed looks ([ViewSwitch]). */
enum class SwitchLook(val height: Dp) {
    /** Both names with icons, at the left edge. It slides away while you scroll down. */
    NAMES(64.dp),

    /** Two icons in the middle, the open one with its name. The name goes while you scroll down. */
    ICONS(56.dp),
}

/**
 * The [SwitchLook] you chose, kept on this phone. Only [ChannelScreen] and its row in the settings read it.
 *
 * TODO: If only one of the two looks stays, this class, its view model and its row in the settings (SwitchLookRow)
 * go, and so do [SwitchLook] and the other look's branches in ViewSwitch.kt.
 */
@Singleton
class SwitchLooks @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("channel_switch") }

    private val _look = MutableStateFlow(SwitchLook.NAMES)
    val look: StateFlow<SwitchLook> = _look.asStateFlow()

    private val loading = scope.launch {
        try {
            store.data.first()[LOOK]?.let { name -> SwitchLook.entries.find { it.name == name } }?.let { _look.value = it }
        } catch (_: IOException) {
            // the default
        }
    }

    /** Shows at once and is saved in the background. */
    fun set(look: SwitchLook) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _look.value = look
            store.edit { it[LOOK] = look.name }
        }
    }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class SwitchLookViewModel @Inject constructor(private val looks: SwitchLooks) : ViewModel() {
    val look: StateFlow<SwitchLook> = looks.look

    fun set(look: SwitchLook) = looks.set(look)
}
