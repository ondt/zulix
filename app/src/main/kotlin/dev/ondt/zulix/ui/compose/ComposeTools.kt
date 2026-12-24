package dev.ondt.zulix.ui.compose

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.Format
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** The tabs of the tray. */
enum class ToolTab(@param:StringRes val title: Int, @param:DrawableRes val icon: Int) {
    ADD(R.string.tray_add, R.drawable.ic_symbol_add),
    FORMAT(R.string.tray_format, R.drawable.ic_symbol_match_case),
    MORE(R.string.tray_more, R.drawable.ic_symbol_more_horiz),
}

/** What's in the tray, in the order it has at first. [id] is what's saved. */
enum class Tool(
    val id: String,
    val tab: ToolTab,
    @param:DrawableRes val icon: Int,
    @param:StringRes val label: Int,
    val format: Format? = null,
    /** What it's called where there's room, and by TalkBack, if [label] is shortened for its tile. */
    @param:StringRes val fullLabel: Int = label,
) {
    PHOTOS("photos", ToolTab.ADD, R.drawable.ic_symbol_image, R.string.tool_photos),
    CAMERA("camera", ToolTab.ADD, R.drawable.ic_symbol_photo_camera, R.string.tool_camera),
    FILES("files", ToolTab.ADD, R.drawable.ic_symbol_attach_file, R.string.tool_files),
    GIF("gif", ToolTab.ADD, R.drawable.ic_symbol_gif_box, R.string.tool_gif),
    VIDEO_CALL("video_call", ToolTab.ADD, R.drawable.ic_symbol_videocam, R.string.tool_video_call),
    VOICE_CALL("voice_call", ToolTab.ADD, R.drawable.ic_symbol_call, R.string.tool_voice_call),
    TIME("time", ToolTab.ADD, R.drawable.ic_symbol_schedule, R.string.tool_time),
    SNIPPETS("snippets", ToolTab.ADD, R.drawable.ic_symbol_chat, R.string.tool_snippets),
    POLL("poll", ToolTab.ADD, R.drawable.ic_symbol_bar_chart, R.string.tool_poll),
    TODO_LIST("todo", ToolTab.ADD, R.drawable.ic_symbol_checklist, R.string.tool_todo),

    BOLD("bold", ToolTab.FORMAT, R.drawable.ic_symbol_format_bold, R.string.tool_bold, Format.BOLD),
    ITALIC("italic", ToolTab.FORMAT, R.drawable.ic_symbol_format_italic, R.string.tool_italic, Format.ITALIC),
    LINK("link", ToolTab.FORMAT, R.drawable.ic_symbol_link, R.string.tool_link),
    CODE("code", ToolTab.FORMAT, R.drawable.ic_symbol_code, R.string.tool_code_block, Format.CODE),
    BULLETS("bullets", ToolTab.FORMAT, R.drawable.ic_symbol_format_list_bulleted, R.string.tool_bullets, Format.BULLETS),
    QUOTE("quote", ToolTab.FORMAT, R.drawable.ic_symbol_format_quote, R.string.tool_quote, Format.QUOTE),
    STRIKE("strike", ToolTab.FORMAT, R.drawable.ic_symbol_strikethrough_s, R.string.tool_strike, Format.STRIKE),
    NUMBERS("numbers", ToolTab.FORMAT, R.drawable.ic_symbol_format_list_numbered, R.string.tool_numbers, Format.NUMBERS),
    SPOILER("spoiler", ToolTab.FORMAT, R.drawable.ic_symbol_top_panel_open, R.string.tool_spoiler, Format.SPOILER),
    MATH("math", ToolTab.FORMAT, R.drawable.ic_symbol_function, R.string.tool_math, Format.MATH),
    INDENT("indent", ToolTab.FORMAT, R.drawable.ic_symbol_format_indent_increase, R.string.tool_indent),
    OUTDENT("outdent", ToolTab.FORMAT, R.drawable.ic_symbol_format_indent_decrease, R.string.tool_outdent),

    PREVIEW("preview", ToolTab.MORE, R.drawable.ic_symbol_visibility, R.string.tool_preview),
    SCHEDULE("schedule", ToolTab.MORE, R.drawable.ic_symbol_calendar_today, R.string.tool_schedule, fullLabel = R.string.schedule_title),
    SEND_TO("send_to", ToolTab.MORE, R.drawable.ic_symbol_forward, R.string.tool_send_to),
    NEW_MESSAGE(
        "new_message",
        ToolTab.MORE,
        R.drawable.ic_symbol_task,
        R.string.tool_new_message,
        fullLabel = R.string.tool_new_message_full,
    ),
    DRAFTS("drafts", ToolTab.MORE, R.drawable.ic_symbol_description, R.string.drafts),
    SCHEDULED(
        "scheduled",
        ToolTab.MORE,
        R.drawable.ic_symbol_calendar_month,
        R.string.tool_scheduled,
        fullLabel = R.string.tool_scheduled_full,
    ),
    ENTER_SENDS("enter_sends", ToolTab.MORE, R.drawable.ic_symbol_keyboard_return, R.string.tool_enter_sends),
    HELP("help", ToolTab.MORE, R.drawable.ic_symbol_question_mark, R.string.tool_help),
    ;

    /** Adds files, which the server may not take. */
    val isFile: Boolean get() = this == PHOTOS || this == CAMERA || this == FILES

    companion object {
        /**
         * The tools of [tab] in the order [saved]. One that a later version added comes after the one it
         * follows here, and one that this version doesn't have is skipped.
         */
        fun ordered(tab: ToolTab, saved: String?): List<Tool> {
            val all = entries.filter { it.tab == tab }
            val order = saved.orEmpty().split(',').mapNotNull { id -> all.find { it.id == id } }.distinct().toMutableList()
            for ((index, tool) in all.withIndex()) {
                if (tool !in order) order.add(if (index == 0) 0 else order.indexOf(all[index - 1]) + 1, tool)
            }
            return order
        }
    }
}

/**
 * What happens after an emoji was picked for a message.
 *
 * TODO: Only one of these will stay. Then this, its row in the settings and what [EmojiFinding] does for the other go.
 */
enum class EmojiPicking {
    /** The message is back. */
    ONE,

    /** The next one can be found. */
    SEVERAL,
}

/** How the message box works on this phone, where that's kept. */
@Singleton
class ComposeSettings @Inject constructor(@ApplicationContext private val context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("message_box") }

    private val _tools = MutableStateFlow(ToolTab.entries.associateWith { Tool.ordered(it, null) })

    /** What each tab of the tray has, in its order. */
    val tools: StateFlow<Map<ToolTab, List<Tool>>> = _tools.asStateFlow()

    private val _enterSends = MutableStateFlow(false)

    /** Whether the keyboard's Enter sends the message instead of starting a new line. */
    val enterSends: StateFlow<Boolean> = _enterSends.asStateFlow()

    private val _emojiPicking = MutableStateFlow(EmojiPicking.ONE)
    val emojiPicking: StateFlow<EmojiPicking> = _emojiPicking.asStateFlow()

    /** The height the keyboard last had, in dp, by the phone's orientation. */
    private val keyboardHeights = HashMap<Int, Int>()

    val loading = scope.launch {
        val saved = try {
            store.data.first()
        } catch (_: IOException) {
            return@launch // the defaults
        }
        _tools.value = ToolTab.entries.associateWith { Tool.ordered(it, saved[orderKey(it)]) }
        _enterSends.value = saved[ENTER_SENDS] ?: false
        EmojiPicking.entries.find { it.name == saved[EMOJI_PICKING] }?.let { _emojiPicking.value = it }
        for (orientation in ORIENTATIONS) saved[heightKey(orientation)]?.let { keyboardHeights.putIfAbsent(orientation, it) }
    }

    fun setOrder(tab: ToolTab, tools: List<Tool>) {
        _tools.update { it + (tab to tools) }
        scope.launch { store.edit { it[orderKey(tab)] = _tools.value.getValue(tab).joinToString(",") { tool -> tool.id } } }
    }

    fun resetOrder() {
        _tools.value = ToolTab.entries.associateWith { Tool.ordered(it, null) }
        scope.launch { store.edit { saved -> ToolTab.entries.forEach { saved -= orderKey(it) } } }
    }

    fun setEnterSends(on: Boolean) {
        _enterSends.value = on
        scope.launch { store.edit { it[ENTER_SENDS] = on } }
    }

    fun setEmojiPicking(picking: EmojiPicking) {
        _emojiPicking.value = picking
        scope.launch { store.edit { it[EMOJI_PICKING] = picking.name } }
    }

    /** The time a message was scheduled for last, for the next one. Only while the app runs. */
    @Volatile var lastScheduled: Instant? = null

    fun keyboardHeight(orientation: Int): Int? = keyboardHeights[orientation]

    fun setKeyboardHeight(orientation: Int, height: Int) {
        if (keyboardHeights.put(orientation, height) == height) return
        scope.launch { store.edit { it[heightKey(orientation)] = height } }
    }

    private companion object {
        val ENTER_SENDS = booleanPreferencesKey("enter_sends")
        val EMOJI_PICKING = stringPreferencesKey("emoji_picking")
        val ORIENTATIONS = listOf(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE)

        fun orderKey(tab: ToolTab) = stringPreferencesKey("tools_" + tab.name.lowercase())
        fun heightKey(orientation: Int) = intPreferencesKey("keyboard_height_$orientation")
    }
}

/** Whether any tab isn't in the order it has at first. */
fun Map<ToolTab, List<Tool>>.isReordered() = any { (tab, tools) -> tools != Tool.ordered(tab, null) }

@HiltViewModel
class MessageBoxSettingsViewModel @Inject constructor(private val settings: ComposeSettings) : ViewModel() {
    val tools: StateFlow<Map<ToolTab, List<Tool>>> = settings.tools

    fun resetOrder() = settings.resetOrder()

    val emojiPicking: StateFlow<EmojiPicking> = settings.emojiPicking

    fun setEmojiPicking(picking: EmojiPicking) = settings.setEmojiPicking(picking)
}
