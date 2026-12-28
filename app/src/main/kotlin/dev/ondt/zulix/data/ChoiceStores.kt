package dev.ondt.zulix.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every file with something a person chooses in Zulix, which [ChoiceStores] opens. "Reset all settings" empties all of
 * them, so a new one is reset without anything else. What isn't a choice needs a key that [stays] knows. [fileName]
 * never changes. `nix run .#check` fails on a preferences file that's opened anywhere else, but for the few without choices.
 */
enum class ChoiceFile(
    val fileName: String,
    val stays: (key: String) -> Boolean = { false },
    /** What's no use on another phone, so an export leaves it out. */
    val isOfPhone: (key: String) -> Boolean = { false },
) {
    TABS("settings"),

    /** The screens that accounts were last on, the channels last opened and when that was aren't chosen. */
    OPENING(
        "opening",
        stays = { name -> listOf("last_tab ", "last_screens ", "last_channels ", "last_use ").any(name::startsWith) },
        isOfPhone = { it.startsWith("last_use ") },
    ),

    /** The account's theme isn't chosen here. */
    THEME("theme", stays = { it == "account_theme" }),

    /** The Inbox had a choice of its own up to 0.153, which nothing reads any more. */
    CHANNEL_TAPS("channel_touch", isOfPhone = { it == "inbox" }),
    SWITCH_MOTION("topics_feed_motion"),
    RESOLVED_CHECK("resolved_check"),
    NEW_MESSAGE("new_message"),
    SEARCH_LOOK("search_look"),
    PROFILE_LOOK("profile_look"),
    FEED_LOOK("feed_look"),
    COUNTER_LOOK("counter_look"),
    MESSAGE_FONT("message_font"),
    BOUNCY_ANIMATIONS("bouncy_animations"),
    DIFFERENCES("web_differences"),
    INBOX_INDENT("inbox_indent"),
    SHORTCUT_NAMES("shortcut_names"),

    /** What was counted for the quick reactions stays. */
    MESSAGE_MENU("message_menu", stays = { it.startsWith("counted_reactions ") }),

    /** The keyboard's height is the phone's. */
    MESSAGE_BOX("message_box", stays = { it.startsWith("keyboard_height_") }, isOfPhone = { it.startsWith("keyboard_height_") }),
    MARK_READ("mark_read"),
    UNREAD_NOTE("unread_note"),
    GOING_ON("going_on"),
    LINKS("links"),
    TOPIC_LINKS("topic_links"),
    RECENT("recent_view"),
    INBOX("inbox_view"),
    TAB_FILTERS("tab_filters"),
    TOPIC_LISTS("topic_views"),
    QUESTIONS_OFF("questions"),
}

/** Opens each [ChoiceFile] once, and resets them all. */
@Singleton
class ChoiceStores @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:AppScope private val scope: CoroutineScope,
) {
    /** There from the start of a reset to its end. If the app ends in between, the next start goes on with it. */
    private val mark by lazy { mark(context) }

    private val stores = ConcurrentHashMap<ChoiceFile, ChoiceStore>()

    operator fun get(file: ChoiceFile): ChoiceStore = stores.computeIfAbsent(file) {
        ChoiceStore(it, preferencesStore(context, it.fileName), scope, ::isResetting)
    }

    /** Until all are read, screens would show defaults that change right after. */
    suspend fun awaitRead() = ChoiceFile.entries.map(::get).forEach { it.loading.join() }

    val areRead: Boolean get() = ChoiceFile.entries.all { get(it).loading.isCompleted }

    /** Reads the disk. */
    fun isResetting(): Boolean = mark.exists()

    /** Everything chosen goes back to its default, on the screens at once. Then [save] and [endReset] have to follow. */
    fun reset() {
        try {
            mark.createNewFile()
        } catch (e: IOException) {
            Log.w("ChoiceStores", "Couldn't mark the reset", e)
        }
        ChoiceFile.entries.map(::get).forEach(ChoiceStore::reset)
    }

    /** Returns once every change so far is on the phone, or false if one couldn't be written. */
    suspend fun save(): Boolean = ChoiceFile.entries.map { get(it).save() }.all { it }

    fun endReset() {
        mark.delete()
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun choiceStores(): ChoiceStores
    }

    companion object {
        private fun mark(context: Context) = File(context.filesDir, "resetting_settings")

        /** Other choices are about to take the place of those that were to be reset. Before anything opens them. */
        internal fun forgetReset(context: Context) {
            mark(context).delete()
        }

        fun get(context: Context): ChoiceStores =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).choiceStores()
    }
}

/** One [file] of choices. Changes count at once, everywhere, and are saved in the background in their order. */
class ChoiceStore internal constructor(
    private val file: ChoiceFile,
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
    isResetting: () -> Boolean,
) {
    private val _all = MutableStateFlow<Preferences?>(null)

    /** All that's chosen, or null until it's read. */
    val all: StateFlow<Preferences?> = _all.asStateFlow()

    /** What brings the [state]s up to date. */
    private val followers = ArrayList<(Preferences) -> Unit>()

    /** Changes from before it was read. */
    private val early = ArrayList<(MutablePreferences) -> Unit>()

    private val saving = Mutex()

    /** What the file has. Only touched while [saving]. */
    private var saved: Preferences? = null

    /** Once it ends, every [state] has what was saved. */
    val loading = scope.launch {
        val read = try {
            store.data.first()
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't read ${file.fileName}", e)
            emptyPreferences()
        }
        saving.withLock { saved = read }
        val isUnfinished = isResetting()
        synchronized(followers) {
            show(read.toMutablePreferences().also { if (isUnfinished) it.clearChoices() }.also { now -> early.forEach { it(now) } })
            early.clear()
        }
        save()
    }

    private fun show(now: Preferences) {
        val all = now.toPreferences()
        _all.value = all
        followers.forEach { it(all) }
    }

    /**
     * What [read] makes of it, always up to date once a change returns. Until it's read, the default. For as long as the app
     * runs, so never for a screen.
     */
    fun <T> state(read: (Preferences) -> T): StateFlow<T> = synchronized(followers) {
        val state = MutableStateFlow(read.of(_all.value ?: emptyPreferences()))
        followers += { state.value = read.of(it) }
        state.asStateFlow()
    }

    /** The same, but null until it's read. */
    fun <T : Any> stateOnceRead(read: (Preferences) -> T): StateFlow<T?> = synchronized(followers) {
        val state = MutableStateFlow(_all.value?.let { read.of(it) })
        followers += { state.value = read.of(it) }
        state.asStateFlow()
    }

    /** The same for a screen or a session. Starts once it's read. */
    fun <T> flow(read: (Preferences) -> T): Flow<T> = all.filterNotNull().map { read.of(it) }.distinctUntilChanged()

    /** The default if an imported file had a value of another type. The app couldn't start with it. */
    private fun <T> ((Preferences) -> T).of(all: Preferences): T = try {
        this(all)
    } catch (_: ClassCastException) {
        Log.w(TAG, "${file.fileName} has a value of another type")
        this(emptyPreferences())
    }

    fun change(change: (MutablePreferences) -> Unit) {
        synchronized(followers) {
            val now = _all.value
            if (now == null) early += change else show(now.toMutablePreferences().also(change))
        }
        scope.launch { save() }
    }

    internal fun reset() = change { it.clearChoices() }

    private fun MutablePreferences.clearChoices() = asMap().keys.filterNot { file.stays(it.name) }.forEach { remove(it) }

    /** Returns once every change so far is on the phone, or false if it couldn't be written. */
    suspend fun save(): Boolean {
        all.filterNotNull().first() // before the lock, which reading it needs too
        return saving.withLock { write(checkNotNull(_all.value)) }
    }

    private suspend fun write(now: Preferences): Boolean {
        if (now == saved) return true
        return try {
            store.updateData { now }
            saved = now
            true
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't save ${file.fileName}", e)
            false
        }
    }

    private companion object {
        const val TAG = "ChoiceStore"
    }
}
