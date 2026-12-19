package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.content.AlertWords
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

/** Mentions, links to channels and alert words, as the web app finds them in a message. */
class InlineContentTest {
    private fun inlines(html: String) = (parseMessageContent(html).blocks.single() as Block.Paragraph).inlines

    private fun highlighted(words: List<String>, text: String) = AlertWords(words).find(text).map { text.substring(it) }

    @Test fun tellsTopicWildcardsFromChannelOnes() {
        val parsed = inlines("""<p><span class="topic-mention">@topic</span> <span class="user-mention channel-wildcard-mention" data-user-id="*">@all</span> <span class="user-mention" data-user-email="*">@everyone</span></p>""")
            .filterIsInstance<Inline.Mention>()
        assertEquals(listOf(true, false, false), parsed.map { it.isTopicWildcard })
        assertTrue(parsed.all { it.kind == Inline.MentionKind.WILDCARD })
    }

    @Test fun readsLinksToChannelsTopicsAndMessages() {
        val links = inlines(
            """<p><a class="stream" data-stream-id="7" href="/#narrow/channel/7-design">#design</a> """ +
                """<a class="stream-topic" data-stream-id="7" href="/#narrow/channel/7-design/topic/lunch.20plans">#design &gt; lunch plans</a> """ +
                """<a class="message-link" href="/#narrow/channel/7-design/topic/lunch/near/123">#design &gt; lunch @ 💬</a> """ +
                """<a class="stream-topic" data-stream-id="7" href="/#narrow/channel/7-design/topic/"><em>general chat</em></a> """ +
                """<a href="https://example.com/">plain</a></p>""",
        ).filterIsInstance<Inline.Link>()
        assertEquals(
            listOf(
                Inline.ChannelLink(7, null),
                Inline.ChannelLink(7, "lunch plans"),
                Inline.ChannelLink(7, "lunch", isMessage = true),
                Inline.ChannelLink(7, ""),
                null,
            ),
            links.map { it.channel },
        )
        // The server's text stays, for a channel this app doesn't know.
        assertEquals("#design > lunch plans", listOf<Inline>(links[1]).plainText())
    }

    @Test fun findsAlertWordsAsTheWebAppDoes() {
        assertEquals(listOf("Lunch"), highlighted(listOf("lunch"), "Lunch is ready"))
        // Whole words only, with the web app's punctuation around them.
        assertEquals(emptyList<String>(), highlighted(listOf("lunch"), "lunchtime, brunch"))
        assertEquals(listOf("lunch", "lunch", "lunch"), highlighted(listOf("lunch"), "(lunch) \"lunch\"? lunch!"))
        assertEquals(listOf("lunch"), highlighted(listOf("lunch"), "[lunch]"))
        // A hyphen or slash isn't one of them.
        assertEquals(emptyList<String>(), highlighted(listOf("lunch"), "pre-lunch lunch/dinner"))
        // The character after a match is used up, so the next word can't start right there.
        assertEquals(listOf("a"), highlighted(listOf("a"), "a.a"))
        // Longest first, and a shorter word isn't found again inside a longer one.
        assertEquals(listOf("team lunch", "team"), highlighted(listOf("team", "team lunch"), "team lunch, team"))
        // Words with characters HTML escapes, and what those escapes leave before the next word.
        assertEquals(listOf("R&D"), highlighted(listOf("r&d"), "our R&D team"))
        assertEquals(listOf("b"), highlighted(listOf("b"), "a&b"))
        assertEquals(listOf("b"), highlighted(listOf("b"), "a<b"))
        assertEquals(emptyList<String>(), highlighted(listOf("a"), "a<b"))
        // Unicode case, and JavaScript's \s, which takes in a no-break space.
        assertEquals(listOf("ÉTÉ"), highlighted(listOf("été"), "bel\u00A0ÉTÉ"))
        assertEquals(emptyList<String>(), AlertWords(emptyList()).find("anything"))
        assertEquals(emptyList<String>(), highlighted(listOf(""), "anything"))
    }

    private fun realm(json: String) = RealmState.from(Json { ignoreUnknownKeys = true }.decodeFromString(InitialSnapshot.serializer(), json))

    @Test fun keepsAlertWordsGuestsAndChannelsYouCanSee() {
        var state = realm(
            """{"queue_id":"q","last_event_id":0,"user_id":1,
            "alert_words":["ab","abcd","abc"],
            "realm_enable_guest_user_indicator":true,
            "realm_users":[{"user_id":2,"full_name":"Gus","role":600},{"user_id":3,"full_name":"Mia"}],
            "subscriptions":[{"stream_id":7,"name":"design"}],
            "unsubscribed":[{"stream_id":8,"name":"old","invite_only":true}],
            "never_subscribed":[{"stream_id":9,"name":"web","is_web_public":true}]}""",
        )
        assertEquals(listOf("abcd", "abc", "ab"), state.alertWords)
        assertTrue(state.users.getValue(2).isGuest)
        assertFalse(state.users.getValue(3).isGuest)
        assertEquals(listOf("design", "old", "web"), listOf(7, 8, 9).map { state.channel(it)?.name })
        assertTrue(state.channel(8)!!.isPrivate)

        fun event(json: String) = Event.parse(Json { ignoreUnknownKeys = true }, Json.parseToJsonElement(json).jsonObject)
        state = state.reduce(event("""{"id":1,"type":"alert_words","alert_words":["x","xyz"]}"""))
        assertEquals(listOf("xyz", "x"), state.alertWords)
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
