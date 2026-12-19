package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.content.plainText
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reduce
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mentions and links to channels, as the web app finds them in a message. */
class InlineContentTest {
    private fun inlines(html: String) = (parseMessageContent(html).blocks.single() as Block.Paragraph).inlines

    @Test fun tellsTopicWildcardsFromChannelOnes() {
        val parsed = inlines("""<p><span class="topic-mention">@topic</span> <span class="user-mention channel-wildcard-mention" data-user-id="*">@all</span> <span class="user-mention" data-user-email="*">@everyone</span></p>""")
            .filterIsInstance<Inline.Mention>()
        assertEquals(listOf(true, false, false), parsed.map { it.isTopicWildcard })
        assertTrue(parsed.all { it.kind == Inline.MentionKind.WILDCARD })
    }

    @Test fun readsLinksToChannelsTopicsAndMessages() {
        val links = inlines("""<p><a class="stream" data-stream-id="7" href="/#narrow/channel/7-design">#design</a> """ +
            """<a class="stream-topic" data-stream-id="7" href="/#narrow/channel/7-design/topic/lunch.20plans">#design &gt; lunch plans</a> """ +
            """<a class="message-link" href="/#narrow/channel/7-design/topic/lunch/near/123">#design &gt; lunch @ 💬</a> """ +
            """<a class="stream-topic" data-stream-id="7" href="/#narrow/channel/7-design/topic/"><em>general chat</em></a> """ +
            """<a href="https://example.com/">plain</a></p>""").filterIsInstance<Inline.Link>()
        assertEquals(listOf(
            Inline.ChannelLink(7, null),
            Inline.ChannelLink(7, "lunch plans"),
            Inline.ChannelLink(7, "lunch", isMessage = true),
            Inline.ChannelLink(7, ""),
            null,
        ), links.map { it.channel })
        // The server's text stays, for a channel this app doesn't know.
        assertEquals("#design > lunch plans", listOf<Inline>(links[1]).plainText())
    }

    private fun realm(json: String) =
        RealmState.from(Json { ignoreUnknownKeys = true }.decodeFromString(InitialSnapshot.serializer(), json))

    @Test fun keepsGuestsAndChannelsYouCanSee() {
        var state = realm("""{"queue_id":"q","last_event_id":0,"user_id":1,
            "realm_enable_guest_user_indicator":true,
            "realm_users":[{"user_id":2,"full_name":"Gus","role":600},{"user_id":3,"full_name":"Mia"}],
            "subscriptions":[{"stream_id":7,"name":"design"}],
            "unsubscribed":[{"stream_id":8,"name":"old","invite_only":true}],
            "never_subscribed":[{"stream_id":9,"name":"web","is_web_public":true}]}""")
        assertTrue(state.users.getValue(2).isGuest)
        assertFalse(state.users.getValue(3).isGuest)
        assertEquals(listOf("design", "old", "web"), listOf(7, 8, 9).map { state.channel(it)?.name })
        assertTrue(state.channel(8)!!.isPrivate)

        fun event(json: String) = Event.parse(Json { ignoreUnknownKeys = true }, Json.parseToJsonElement(json).jsonObject)
        state = state.reduce(event("""{"id":2,"type":"realm","op":"update","property":"enable_guest_user_indicator","value":false}"""))
        assertFalse(state.guestIndicator)
        state = state.reduce(event("""{"id":3,"type":"realm","op":"update_dict","property":"default","data":{"enable_guest_user_indicator":true}}"""))
        assertTrue(state.guestIndicator)
        state = state.reduce(event("""{"id":4,"type":"realm_user","op":"update","person":{"user_id":3,"role":600}}"""))
        assertTrue(state.users.getValue(3).isGuest)
        state = state.reduce(event("""{"id":5,"type":"stream","op":"update","stream_id":9,"property":"name","value":"www"}"""))
        assertEquals("www", state.channel(9)?.name)
        state = state.reduce(event("""{"id":6,"type":"subscription","op":"remove","subscriptions":[{"stream_id":7}]}"""))
        assertNull(state.channels[7])
        assertEquals("design", state.channel(7)?.name)
        state = state.reduce(event("""{"id":7,"type":"stream","op":"create","streams":[{"stream_id":10,"name":"new"}]}"""))
        assertEquals("new", state.channel(10)?.name)
        state = state.reduce(event("""{"id":8,"type":"stream","op":"delete","stream_ids":[10]}"""))
        assertNull(state.channel(10))
    }
}
