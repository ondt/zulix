package dev.ondt.zulix.ui.home

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.HomeLayout
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the home screen can show, in the order of the desktop app's left sidebar. */
enum class HomeView(
    @param:StringRes val title: Int,
    /** Short enough for a fifth of a phone's width. */
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    /** For the views that are a feed of messages. */
    val narrow: Narrow? = null,
) {
    INBOX(R.string.tab_inbox, R.string.tab_inbox, R.drawable.ic_inbox),
    RECENT(R.string.recent_conversations, R.string.tab_recent, R.drawable.ic_recent),
    COMBINED_FEED(R.string.combined_feed, R.string.tab_combined, R.drawable.ic_all_messages, Narrow.CombinedFeed),
    MENTIONS(R.string.mentions, R.string.mentions, R.drawable.ic_at_sign, Narrow.Mentions),
    REACTIONS(R.string.reactions, R.string.reactions, R.drawable.ic_smile, Narrow.Reactions),
    STARRED(R.string.starred, R.string.tab_starred, R.drawable.ic_star, Narrow.Starred),
    DIRECT(R.string.section_direct, R.string.tab_direct, R.drawable.ic_users),
    CHANNELS(R.string.tab_channels, R.string.tab_channels, R.drawable.ic_hashtag),

    /** Always the last tab, so that nothing can become unreachable. */
    MORE(R.string.tab_more, R.string.tab_more, R.drawable.ic_mobile_menu);

    companion object {
        val choosable = entries - MORE

        val defaultTabs = listOf(INBOX, RECENT, CHANNELS, DIRECT)

        /** The @ button, as the app had before top bar buttons could be chosen. */
        val defaultTopBar = listOf(MENTIONS)

        val defaultLayout = HomeLayout(defaultTabs, defaultTopBar)

        /** The tab to start on: the home view from your Zulip settings if it's a tab, the first one otherwise. */
        fun start(tabs: List<HomeView>, homeView: String?): HomeView {
            val preferred = when (homeView) {
                "recent", "recent_topics" -> RECENT
                "all_messages" -> COMBINED_FEED
                else -> INBOX
            }
            return if (preferred in tabs) preferred else tabs.first()
        }
    }
}

/**
 * The tabs and top bar buttons you chose, without [HomeView.MORE]. Kept on this phone, whichever
 * account you use.
 */
@Singleton
class HomeTabs @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }

    private val _chosen = MutableStateFlow<HomeLayout<HomeView>?>(null)

    /** Null for a moment at startup. Changes show at once and are saved in the background. */
    val chosen: StateFlow<HomeLayout<HomeView>?> = _chosen.asStateFlow()

    init {
        scope.launch {
            val saved = store.data.first()
            _chosen.value = parse(saved[TABS], saved[TOP_BAR])
            _chosen.filterNotNull().drop(1).collect { layout ->
                store.edit {
                    it[TABS] = layout.tabs.joinToString(",") { tab -> tab.name }
                    it[TOP_BAR] = layout.topBar.joinToString(",") { button -> button.name }
                }
            }
        }
    }

    /** Goes through [HomeLayout]'s changes, which keep its limits and each view in one place. */
    fun choose(layout: HomeLayout<HomeView>) {
        _chosen.value = parse(layout.tabs.joinToString(",") { it.name }, layout.topBar.joinToString(",") { it.name })
    }

    @VisibleForTesting
    internal suspend fun saved(): Pair<String, String> =
        store.data.mapNotNull { (it[TABS] ?: return@mapNotNull null) to (it[TOP_BAR] ?: "") }.first()

    internal companion object {
        private val TABS = stringPreferencesKey("home_tabs")
        private val TOP_BAR = stringPreferencesKey("home_top_bar")

        fun parse(tabs: String?, topBar: String?): HomeLayout<HomeView> = HomeLayout.parse(
            tabs, topBar, { name -> HomeView.choosable.find { it.name == name } }, HomeView.defaultTabs, HomeView.defaultTopBar)
    }
}
