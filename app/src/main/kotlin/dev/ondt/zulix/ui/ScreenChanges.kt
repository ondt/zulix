package dev.ondt.zulix.ui

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** Tells what's over the screens, such as a sheet, when another screen comes in, for it to leave in the same movement. */
internal class ScreenChanges(private val backStack: List<Any>, private val places: Places<*>) {
    /**
     * Calls [navigate] and waits until the screen it leads to, which is built out of sight first, starts to come in. If it leads
     * to none, such as to another app or the screen that's open, it returns after a moment.
     */
    suspend fun go(navigate: () -> Unit) {
        val top = backStack.lastOrNull()
        val shown = places.shown
        navigate()
        var frames = 0
        while (backStack.lastOrNull() == top) {
            if (frames++ == FRAMES_TO_NAVIGATE) return
            withFrameNanos {}
        }
        withTimeoutOrNull(COMES_WITHIN) { snapshotFlow { places.shown }.first { it != shown } }
    }

    private companion object {
        /** From a change of state to an effect that navigates. */
        const val FRAMES_TO_NAVIGATE = 2

        /** It may have been left again before it came. */
        val COMES_WITHIN = 1.seconds
    }
}

/** Above all organizations, it's of the one that's open. Null while none is. */
internal val LocalScreenChanges = staticCompositionLocalOf<ScreenChanges?> { null }
