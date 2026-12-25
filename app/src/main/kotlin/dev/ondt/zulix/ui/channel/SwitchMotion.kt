package dev.ondt.zulix.ui.channel

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** What a tap on the switch between a channel's topics and its feed does ([ViewSwitching]). A swipe follows the finger in all of them. */
enum class SwitchMotion {
    /** The whole width, in the time Android's setting for animations leaves it. */
    SLIDE,

    /** The same, but never shorter than with that setting at 0.5. */
    SLIDE_FROM_HALF,

    /** The same, but never shorter than with that setting at 1. */
    SLIDE_FROM_FULL,

    /** Like opening a screen: a small part of the width and a crossfade. */
    SMALL,
    ;

    /** The least Android's setting counts as. */
    val leastScale: Float
        get() = when (this) {
            SLIDE, SMALL -> 0f
            SLIDE_FROM_HALF -> 0.5f
            SLIDE_FROM_FULL -> 1f
        }
}

/**
 * The [SwitchMotion] you chose, kept on this phone.
 *
 * TODO: Only one of them will stay. Then this file and its row in the settings (SwitchMotionRow) go, and so do from
 * ViewSwitching.kt what fades if SMALL goes, or what slides if it stays, and AnimationSpeed.atLeast without a least scale.
 */
@Singleton
class SwitchMotions @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.SWITCH_MOTION]

    val chosen: StateFlow<SwitchMotion> =
        store.state { saved -> SwitchMotion.entries.find { it.name == saved[MOTION] } ?: SwitchMotion.SLIDE }

    fun choose(motion: SwitchMotion) = store.change { it[MOTION] = motion.name }

    private companion object {
        val MOTION = stringPreferencesKey("motion")
    }
}

@HiltViewModel
class SwitchMotionViewModel @Inject constructor(private val motions: SwitchMotions) : ViewModel() {
    val chosen: StateFlow<SwitchMotion> = motions.chosen

    fun choose(motion: SwitchMotion) = motions.choose(motion)
}
