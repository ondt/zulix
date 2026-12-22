package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.messageLink
import dev.ondt.zulix.core.content.parseInternalLink
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InternalLinkTest {
    private val realm = "https://chat.example.com"
    private fun parse(url: String) = parseInternalLink(url, realm, selfUserId = 5)

    @Test fun readsTopicLinks() {
        val link = parse("/#narrow/channel/7-design/topic/v2.2E0.20.28beta.29/near/99")!!
        assertEquals(Narrow.InConversation(Conversation.Topic(7, "v2.0 (beta)")), link.narrow)
        assertEquals(99L, link.messageId)
    }

    @Test fun readsDirectAndFlagLinks() {
        assertEquals(Narrow.InConversation(Conversation.Direct.of(listOf(8, 9), 5)), parse("$realm/#narrow/dm/5,8,9-group")!!.narrow)
        assertEquals(Narrow.Starred, parse("#narrow/is/starred")!!.narrow)
    }

    @Test fun ignoresOtherServersAndUnknownSearches() {
        assertNull(parse("https://elsewhere.example.com/#narrow/channel/7"))
        assertNull(parse("/#narrow/search/lunch"))
        assertNull(parse("/#narrow/channel/7/sender/5"))
        assertNull(parse("https://example.com/"))
    }

    @Test fun linksRoundTrip() {
        val topic = Conversation.Topic(7, "100% (sure)? a/b + č.")
        val link = parse(messageLink(realm, topic, 12, 5))!!
        assertEquals(topic.topic, ((link.narrow as Narrow.InConversation).conversation as Conversation.Topic).topic)
        assertEquals(12L, link.messageId)
    }
}
