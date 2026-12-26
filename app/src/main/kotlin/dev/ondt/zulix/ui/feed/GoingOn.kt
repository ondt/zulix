package dev.ondt.zulix.ui.feed

import androidx.annotation.StringRes
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What leads to the next unread conversation from the end of one, besides its menu and the swipe on its top bar. */
enum class EndOfUnread(@param:StringRes val title: Int, @param:StringRes val summary: Int?) {
    /** The button that goes down becomes an arrow to the right. */
    ARROW(R.string.going_on_arrow, R.string.going_on_arrow_summary),
    PULL(R.string.going_on_pull, R.string.going_on_pull_summary),
    OFF(R.string.going_on_off, null),
}

/** How you go on through unread messages, and from a conversation you've read to the next. */
data class GoingOnChoices(
    val end: EndOfUnread = EndOfUnread.ARROW,
    val step: ReadingStep = ReadingStep.ONE,
    /** Whether the button opens a long message that's cut short. */
    val opensLong: Boolean = true,
    /** Whether the arrow to the right ignores taps at first. */
    val hasPause: Boolean = true,
    val hasSwipe: Boolean = true,
)

/** Kept on this phone. */
@Singleton
class GoingOn @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.GOING_ON]

    val choices: StateFlow<GoingOnChoices> = store.state { it.choices() }

    fun change(change: (GoingOnChoices) -> GoingOnChoices) = store.change {
        val now = change(it.choices())
        it[END] = now.end.name
        it[STEP] = now.step.name
        it[OPENS_LONG] = now.opensLong
        it[PAUSE] = now.hasPause
        it[SWIPE] = now.hasSwipe
    }

    /** Whether it was told that holding the button goes to the newest message. */
    val knowsHold: StateFlow<Boolean> = store.state { it[KNOWS_HOLD] ?: false }

    fun setKnowsHold() = store.change { it[KNOWS_HOLD] = true }

    private fun Preferences.choices(): GoingOnChoices {
        val default = GoingOnChoices()
        return GoingOnChoices(
            EndOfUnread.entries.find { it.name == this[END] } ?: default.end,
            ReadingStep.entries.find { it.name == this[STEP] } ?: default.step,
            this[OPENS_LONG] ?: default.opensLong,
            this[PAUSE] ?: default.hasPause,
            this[SWIPE] ?: default.hasSwipe,
        )
    }

    private companion object {
        val END = stringPreferencesKey("end")
        val STEP = stringPreferencesKey("step")
        val OPENS_LONG = booleanPreferencesKey("opens_long")
        val PAUSE = booleanPreferencesKey("pause")
        val SWIPE = booleanPreferencesKey("swipe")
        val KNOWS_HOLD = booleanPreferencesKey("knows_hold")
    }
}

@HiltViewModel
class GoingOnViewModel @Inject constructor(private val goingOn: GoingOn) : ViewModel() {
    val choices: StateFlow<GoingOnChoices> = goingOn.choices

    fun change(change: (GoingOnChoices) -> GoingOnChoices) = goingOn.change(change)
}
