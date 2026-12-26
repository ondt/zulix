package dev.ondt.zulix.ui.theme

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The colors of unread counters, on rows and tabs alike, of the @ beside them and of the time in unread rows. [ZulixColors]
 * has the chosen ones, and nothing else knows which are chosen. What's muted is the same in both.
 *
 * TODO: Only one of these will stay. Then its colors go into [ZulixColors], and this file, the parameter of [ZulixTheme]
 * and the row in the settings (CounterLookRow) go.
 */
enum class CounterLook {
    /** One step from what it's on: violet on rows with something unread, which are violet too, and gray elsewhere. */
    STEP,

    /** One soft violet, wherever it is. */
    EVERYWHERE,
    ;

    internal fun colors(palette: Palette, isOnUnread: Boolean): CounterColors = with(palette) {
        when (this@CounterLook) {
            STEP -> CounterColors(if (isOnUnread) unreadMore else raisedMore, digits = text, mention = quietText, time = quietText)
            EVERYWHERE -> CounterColors(fill = unreadFill, digits = onVioletFill, mention = unreadMark, time = unreadMark)
        }
    }
}

/** The chosen [CounterLook], kept on this phone. */
@Singleton
class CounterLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.COUNTER_LOOK]

    val chosen: StateFlow<CounterLook> =
        store.state { saved -> CounterLook.entries.find { it.name == saved[LOOK] } ?: CounterLook.STEP }

    fun choose(look: CounterLook) = store.change { it[LOOK] = look.name }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class CounterLookViewModel @Inject constructor(private val looks: CounterLooks) : ViewModel() {
    val chosen: StateFlow<CounterLook> = looks.chosen

    fun choose(look: CounterLook) = looks.choose(look)
}
