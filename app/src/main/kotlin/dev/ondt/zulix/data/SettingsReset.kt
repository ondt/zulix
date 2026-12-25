package dev.ondt.zulix.data

import dev.ondt.zulix.push.MessageNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Reset all settings": everything chosen in Zulix goes back to how a new install starts, for every account. That's what
 * [ChoiceStores] keeps, and the app icon, which Android keeps. The debug page's options aren't part of it.
 */
@Singleton
class SettingsReset @Inject constructor(
    private val choices: ChoiceStores,
    private val icons: LauncherIcons,
    private val notifications: MessageNotifications,
    @param:AppScope private val scope: CoroutineScope,
) {
    /** Shows at once, and goes on when its screen is left. */
    fun start() {
        scope.launch {
            choices.reset()
            finish()
        }
    }

    /** Goes on with a reset that the end of the app cut off. */
    suspend fun resume() = withContext(Dispatchers.IO) { if (choices.isResetting()) finish() }

    private suspend fun finish() {
        // If one can't be written, the next start tries again.
        if (!choices.save()) return
        icons.reset()
        withContext(Dispatchers.IO) {
            // Their names follow a setting.
            notifications.renameShortcuts()
            choices.endReset()
        }
    }
}
