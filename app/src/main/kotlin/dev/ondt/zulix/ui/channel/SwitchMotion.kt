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
class SwitchMotions @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("topics_feed_motion") }

    private val _chosen = MutableStateFlow(SwitchMotion.SLIDE)
    val chosen: StateFlow<SwitchMotion> = _chosen.asStateFlow()

    private val loading = scope.launch {
        try {
            store.data.first()[MOTION]?.let { name -> SwitchMotion.entries.find { it.name == name } }?.let { _chosen.value = it }
        } catch (_: IOException) {
            // the default
        }
    }

    /** Applies at once and is saved in the background. */
    fun choose(motion: SwitchMotion) {
        scope.launch {
            loading.join() // or it could put the saved one back
            _chosen.value = motion
            store.edit { it[MOTION] = motion.name }
        }
    }

    private companion object {
        val MOTION = stringPreferencesKey("motion")
    }
}

@HiltViewModel
class SwitchMotionViewModel @Inject constructor(private val motions: SwitchMotions) : ViewModel() {
    val chosen: StateFlow<SwitchMotion> = motions.chosen

    fun choose(motion: SwitchMotion) = motions.choose(motion)
}
