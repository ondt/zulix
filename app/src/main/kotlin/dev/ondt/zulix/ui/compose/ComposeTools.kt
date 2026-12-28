package dev.ondt.zulix.ui.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.Format
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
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
    NEW_MESSAGE("new_message", ToolTab.MORE, R.drawable.ic_symbol_task, R.string.tool_new_message),
    DRAFTS("drafts", ToolTab.MORE, R.drawable.ic_symbol_description, R.string.drafts, fullLabel = R.string.tool_drafts_full),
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

/** Whether the keyboard's Enter sends the message instead of starting a new line. */
enum class EnterSends {
    ON,
    OFF,

    /** As the account has it for the web and desktop apps. */
    DESKTOP,
    ;

    /** [desktop] is the account's own, or null while that isn't known. */
    fun isOn(desktop: Boolean?): Boolean = if (this == DESKTOP) desktop == true else this == ON
}

/** How the message box works on this phone, where that's kept. */
@Singleton
class ComposeSettings @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.MESSAGE_BOX]

    /** What each tab of the tray has, in its order. */
    val tools: StateFlow<Map<ToolTab, List<Tool>>> =
        store.state { saved -> ToolTab.entries.associateWith { Tool.ordered(it, saved[orderKey(it)]) } }

    val enterSends: StateFlow<EnterSends> = store.state {
        when {
            it[ENTER_AS_DESKTOP] == true -> EnterSends.DESKTOP
            it[ENTER_SENDS] == true -> EnterSends.ON
            else -> EnterSends.OFF
        }
    }

    fun setOrder(tab: ToolTab, tools: List<Tool>) = store.change { it[orderKey(tab)] = tools.joinToString(",") { tool -> tool.id } }

    fun resetOrder() = store.change { saved -> ToolTab.entries.forEach { saved -= orderKey(it) } }

    fun setEnterSends(choice: EnterSends) = store.change {
        it[ENTER_AS_DESKTOP] = choice == EnterSends.DESKTOP
        if (choice != EnterSends.DESKTOP) it[ENTER_SENDS] = choice == EnterSends.ON
    }

    private val lastScheduled = ConcurrentHashMap<AccountKey, Instant>()

    /** The time a message was scheduled for last, for the next one. For each account, and only while the app runs. */
    fun lastScheduled(account: AccountKey): Instant? = lastScheduled[account]

    fun setLastScheduled(account: AccountKey, at: Instant) {
        lastScheduled[account] = at
    }

    fun delete(account: AccountKey) {
        lastScheduled -= account
    }

    /** The height the keyboard last had, in dp, by the phone's orientation. */
    fun keyboardHeight(orientation: Int): Int? = store.all.value?.get(heightKey(orientation))

    fun setKeyboardHeight(orientation: Int, height: Int) {
        if (keyboardHeight(orientation) != height) store.change { it[heightKey(orientation)] = height }
    }

    private companion object {
        val ENTER_SENDS = booleanPreferencesKey("enter_sends")
        val ENTER_AS_DESKTOP = booleanPreferencesKey("enter_sends_as_desktop")

        fun orderKey(tab: ToolTab) = stringPreferencesKey("tools_" + tab.name.lowercase())
        fun heightKey(orientation: Int) = intPreferencesKey("keyboard_height_$orientation")
    }
}

/** Whether any tab isn't in the order it has at first. */
fun Map<ToolTab, List<Tool>>.isReordered() = any { (tab, tools) -> tools != Tool.ordered(tab, null) }

@HiltViewModel
class MessageBoxSettingsViewModel @Inject constructor(private val settings: ComposeSettings) : ViewModel() {
    val tools: StateFlow<Map<ToolTab, List<Tool>>> = settings.tools
    val enterSends: StateFlow<EnterSends> = settings.enterSends

    fun setEnterSends(choice: EnterSends) = settings.setEnterSends(choice)

    fun resetOrder() = settings.resetOrder()
}
