package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.session.ZulipSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Users' statuses, whose emoji the web app shows after the sender's name, and the bots it marks
 * with its bot icon there; both as the 13.5 server sends them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserStatusTest {
    private fun test(moreState: String = "", body: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = FakeServer(dispatcher).apply { this.moreState = moreState }
        val session = ZulipSession(server.api, backgroundScope, dispatcher)
        backgroundScope.launch { session.run() }
        runCurrent()
        Fixture(server, session) { runCurrent() }.body()
    }

    private class Fixture(val server: FakeServer, val session: ZulipSession, val settle: () -> Unit) {
        val state get() = session.state.value!!
        fun push(event: String) {
            server.push(event)
            settle()
        }
    }

    // As get_all_users_status_dict sends them: by user ID as a string, each field only when set.
    private val statuses = ""","user_status":{
        "5":{"emoji_name":"working_on_it","emoji_code":"1f6e0","reaction_type":"unicode_emoji","status_text":"Testing"},
        "8":{"status_text":"In a meeting"},
        "9":{"away":true},
        "10":{"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji"},
        "11":{"emoji_name":"zulip","emoji_code":"zulip","reaction_type":"zulip_extra_emoji"}}"""

    @Test fun registerAsksForStatusesAndTheirEvents() = test(statuses) {
        val register = server.requests.first { it.first == "POST register" }.second
        assertTrue("\"user_status\"" in register.getValue("fetch_event_types"))
        assertTrue("\"user_status\"" in register.getValue("event_types"))
        assertEquals(UserStatus("Testing", Emoji(Emoji.UNICODE, "1f6e0", "working_on_it")), state.userStatus[5])
        assertEquals("working_on_it", state.statusEmoji(5)!!.name)
        assertEquals(UserStatus("In a meeting"), state.userStatus[8])
        assertEquals(UserStatus(away = true), state.userStatus[9])
        assertEquals(Emoji(Emoji.CUSTOM, "3", "party"), state.statusEmoji(10))
        assertEquals(listOf("/user_avatars/2/emoji/images/3.gif"), state.emojiUrls(state.statusEmoji(10)!!))
        assertEquals(Emoji.zulip, state.statusEmoji(11))
        assertNull(state.statusEmoji(8))
        assertNull(state.statusEmoji(9))
        assertEquals("", state.statusText(10))
        assertEquals("", state.statusText(42))
    }

    @Test fun withoutStatusesThereAreNone() = test {
        assertTrue(state.userStatus.isEmpty())
    }

    @Test fun eventsSetChangeAndClearTheEmoji() = test(statuses) {
        // do_update_user_status: emoji_code and reaction_type come with emoji_name.
        push("""{"type":"user_status","user_id":8,"emoji_name":"octopus","emoji_code":"1f419","reaction_type":"unicode_emoji"}""")
        assertEquals(UserStatus("In a meeting", Emoji(Emoji.UNICODE, "1f419", "octopus")), state.userStatus[8])
        push("""{"type":"user_status","user_id":8,"emoji_name":"party","emoji_code":"3","reaction_type":"realm_emoji"}""")
        assertEquals(Emoji(Emoji.CUSTOM, "3", "party"), state.statusEmoji(8))
        // A new status for someone who had none.
        push(
            """{"type":"user_status","user_id":12,"status_text":"Vacationing","emoji_name":"palm_tree","emoji_code":"1f334",
            "reaction_type":"unicode_emoji"}""",
        )
        assertEquals(UserStatus("Vacationing", Emoji(Emoji.UNICODE, "1f334", "palm_tree")), state.userStatus[12])
        // Clearing the status sends empty fields, and with nothing left the user has none, as the server keeps it.
        push("""{"type":"user_status","user_id":8,"status_text":"","emoji_name":"","emoji_code":"","reaction_type":"unicode_emoji"}""")
        assertFalse(8 in state.userStatus)
    }

    @Test fun anEventChangesOnlyWhatItHas() = test(statuses) {
        push("""{"type":"user_status","user_id":5,"status_text":"Lunch"}""")
        assertEquals(UserStatus("Lunch", Emoji(Emoji.UNICODE, "1f6e0", "working_on_it")), state.userStatus[5])
        push("""{"type":"user_status","user_id":5,"away":true}""")
        assertEquals(UserStatus("Lunch", Emoji(Emoji.UNICODE, "1f6e0", "working_on_it"), away = true), state.userStatus[5])
        push("""{"type":"user_status","user_id":5,"emoji_name":"","emoji_code":null,"reaction_type":null}""")
        assertEquals(UserStatus("Lunch", away = true), state.userStatus[5])
        push("""{"type":"user_status","user_id":9,"away":false}""")
        assertFalse(9 in state.userStatus)
        push("""{"type":"user_status","user_id":11,"status_text":"Busy"}""")
        assertEquals(UserStatus("Busy", Emoji.zulip), state.userStatus[11])
    }

    @Test fun botsAreBotsFromRegisterAndEvents() = test(
        // As get_users_for_api sends them: bots in realm_users, deactivated ones in realm_non_active_users.
        ""","realm_users":[{"user_id":5,"full_name":"Me","is_bot":false},{"user_id":8,"full_name":"Aaron","is_bot":false},
            {"user_id":20,"full_name":"Me","is_bot":true,"bot_type":1,"bot_owner_id":5}],
           "realm_non_active_users":[{"user_id":21,"full_name":"Old bot","is_bot":true,"bot_type":1,"bot_owner_id":5}],
           "cross_realm_bots":[{"user_id":1,"full_name":"Notification Bot","is_bot":true,"is_system_bot":true}]""",
    ) {
        assertTrue(state.users.getValue(20).isBot)
        assertFalse(state.users.getValue(5).isBot)
        assertTrue(state.users.getValue(21).isBot)
        assertFalse(state.users.getValue(21).isActive)
        assertTrue(state.users.getValue(1).isBot)
        push(
            """{"type":"realm_user","op":"add","person":{"user_id":22,"full_name":"New bot","is_bot":true,"bot_type":1,
            "bot_owner_id":5,"avatar_url":"/avatar/22","email":"new-bot@example.com","role":400}}""",
        )
        assertTrue(state.users.getValue(22).isBot)
    }
}
