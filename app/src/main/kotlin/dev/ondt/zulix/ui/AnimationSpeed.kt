package dev.ondt.zulix.ui

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.DebugOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration

/**
 * How much longer than usual animations take: Android's own setting, as Compose has it by itself, and on top of it
 * [dev.ondt.zulix.data.DebugSettings.animationSpeed]. With animations turned off in Android it's 0 at any speed.
 *
 * Compose multiplies every animation in a window by it, in dialogs, sheets and menus too, but not flings.
 */
@Singleton
class AnimationSpeed @Inject constructor(@ApplicationContext context: Context, options: DebugOptions, @AppScope scope: CoroutineScope) :
    MotionDurationScale {
    private val resolver = context.contentResolver
    private var system by mutableFloatStateOf(readSystem())
    private var speed by mutableFloatStateOf(options.effective.value.animationSpeed)

    override val scaleFactor get() = system / speed

    /** The same, but with Android's setting counting as [least] if it's less. With animations turned off it's still 0. */
    fun atLeast(least: Float) = object : MotionDurationScale {
        override val scaleFactor get() = if (system == 0f) 0f else system.coerceAtLeast(least) / speed
    }

    init {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                system = readSystem()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        scope.launch { options.effective.map { it.animationSpeed }.distinctUntilChanged().collect { speed = it } }
    }

    private fun readSystem() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

    /** What runs the composition of [activity], as Compose makes it by itself, but with this scale. */
    fun recomposerFor(activity: ComponentActivity): Recomposer =
        activity.findViewById<View>(android.R.id.content).createLifecycleAwareWindowRecomposer(this, activity.lifecycle)
}

/** For waiting for something that an animation has to end for: longer while animations are slow, but never shorter. */
suspend fun Duration.withSlowAnimations(): Duration =
    this * (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f).coerceAtLeast(1f).toDouble()
