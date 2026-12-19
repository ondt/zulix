package dev.ondt.zulix.core

import dev.ondt.zulix.core.api.Event
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.reduce
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun realm(json: String) =
        RealmState.from(Json { ignoreUnknownKeys = true }.decodeFromString(InitialSnapshot.serializer(), json))

    @Test fun keepsGuests() {
        var state = realm("""{"queue_id":"q","last_event_id":0,"user_id":1,
            "realm_enable_guest_user_indicator":true,
            "realm_users":[{"user_id":2,"full_name":"Gus","role":600},{"user_id":3,"full_name":"Mia"}]}""")
        assertTrue(state.users.getValue(2).isGuest)
        assertFalse(state.users.getValue(3).isGuest)

        fun event(json: String) = Event.parse(Json { ignoreUnknownKeys = true }, Json.parseToJsonElement(json).jsonObject)
        state = state.reduce(event("""{"id":2,"type":"realm","op":"update","property":"enable_guest_user_indicator","value":false}"""))
        assertFalse(state.guestIndicator)
        state = state.reduce(event("""{"id":3,"type":"realm","op":"update_dict","property":"default","data":{"enable_guest_user_indicator":true}}"""))
        assertTrue(state.guestIndicator)
        state = state.reduce(event("""{"id":4,"type":"realm_user","op":"update","person":{"user_id":3,"role":600}}"""))
        assertTrue(state.users.getValue(3).isGuest)
    }
}
