package dev.ondt.zulix.data.transfer

import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.EmojiPickStore
import dev.ondt.zulix.data.RecentSearches

private enum class Kind(val isIn: (ExportedValue) -> Boolean) {
    SWITCH({ it.boolean != null }),
    NUMBER({ it.int != null }),
    FRACTION({ it.float != null }),
    TEXT({ it.text != null }),
    TEXTS({ it.texts != null }),
}

/**
 * The kinds of preferences by the first word of their names. After it, there may be an account. Reading one of another kind ends the app,
 * at every start, and an imported file can have anything.
 */
private val KINDS: Map<String, Kind> = buildMap {
    fun all(kind: Kind, names: String) = names.split(' ').forEach { put(it, kind) }
    all(Kind.SWITCH, "short topics_follow_channel is_on include_dms shows_muted unread followed participated")
    all(Kind.SWITCH, "channels_unread channels_mentions direct_unread direct_mentions browse_grouped enter_sends")
    all(Kind.SWITCH, "enter_sends_as_desktop needs_whole color_dots")
    all(Kind.SWITCH, "opens_long pause swipe knows_hold people_offline people_pictures")
    all(Kind.NUMBER, "folder channels_folder")
    all(
        Kind.TEXT,
        "last_tab last_screens last_channels last_use start_tab after_switch choice account_theme sort browser home_tabs",
    )
    all(Kind.TEXT, "closed_notices")
    all(Kind.TEXTS, "descending folded off people_folded")
    all(Kind.TEXT, "channels filter direct_kind browse_sort quick_reactions tiles custom_reactions")
    all(Kind.TEXT, "counted_reactions end people_line color_picker")
}

/** Whether this can be the preference [name] in the [file]. One that isn't known here can be anything: it may be newer than this list. */
internal fun ExportedValue.fits(file: String, name: String): Boolean {
    // Which of two would be taken isn't for the file to choose.
    if (listOfNotNull(boolean, int, long, float, double, text, texts, bytes).size != 1) return false
    val kind = when (file) {
        // By account.
        RecentSearches.FILE, EmojiPickStore.FILE -> Kind.TEXT

        DebugOptions.FILE -> when (name) {
            DebugOptions.SPEED_NAME -> Kind.FRACTION
            in DebugOptions.VARIANT_NAMES -> Kind.TEXT
            else -> Kind.SWITCH
        }

        // By account and channel.
        ChoiceFile.TOPIC_LISTS.fileName -> Kind.TEXTS

        // The others by account alone.
        else -> if (name.startsWith("https://")) {
            Kind.TEXT
        } else {
            KINDS[name.substringBefore(' ')]
                ?: Kind.TEXT.takeIf { name.startsWith("tools_") }
        }
    }
    return kind == null || kind.isIn(this)
}
