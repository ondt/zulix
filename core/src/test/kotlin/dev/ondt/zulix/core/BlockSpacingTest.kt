package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Spacing
import dev.ondt.zulix.core.content.leadingSpaces
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.content.spacingBeforeItem
import dev.ondt.zulix.core.content.spacingBetween
import dev.ondt.zulix.core.content.trailingSpaces
import org.junit.Assert.assertEquals
import org.junit.Test

class BlockSpacingTest {
    private fun gaps(html: String): List<Spacing> {
        val blocks = parseMessageContent(html).blocks
        return blocks.zipWithNext { above, below -> spacingBetween(above, below) }
    }

    @Test fun paragraphsHaveTwiceTheSpaceBetweenThem() = assertEquals(listOf(Spacing(2f)), gaps("<p>one</p>\n<p>two</p>"))

    @Test fun aParagraphHasHalfTheSpaceBeforeAList() = assertEquals(listOf(Spacing(0.5f), Spacing(1f)), gaps("<p>one</p>\n<ul>\n<li>a</li>\n</ul>\n<p>two</p>"))

    @Test fun headingsHaveFifteenPixelsAbove() = assertEquals(listOf(Spacing(1f, px = 15f), Spacing(1f)), gaps("<p>one</p>\n<h1>Title</h1>\n<p>two</p>"))

    @Test fun rulesHaveTwoSpacesOnBothSides() = assertEquals(listOf(Spacing(2f), Spacing(2f)), gaps("<p>one</p>\n<hr>\n<p>two</p>"))

    @Test fun spoilersHaveTwoSpacesBelow() = assertEquals(
        listOf(Spacing(1f), Spacing(2f)),
        gaps(
            """<p>one</p>
        |<div class="spoiler-block"><div class="spoiler-header"></div><div class="spoiler-content" aria-hidden="true">
        |<p>hidden</p>
        |</div></div>
        |<p>two</p>
            """.trimMargin(),
        ),
    )

    @Test fun quotesAndCodeHaveOneSpaceAround() = assertEquals(
        listOf(Spacing(1f), Spacing(1f), Spacing(1f)),
        gaps(
            "<p>one</p>\n<blockquote>\n<p>quoted</p>\n</blockquote>\n<div class=\"codehilite\"><pre><span></span><code>x\n</code></pre></div>\n<p>two</p>",
        ),
    )

    @Test fun aRuleEndingAQuoteGivesItsMarginToTheQuote() = assertEquals(
        listOf(Spacing(2f)),
        gaps(
            "<blockquote>\n<p>quoted</p>\n<hr>\n</blockquote>\n<p>two</p>",
        ),
    )

    @Test fun tightItemsFollowEachOtherDirectly() {
        val list = parseMessageContent("<ul>\n<li>a<ul>\n<li>b</li>\n</ul>\n</li>\n<li>c</li>\n<li>d</li>\n</ul>").blocks.single() as Block.ItemList
        // After a nested list, its margin.
        assertEquals(Spacing(1f), spacingBeforeItem(list, 1))
        assertEquals(Spacing(0f), spacingBeforeItem(list, 2))
        // A nested list follows its item's text directly.
        assertEquals(Spacing(0f), spacingBetween(list.items[0][0], list.items[0][1], bareText = true))
    }

    @Test fun looseItemsHaveTheParagraphMarginBetweenThem() {
        val list = parseMessageContent("<ul>\n<li>\n<p>a</p>\n</li>\n<li>\n<p>b</p>\n</li>\n</ul>").blocks.single() as Block.ItemList
        assertEquals(Spacing(1f), spacingBeforeItem(list, 1))
    }

    @Test fun whatIsLeftBelowTheLastBlock() {
        assertEquals(1f, trailingSpaces(parseMessageContent("<p>one</p>").blocks))
        assertEquals(2f, trailingSpaces(parseMessageContent("<p>one</p>\n<hr>").blocks))
        assertEquals(0f, trailingSpaces(emptyList()))
    }

    @Test fun whatIsAboveTheFirstBlock() {
        fun leading(html: String) = leadingSpaces(parseMessageContent(html).blocks)
        assertEquals(0f, leading("<p>one</p>\n<p>two</p>"))
        assertEquals(0f, leading("<h1>Title</h1>\n<p>two</p>"))
        // A rule keeps its 2s, also from inside a quote or a list, whose margins it takes.
        assertEquals(2f, leading("<hr>\n<p>two</p>"))
        assertEquals(2f, leading("<blockquote>\n<hr>\n<p>quoted</p>\n</blockquote>"))
        assertEquals(2f, leading("<ul>\n<li>\n<hr>\n</li>\n</ul>"))
        assertEquals(0f, leading("<blockquote>\n<p>quoted</p>\n</blockquote>"))
        assertEquals(0f, leadingSpaces(emptyList()))
    }

    @Test fun aGalleryInsideAParagraphHasHalfASpaceFromItsText() {
        val gallery = Block.Images(emptyList(), textBefore = true, textAfter = true)
        val text = Block.Paragraph(emptyList())
        assertEquals(Spacing(0.5f), spacingBetween(text, gallery))
        assertEquals(Spacing(0.5f), spacingBetween(gallery, text))
        assertEquals(Spacing(1f), spacingBetween(Block.Images(emptyList()), text))
    }
}
