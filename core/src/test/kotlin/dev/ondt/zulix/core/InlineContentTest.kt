package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.parseMessageContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mentions, as the web app finds them in a message. */
class InlineContentTest {
    private fun inlines(html: String) = (parseMessageContent(html).blocks.single() as Block.Paragraph).inlines

    @Test fun tellsTopicWildcardsFromChannelOnes() {
        val parsed = inlines("""<p><span class="topic-mention">@topic</span> <span class="user-mention channel-wildcard-mention" data-user-id="*">@all</span> <span class="user-mention" data-user-email="*">@everyone</span></p>""")
            .filterIsInstance<Inline.Mention>()
        assertEquals(listOf(true, false, false), parsed.map { it.isTopicWildcard })
        assertTrue(parsed.all { it.kind == Inline.MentionKind.WILDCARD })
    }
}
