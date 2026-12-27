package dev.ondt.zulix.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.PackageManager.DONT_KILL_APP
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.content.pm.ShortcutManagerCompat.FLAG_MATCH_CACHED
import androidx.core.content.pm.ShortcutManagerCompat.FLAG_MATCH_DYNAMIC
import androidx.core.content.pm.ShortcutManagerCompat.FLAG_MATCH_PINNED
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app icons to choose from. Each is an activity alias in the manifest, [alias], and the first is the one
 * enabled there. The names of the aliases must never change, as launchers remember them.
 */
enum class LauncherIcon(val alias: String, @param:StringRes val title: Int, @param:DrawableRes val picture: Int) {
    ZULIX("dev.ondt.zulix.MainActivity", R.string.app_name, R.mipmap.ic_launcher),
    OCTOPUS_PEACH(
        "dev.ondt.zulix.OctopusPeachIcon",
        R.string.settings_app_icon_octopus_peach,
        R.mipmap.ic_launcher_octopus_peach,
    ),
    OCTOPUS_DARK(
        "dev.ondt.zulix.OctopusDarkIcon",
        R.string.settings_app_icon_octopus_dark,
        R.mipmap.ic_launcher_octopus_dark,
    ),
    OCTOPUS_VIOLET(
        "dev.ondt.zulix.OctopusVioletIcon",
        R.string.settings_app_icon_octopus_violet,
        R.mipmap.ic_launcher_octopus_violet,
    ),
}

/** Reads and changes which [LauncherIcon] is enabled. Android keeps that, so nothing here is saved. */
@Singleton
class LauncherIcons @Inject constructor(@ApplicationContext private val context: Context, @AppScope private val scope: CoroutineScope) {
    private val packages = context.packageManager
    private val changing = Mutex()

    private val _chosen = MutableStateFlow<LauncherIcon?>(null)

    /** Null until it has been read. */
    val chosen: StateFlow<LauncherIcon?> = _chosen.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { changing.withLock { _chosen.value = read() } }
    }

    fun choose(icon: LauncherIcon) {
        scope.launch(Dispatchers.IO) { changing.withLock { change(icon) } }
    }

    /** Back to the icon of a new install. Returns once Android has it. */
    suspend fun reset() = set(LauncherIcon.entries.first())

    /** Like [choose], but returns once Android has it. */
    suspend fun set(icon: LauncherIcon) = withContext(Dispatchers.IO) { changing.withLock { if (read() != icon) change(icon) } }

    suspend fun awaitChosen(): LauncherIcon = chosen.filterNotNull().first()

    private fun change(icon: LauncherIcon) {
        runCatching { enable(icon) }.onFailure { Log.w("LauncherIcons", "Couldn't change the app icon: ${it::class.simpleName}") }
        _chosen.value = read()
    }

    private fun read() = LauncherIcon.entries.find {
        packages.getComponentEnabledSetting(it.component) == COMPONENT_ENABLED_STATE_ENABLED
    } ?: LauncherIcon.entries.first()

    /**
     * The new alias is on before the old one goes off, as what still names the old one has to move first. The first
     * icon goes back to what the manifest says, so then nothing is changed from it anymore.
     */
    private fun enable(icon: LauncherIcon) {
        val first = LauncherIcon.entries.first()
        icon.set(if (icon == first) COMPONENT_ENABLED_STATE_DEFAULT else COMPONENT_ENABLED_STATE_ENABLED)
        moveShortcuts(icon)
        nameTask(icon)
        for (other in LauncherIcon.entries - icon) {
            other.set(if (other == first) COMPONENT_ENABLED_STATE_DISABLED else COMPONENT_ENABLED_STATE_DEFAULT)
        }
    }

    private fun LauncherIcon.set(state: Int) = packages.setComponentEnabledSetting(component, state, DONT_KILL_APP)

    /**
     * Android disables the conversations' shortcuts, which their notifications and bubbles need, together with the
     * alias they were published under. Those from before the aliases also open [LauncherIcon.ZULIX]'s by its name
     * instead of the activity itself.
     */
    private fun moveShortcuts(icon: LauncherIcon) {
        val shortcuts = ShortcutManagerCompat.getShortcuts(context, FLAG_MATCH_DYNAMIC or FLAG_MATCH_PINNED or FLAG_MATCH_CACHED)
        if (shortcuts.isEmpty()) return
        context.getSystemService(ShortcutManager::class.java).updateShortcuts(
            shortcuts.distinctBy { it.id }.map {
                ShortcutInfo.Builder(context, it.id)
                    .setActivity(icon.component)
                    .setIntent(Intent(it.intent).setClass(context, ZulixActivity::class.java))
                    .build()
            },
        )
    }

    /** Names the task on screen after the chosen icon's alias, if it isn't the default icon. */
    fun nameTask() {
        scope.launch(Dispatchers.IO) {
            changing.withLock {
                val icon = read()
                if (icon != LauncherIcon.entries.first()) runCatching { nameTask(icon) }
            }
        }
    }

    /**
     * Opens the activity again by the alias. It's a single task already on screen, so this only changes the task's
     * name, which its relinquishTaskIdentity in the manifest allows. The recent apps show that alias's icon, and
     * Android closes a task named after an alias that gets disabled, even with [DONT_KILL_APP].
     */
    private fun nameTask(icon: LauncherIcon) =
        context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(icon.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private val LauncherIcon.component get() = ComponentName(context, alias)
}
