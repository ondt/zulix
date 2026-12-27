package dev.ondt.zulix.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the home screen can show: search, then the order of the desktop app's left sidebar. More lists them in this order. */
enum class HomeView(
    @param:StringRes val title: Int,
    /** Short enough for a fifth of a phone's width. */
    @param:StringRes val label: Int,
    /** One of Material's symbols. */
    @param:DrawableRes val icon: Int,
    /** While it's the selected tab: filled, or heavier where there's nothing to fill. */
    @param:DrawableRes val selectedIcon: Int,
    /** For the views that are a feed of messages. */
    val narrow: Narrow? = null,
) {
    SEARCH(R.string.tab_search, R.string.tab_search, R.drawable.ic_symbol_search, R.drawable.ic_symbol_search_selected),
    INBOX(R.string.tab_inbox, R.string.tab_inbox, R.drawable.ic_symbol_inbox, R.drawable.ic_symbol_inbox_selected),
    RECENT(R.string.recent_conversations, R.string.tab_recent, R.drawable.ic_symbol_schedule, R.drawable.ic_symbol_schedule_selected),
    COMBINED_FEED(
        R.string.combined_feed,
        R.string.tab_combined,
        R.drawable.ic_symbol_format_align_left,
        R.drawable.ic_symbol_format_align_left_selected,
        Narrow.CombinedFeed,
    ),
    MENTIONS(
        R.string.mentions,
        R.string.mentions,
        R.drawable.ic_symbol_alternate_email,
        R.drawable.ic_symbol_alternate_email_selected,
        Narrow.Mentions,
    ),
    REACTIONS(
        R.string.reactions,
        R.string.reactions,
        R.drawable.ic_symbol_add_reaction,
        R.drawable.ic_symbol_add_reaction_selected,
        Narrow.Reactions,
    ),
    STARRED(R.string.starred, R.string.tab_starred, R.drawable.ic_symbol_star, R.drawable.ic_symbol_star_selected, Narrow.Starred),
    DRAFTS(R.string.drafts, R.string.drafts, R.drawable.ic_symbol_edit_note, R.drawable.ic_symbol_edit_note_selected),
    SCHEDULED(
        R.string.scheduled,
        R.string.tool_scheduled,
        R.drawable.ic_symbol_calendar_month,
        R.drawable.ic_symbol_calendar_month_selected,
    ),
    REMINDERS(R.string.reminders, R.string.reminders, R.drawable.ic_symbol_alarm, R.drawable.ic_symbol_alarm_selected),
    DIRECT(R.string.section_direct, R.string.tab_direct, R.drawable.ic_symbol_group, R.drawable.ic_symbol_group_selected),
    CHANNELS(R.string.tab_channels, R.string.tab_channels, R.drawable.ic_symbol_tag, R.drawable.ic_symbol_tag_selected),

    PEOPLE(R.string.people, R.string.people, R.drawable.ic_symbol_person, R.drawable.ic_symbol_person_selected),

    /** Always the last tab, so that nothing can become unreachable. */
    MORE(R.string.tab_more, R.string.tab_more, R.drawable.ic_symbol_menu, R.drawable.ic_symbol_menu_selected),
    ;

    companion object {
        val choosable = entries - MORE

        val defaultTabs = listOf(INBOX, RECENT, CHANNELS, DIRECT)

        val defaultLayout = HomeLayout(defaultTabs)

        /** The tab to start on: the [chosen] one, else the home view from your Zulip settings, or the first one if those aren't tabs. */
        fun start(tabs: List<HomeView>, homeView: String?, chosen: HomeView? = null): HomeView {
            if (chosen in tabs) return chosen!!
            val preferred = when (homeView) {
                "recent", "recent_topics" -> RECENT
                "all_messages" -> COMBINED_FEED
                else -> INBOX
            }
            return if (preferred in tabs) preferred else tabs.first()
        }
    }
}

/** The tabs you chose, without [HomeView.MORE]. Kept on this phone, whichever account you use. */
@Singleton
class HomeTabs @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.TABS]

    /** Null for a moment at startup. */
    val chosen: StateFlow<HomeLayout<HomeView>?> = store.stateOnceRead { parse(it[TABS]) }

    /** Goes through [HomeLayout]'s changes, which keep its limits. */
    fun choose(layout: HomeLayout<HomeView>) = store.change { it[TABS] = layout.tabs.joinToString(",") { tab -> tab.name } }

    @VisibleForTesting
    internal suspend fun saved(): String {
        store.save()
        return store.all.mapNotNull { it?.get(TABS) }.first()
    }

    internal companion object {
        private val TABS = stringPreferencesKey("home_tabs")

        fun parse(tabs: String?): HomeLayout<HomeView> =
            HomeLayout.parse(tabs, { name -> HomeView.choosable.find { it.name == name } }, HomeView.defaultTabs)
    }
}
