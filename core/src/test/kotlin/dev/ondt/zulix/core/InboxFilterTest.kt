package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.session.InboxFilter
import dev.ondt.zulix.core.session.InboxView
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.session.inboxConversations
import dev.ondt.zulix.core.session.inboxShows
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The Inbox's filter menu, by the web app's filter_should_hide_stream_row (inbox_ui.ts). */
class InboxFilterTest {
    private val me = 1

    private fun channel(id: Int, name: String, muted: Boolean = false, archived: Boolean = false) = Channel(
        id, name, "", "#76ce90", isPrivate = false, isWebPublic = false, isMuted = muted, isPinned = false,
        isArchived = archived, isRecentlyActive = true, folderId = null,
    )

    private val design = channel(10, "design")
    private val social = channel(11, "social", muted = true)
    private val old = channel(12, "old", archived = true)

    // In design: one of each visibility.
    private val plain = Conversation.Topic(design.id, "plain")
    private val muted = Conversation.Topic(design.id, "muted")
    private val unmuted = Conversation.Topic(design.id, "unmuted")
    private val followed = Conversation.Topic(design.id, "followed")

    // In the muted channel social.
    private val quiet = Conversation.Topic(social.id, "quiet")
    private val loud = Conversation.Topic(social.id, "loud")
    private val tracked = Conversation.Topic(social.id, "tracked")

    private val archived = Conversation.Topic(old.id, "archived")
    private val unsubscribed = Conversation.Topic(99, "elsewhere")
    private val alma = Conversation.Direct.of(listOf(2), me)
    private val glen = Conversation.Direct.of(listOf(3), me)

    private val visibility = mapOf(
        muted to TopicVisibility.MUTED,
        unmuted to TopicVisibility.UNMUTED,
        followed to TopicVisibility.FOLLOWED,
        loud to TopicVisibility.UNMUTED,
        tracked to TopicVisibility.FOLLOWED,
    )

    // Message IDs set the order, newest first: the higher, the newer.
    private val unreads = listOf(plain, muted, unmuted, followed, quiet, loud, tracked, archived, unsubscribed, alma, glen)
        .foldIndexed(Unreads()) { i, unreads, conversation -> unreads.add(listOf(100L - i), conversation) }

    private val realm = RealmState(
        selfUserId = me, realmIconUrl = null, featureLevel = 400, emptyTopicName = "general chat", mandatoryTopics = false,
        maxMessageLength = 10000, maxTopicLength = 60,
        users = listOf(
            User(me, "Sam Lee", null, isBot = false, email = "sam@example.com"),
            User(2, "Alma Arbour", null, isBot = false, email = "alma@example.com"),
            User(3, "Glen Brice", null, isBot = false, email = "glen@example.com"),
        ).associateBy { it.id }.toPersistentHashMap(),
        channels = listOf(design, social, old).associateBy { it.id }.toPersistentHashMap(),
        folders = persistentHashMapOf(),
        topicVisibility = visibility.toPersistentHashMap(), mutedUserIds = setOf(3), unreads = unreads,
        recentDirect = persistentHashMapOf(), settings = UserSettings(), customEmoji = emptyMap(), emojiDataUrl = "",
        isPresenceOff = false, presenceInterval = 60.seconds, presenceOfflineAfter = 140.seconds,
    )

    @Test
    fun `the standard view leaves out muted topics and muted channels but their unmuted and followed topics`() {
        assertEquals(listOf(plain, unmuted, followed, loud, tracked, alma), realm.inboxConversations(InboxFilter.STANDARD))
    }

    @Test
    fun `all topics includes muted channels and topics`() {
        assertEquals(listOf(plain, muted, unmuted, followed, quiet, loud, tracked, alma), realm.inboxConversations(InboxFilter.ALL))
    }

    @Test
    fun `followed topics shows only followed ones, in muted channels too, and still direct messages`() {
        assertEquals(listOf(followed, tracked, alma), realm.inboxConversations(InboxFilter.FOLLOWED))
    }

    @Test
    fun `archived channels and ones you are not in never show`() {
        for (filter in InboxFilter.entries) {
            assertFalse(realm.inboxShows(archived, filter))
            assertFalse(realm.inboxShows(unsubscribed, filter))
        }
        assertTrue(realm.inboxShows(quiet, InboxFilter.ALL))
    }

    @Test
    fun `the choice is saved under the web app's names and anything else is the standard view`() {
        assertEquals(listOf("followed_topics", "unmuted_topics", "all_topics"), InboxFilter.entries.map { it.key })
        assertEquals(InboxFilter.ALL, InboxView.of("all_topics").filter)
        assertEquals(InboxFilter.STANDARD, InboxView.of(null).filter)
        assertEquals(InboxFilter.STANDARD, InboxView.of("unread_topics").filter)
    }
}
