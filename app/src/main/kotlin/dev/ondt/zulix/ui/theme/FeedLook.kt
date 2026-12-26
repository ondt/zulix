package dev.ondt.zulix.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The backgrounds of messages and of what's between them, in feeds and conversations. [ZulixColors] has the chosen ones,
 * and nothing else knows which are chosen. Messages that mention you are the same in each.
 *
 * TODO: Only one of these will stay. Then its colors go into [ZulixColors], and this file, the parameter of [ZulixTheme]
 * and the row in the settings go.
 */
enum class FeedLook {
    /** Bars darker than messages: they and the gaps above them have the top bar's background, and the messages are blocks on it. */
    MESSAGES,

    /**
     * Bars lighter than messages. The messages and the gaps are one background, with the bars on it. On light it has to be the
     * page, as nothing is lighter than the usual white of messages.
     */
    BARS,

    /** Bars on their messages, one block with them, and the page in the gap above each. */
    GAPS,
    ;

    internal fun backgrounds(palette: Palette): Backgrounds = with(palette) {
        when (this@FeedLook) {
            MESSAGES -> Backgrounds(message = row, bar = page, gap = page)
            BARS -> (if (isDark) row else page).let { Backgrounds(message = it, bar = raised, gap = it) }
            GAPS -> Backgrounds(message = row, bar = raisedOnRow, gap = page)
        }
    }

    internal class Backgrounds(val message: Color, val bar: Color, val gap: Color)
}

/** The chosen [FeedLook], kept on this phone. */
@Singleton
class FeedLooks @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.FEED_LOOK]

    val chosen: StateFlow<FeedLook> = store.state { saved -> FeedLook.entries.find { it.name == saved[LOOK] } ?: FeedLook.MESSAGES }

    fun choose(look: FeedLook) = store.change { it[LOOK] = look.name }

    private companion object {
        val LOOK = stringPreferencesKey("look")
    }
}

@HiltViewModel
class FeedLookViewModel @Inject constructor(private val looks: FeedLooks) : ViewModel() {
    val chosen: StateFlow<FeedLook> = looks.chosen

    fun choose(look: FeedLook) = looks.choose(look)
}
