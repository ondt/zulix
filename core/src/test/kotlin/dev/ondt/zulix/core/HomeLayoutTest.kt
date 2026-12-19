package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.HomeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

/** The tabs and the rest under More, with the app's views and defaults. */
class HomeLayoutTest {
    private enum class View { INBOX, RECENT, COMBINED_FEED, MENTIONS, REACTIONS, STARRED, DIRECT, CHANNELS }

    private val defaultTabs = listOf(View.INBOX, View.RECENT, View.CHANNELS, View.DIRECT)
    private fun parse(tabs: String?) = HomeLayout.parse(tabs, { name -> View.entries.find { it.name == name } }, defaultTabs)

    private val default = HomeLayout(defaultTabs)

    @Test fun startsWithTheDefaultTabs() = assertEquals(default, parse(null))

    @Test fun brokenSettingsFallBack() {
        assertEquals(default, parse("NOPE"))
        assertEquals(default, parse(""))
        assertEquals(HomeLayout(listOf(View.STARRED, View.INBOX)), parse("STARRED,MORE,NOPE,INBOX,STARRED"))
    }

    /**
     * From 0.9.0 to 0.10.4 views could also be top bar buttons, saved apart from the tabs, with
     * Mentions there by default. Only the tabs are read, so those views are under More again.
     */
    @Test fun anOldTopBarIsIgnoredAndItsViewsAreUnderMore() {
        val savedTabs = "STARRED,INBOX" // saved next to "MENTIONS,REACTIONS" for the top bar
        val layout = parse(savedTabs)
        assertEquals(HomeLayout(listOf(View.STARRED, View.INBOX)), layout)
        assertEquals(
            listOf(View.RECENT, View.COMBINED_FEED, View.MENTIONS, View.REACTIONS, View.DIRECT, View.CHANNELS),
            layout.onlyUnderMore(View.entries),
        )
        assertEquals(listOf(View.COMBINED_FEED, View.MENTIONS, View.REACTIONS, View.STARRED), parse(null).onlyUnderMore(View.entries))
    }

    @Test fun limitsAreKept() {
        assertEquals(defaultTabs, parse("INBOX,RECENT,CHANNELS,DIRECT,STARRED").tabs)
        assertFalse(default.canAddTab)
        assertSame(default, default.addTab(View.STARRED))
        assertEquals(defaultTabs, default.withTabs(defaultTabs + View.STARRED).tabs)
    }

    @Test fun theLastTabStays() {
        val one = HomeLayout(listOf(View.INBOX))
        assertSame(one, one.withTabs(emptyList()))
        assertEquals(one, one.remove(View.INBOX))
    }

    @Test fun removingLeavesItOnlyUnderMore() {
        val removed = default.remove(View.CHANNELS)
        assertEquals(HomeLayout(listOf(View.INBOX, View.RECENT, View.DIRECT)), removed)
        assertEquals(
            listOf(View.COMBINED_FEED, View.MENTIONS, View.REACTIONS, View.STARRED, View.CHANNELS),
            removed.onlyUnderMore(View.entries),
        )
        assertEquals(HomeLayout(listOf(View.INBOX, View.RECENT, View.DIRECT, View.MENTIONS)), removed.addTab(View.MENTIONS))
    }

    @Test fun reorderingKeepsEveryTab() = assertEquals(
        HomeLayout(defaultTabs.reversed()),
        default.withTabs(defaultTabs.reversed()),
    )
}
