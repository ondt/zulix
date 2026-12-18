package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.HomeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

/** Tabs, top bar buttons and the rest under More, with the app's views and defaults. */
class HomeLayoutTest {
    private enum class View { INBOX, RECENT, COMBINED_FEED, MENTIONS, REACTIONS, STARRED, DIRECT, CHANNELS }

    private val defaultTabs = listOf(View.INBOX, View.RECENT, View.CHANNELS, View.DIRECT)
    private val defaultTopBar = listOf(View.MENTIONS)
    private fun parse(tabs: String?, topBar: String?) =
        HomeLayout.parse(tabs, topBar, { name -> View.entries.find { it.name == name } }, defaultTabs, defaultTopBar)

    private val default = HomeLayout(defaultTabs, defaultTopBar)

    @Test fun startsWithTheAtButton() = assertEquals(default, parse(null, null))

    @Test fun customTabsWithoutMentionsKeepTheAtButton() = assertEquals(
        HomeLayout(listOf(View.STARRED, View.INBOX), listOf(View.MENTIONS)), parse("STARRED,INBOX", null))

    @Test fun mentionsAsATabLeavesTheTopBarEmpty() = assertEquals(
        HomeLayout(listOf(View.INBOX, View.MENTIONS), emptyList()), parse("INBOX,MENTIONS", null))

    @Test fun anEmptyTopBarStaysEmpty() = assertEquals(HomeLayout(defaultTabs, emptyList()), parse(null, ""))

    @Test fun brokenSettingsFallBack() {
        assertEquals(default, parse("NOPE", null))
        assertEquals(default, parse("", null))
        assertEquals(HomeLayout(listOf(View.STARRED, View.INBOX), listOf(View.REACTIONS)),
            parse("STARRED,MORE,NOPE,INBOX,STARRED", "NOPE,REACTIONS,REACTIONS"))
    }

    @Test fun limitsAreKept() {
        assertEquals(defaultTabs, parse("INBOX,RECENT,CHANNELS,DIRECT,STARRED", null).tabs)
        assertEquals(listOf(View.STARRED, View.REACTIONS), parse(null, "STARRED,REACTIONS,MENTIONS").topBar)
        val full = default.addToTopBar(View.STARRED)
        assertEquals(listOf(View.MENTIONS, View.STARRED), full.topBar)
        assertFalse(full.canAddToTopBar)
        assertSame(full, full.addToTopBar(View.REACTIONS))
        assertFalse(default.canAddTab)
        assertSame(default, default.addTab(View.STARRED))
    }

    /** A view in both places, from an older version or a setting edited by hand, stays a tab. */
    @Test fun aTabIsNotAlsoAButton() = assertEquals(
        HomeLayout(listOf(View.MENTIONS), listOf(View.STARRED)), parse("MENTIONS", "MENTIONS,STARRED"))

    @Test fun aViewMovesBetweenPlaces() {
        val toTopBar = default.withTopBar(listOf(View.MENTIONS, View.INBOX))
        assertEquals(HomeLayout(listOf(View.RECENT, View.CHANNELS, View.DIRECT), listOf(View.MENTIONS, View.INBOX)), toTopBar)
        val back = toTopBar.addTab(View.MENTIONS)
        assertEquals(HomeLayout(listOf(View.RECENT, View.CHANNELS, View.DIRECT, View.MENTIONS), listOf(View.INBOX)), back)
    }

    @Test fun theLastTabStays() {
        val one = HomeLayout(listOf(View.INBOX), emptyList<View>())
        assertSame(one, one.withTabs(emptyList()))
        assertSame(one, one.addToTopBar(View.INBOX))
        assertEquals(one, one.remove(View.INBOX))
    }

    @Test fun removingLeavesItOnlyUnderMore() {
        assertEquals(HomeLayout(defaultTabs, emptyList()), default.remove(View.MENTIONS))
        assertEquals(HomeLayout(listOf(View.INBOX, View.RECENT, View.DIRECT), defaultTopBar), default.remove(View.CHANNELS))
    }

    @Test fun reorderingKeepsBothLists() {
        val layout = default.withTopBar(listOf(View.STARRED, View.MENTIONS))
        assertEquals(listOf(View.MENTIONS, View.STARRED), layout.withTopBar(listOf(View.MENTIONS, View.STARRED)).topBar)
        assertEquals(layout.topBar, layout.withTabs(defaultTabs.reversed()).topBar)
    }
}
