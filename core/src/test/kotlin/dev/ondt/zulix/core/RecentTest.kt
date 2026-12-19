package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.topicLink
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.ChannelFolder
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.TopicVisibility
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.recent.FolderFilter
import dev.ondt.zulix.core.recent.Participants
import dev.ondt.zulix.core.recent.RecentConversation
import dev.ondt.zulix.core.recent.RecentFilters
import dev.ondt.zulix.core.recent.RecentSort
import dev.ondt.zulix.core.recent.RecentSortBy
import dev.ondt.zulix.core.recent.RecentView
import dev.ondt.zulix.core.recent.RelativeTime
import dev.ondt.zulix.core.recent.directMatches
import dev.ondt.zulix.core.recent.directNames
import dev.ondt.zulix.core.recent.folderChoices
import dev.ondt.zulix.core.recent.hasFolders
import dev.ondt.zulix.core.recent.participants
import dev.ondt.zulix.core.recent.recentConversations
import dev.ondt.zulix.core.recent.recentRows
import dev.ondt.zulix.core.recent.topicMatches
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.store.ConversationSender
import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.StoredMessage
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.seconds

/** The recent conversations view, by the web app's rules (recent_view_ui.ts and friends). */
class RecentTest {
    private val me = 1
    private fun user(id: Int, name: String, email: String = "${name.lowercase().replace(' ', '.')}@example.com") = User(id, name, null, isBot = false, email = email)

    private val users = listOf(
        user(me, "Sam Lee"),
        user(2, "Alma Arbour"),
        user(3, "Tom Arbour"),
        user(4, "Zoë Ørsted"),
        user(5, "Glen Brice"),
    )

    private fun channel(id: Int, name: String, muted: Boolean = false, folder: Int? = null) = Channel(
        id, name, "", "#76ce90", isPrivate = false, isWebPublic = false, isMuted = muted, isPinned = false,
        isArchived = false, isRecentlyActive = true, folderId = folder,
    )

    private val design = channel(10, "design", folder = 100)
    private val social = channel(11, "social", muted = true)
    private val backend = channel(12, "Backend team", folder = 101)

    private fun realm(
        visibility: Map<Conversation.Topic, TopicVisibility> = emptyMap(),
        unreads: Unreads = Unreads(),
        mutedUsers: Set<Int> = emptySet(),
    ) = RealmState(
        selfUserId = me, realmIconUrl = null, featureLevel = 400, emptyTopicName = "general chat", mandatoryTopics = false,
        maxMessageLength = 10000, maxTopicLength = 60,
        users = users.associateBy { it.id }.toPersistentHashMap(),
        channels = listOf(design, social, backend).associateBy { it.id }.toPersistentHashMap(),
        folders = listOf(
            ChannelFolder(100, "Product", 1, false),
            ChannelFolder(101, "Engineering", 0, false),
            ChannelFolder(102, "Empty", 2, false),
        ).associateBy { it.id }.toPersistentHashMap(),
        topicVisibility = visibility.toPersistentHashMap(), mutedUserIds = mutedUsers, unreads = unreads,
        recentDirect = persistentHashMapOf(), settings = UserSettings(), customEmoji = emptyMap(), emojiDataUrl = "",
        isPresenceOff = false, presenceInterval = 60.seconds, presenceOfflineAfter = 140.seconds,
    )

    private fun message(id: Long, conversation: Conversation, sender: Int = 2) = Message(
        id, conversation, sender, "", null, "", MessageContent(emptyList()), Instant.ofEpochSecond(1_700_000_000 + id),
        emptySet(), isMeMessage = false, isEdited = false,
    )

    private val lunch = Conversation.Topic(10, "lunch")
    private val party = Conversation.Topic(11, "party")
    private val release = Conversation.Topic(12, "release")
    private val ignored = Conversation.Topic(10, "noise")
    private val alma = Conversation.Direct.of(listOf(2), me)
    private val group = Conversation.Direct.of(listOf(2, 3, 4), me)
    private val self = Conversation.Direct.of(emptyList(), me)
    private val unsubscribed = Conversation.Topic(99, "elsewhere")

    private val newest = listOf(
        message(90, lunch),
        message(80, alma),
        message(70, party),
        message(60, release, sender = me),
        message(50, group, sender = 4),
        message(40, ignored),
        message(30, self, sender = me),
        message(20, unsubscribed),
    )
    private val senders = mapOf(lunch to listOf(2, me), release to listOf(me, 3), alma to listOf(2, me), group to listOf(4, 3))

    private fun RealmState.rows(filters: RecentFilters = RecentFilters(), query: String = "", sort: RecentSort = RecentSort()) = recentRows(recentConversations(newest, senders, from = 0), filters, query, sort).map { it.conversation }

    // region Views and filters

    @Test fun standardViewHidesMutedTopicsButNotUnmutedOnesInMutedChannels() {
        val realm = realm(mapOf(ignored to TopicVisibility.MUTED))
        assertEquals(listOf(lunch, release), realm.rows())
        val unmuted = realm(mapOf(ignored to TopicVisibility.MUTED, party to TopicVisibility.UNMUTED))
        assertEquals(listOf(lunch, party, release), unmuted.rows())
        val followed = realm(mapOf(party to TopicVisibility.FOLLOWED))
        assertEquals(listOf(lunch, party, release, ignored), followed.rows())
    }

    @Test fun allTopicsShowsMutedOnesTooButNeverUnsubscribedChannels() {
        val realm = realm(mapOf(ignored to TopicVisibility.MUTED))
        assertEquals(listOf(lunch, party, release, ignored), realm.rows(RecentFilters(view = RecentView.ALL_TOPICS)))
    }

    @Test fun followedTopicsKeepsDirectMessagesWhenIncluded() {
        val realm = realm(mapOf(release to TopicVisibility.FOLLOWED))
        assertEquals(listOf(release), realm.rows(RecentFilters(view = RecentView.FOLLOWED_TOPICS)))
        assertEquals(
            listOf(alma, release, group, self),
            realm.rows(RecentFilters(view = RecentView.FOLLOWED_TOPICS, includeDms = true)),
        )
    }

    @Test fun directMessagesOnlyWhenIncludedAndNotWithOnlyMutedPeople() {
        assertEquals(listOf(lunch, alma, release, group, ignored, self), realm().rows(RecentFilters(includeDms = true)))
        val muted = realm(mutedUsers = setOf(2))
        assertEquals(listOf(lunch, release, group, ignored, self), muted.rows(RecentFilters(includeDms = true)))
    }

    @Test fun unreadAndParticipated() {
        val unreads = Unreads().add(listOf(88, 90), lunch).add(listOf(80), alma, mentioned = true)
        val realm = realm(unreads = unreads)
        assertEquals(listOf(lunch, alma), realm.rows(RecentFilters(includeDms = true, unread = true)))
        // Participated: you wrote in it, as far as the saved history goes.
        assertEquals(listOf(lunch, alma, release, self), realm.rows(RecentFilters(includeDms = true, participated = true)))
        val row = realm.recentConversations(newest, senders, 0).first { it.conversation == alma }
        assertEquals(1, row.unread)
        assertTrue(row.hasMention)
    }

    @Test fun folderFilterHidesDirectMessages() {
        val realm = realm()
        assertEquals(listOf(lunch, ignored), realm.rows(RecentFilters(includeDms = true, folder = FolderFilter.Folder(100))))
        assertEquals(
            listOf(party),
            realm.rows(
                RecentFilters(
                    includeDms = true,
                    view = RecentView.ALL_TOPICS,
                    folder = FolderFilter.Uncategorized,
                ),
            ),
        )
        assertTrue(realm.hasFolders)
        // Any, Uncategorized, then folders with channels in their order; "Empty" has none.
        assertEquals(
            listOf(FolderFilter.Any, FolderFilter.Uncategorized, FolderFilter.Folder(101), FolderFilter.Folder(100)),
            realm.folderChoices(),
        )
        assertEquals(FolderFilter.Any, FolderFilter.of(555, realm.folders))
        assertEquals(FolderFilter.Uncategorized, FolderFilter.of(-101, realm.folders))
        assertEquals(FolderFilter.Folder(100), FolderFilter.of(100, realm.folders))
    }

    @Test fun conversationsFromBeforeTheHistoryAreLeftOut() = assertEquals(
        listOf(lunch, alma),
        realm().recentRows(
            realm().recentConversations(newest, senders, from = 75),
            RecentFilters(includeDms = true),
            "",
            RecentSort(),
        ).map { it.conversation },
    )

    // endregion

    // region Filter field

    @Test fun topicFilterMatchesWordStartsInAnyOrder() {
        assertTrue(topicMatches("", "design", "lunch"))
        assertTrue(topicMatches("lun des", "design", "lunch plans"))
        assertTrue(topicMatches("PLA", "design", "lunch plans"))
        assertFalse(topicMatches("unch", "design", "lunch")) // only the start of a word
        assertFalse(topicMatches("lunch lunch", "design", "lunch")) // each query word takes its own
        assertTrue(topicMatches("lunch lunch", "lunch", "lunch"))
        assertTrue(topicMatches("cafe", "design", "Café talk")) // accents don't matter
        assertTrue(topicMatches("general", "design", "general chat"))
        assertTrue(topicMatches("de li", "design", "lin dev"))
    }

    @Test fun filterFieldInTheList() {
        val realm = realm()
        assertEquals(listOf(release), realm.rows(query = "back rel"))
        // The empty topic matches by the name it's shown with.
        val general = Conversation.Topic(10, "")
        val rows = realm.recentRows(
            realm.recentConversations(listOf(message(1, general)), emptyMap(), 0),
            RecentFilters(),
            "general ch",
            RecentSort(),
        )
        assertEquals(listOf(general), rows.map { it.conversation })
        // Direct messages by the names of the people in them, you included.
        assertEquals(listOf(group), realm.rows(RecentFilters(includeDms = true), query = "zoe"))
        assertEquals(listOf(alma, group), realm.rows(RecentFilters(includeDms = true), query = "alma"))
        assertEquals(listOf(alma, group, self), realm.rows(RecentFilters(includeDms = true), query = "sam"))
    }

    @Test fun directFilterRules() {
        assertTrue(directMatches("tom arb", users))
        assertTrue(directMatches("nobody, tom", users)) // any of the terms
        assertTrue(directMatches("x | glen", users))
        assertTrue(directMatches("glen.brice@", users)) // the start of an email address
        assertTrue(directMatches("3", users)) // a user ID
        assertTrue(directMatches("ørs", users))
        assertTrue(directMatches("Zoe", users))
        assertFalse(directMatches("zoë x", users))
        assertFalse(directMatches("ice", users))
    }

    // endregion

    // region Participants and names

    @Test fun participantsShowFourAndTheRestAsACountButFiveWhenThatsAll() {
        assertEquals(Participants(emptyList(), 0), participants(emptyList()))
        assertEquals(Participants(listOf(1, 2, 3, 4, 5), 0), participants(listOf(1, 2, 3, 4, 5)))
        assertEquals(Participants(listOf(1, 2, 3, 4), 2), participants(listOf(1, 2, 3, 4, 5, 6)))
    }

    @Test fun sendersFromTheSavedHistoryMostRecentFirst() {
        val store = InMemoryMessageDb()
        fun save(id: Long, conversation: Conversation, sender: Int) = store.upsert(listOf(StoredMessage(id, conversation, sender, "", 1_700_000_000 + id, emptyList(), emptyList())))
        save(1, lunch, 2)
        save(2, lunch, 3)
        save(3, Conversation.Topic(10, "LUNCH"), 2)
        save(4, alma, me)
        save(5, alma, 2)
        save(6, release, 3)
        val bySender = store.senders().groupBy { it.conversation }
            .mapValues { (_, people) -> people.sortedByDescending { it.newestId }.map { it.senderId } }
        assertEquals(listOf(2, 3), bySender[lunch])
        assertEquals(listOf(2, me), bySender[alma])
        assertTrue(ConversationSender(release, 3, 6) in store.senders())
        // Rows take them from there, and only you writing makes a conversation yours.
        val rows = realm().recentConversations(listOf(message(3, lunch), message(5, alma)), bySender, 0)
        assertEquals(listOf(alma to true, lunch to false), rows.map { it.conversation to it.participated })
    }

    @Test fun directNamesSortedLikeTheWebApp() {
        val realm = realm()
        assertEquals(listOf("Alma Arbour", "Tom Arbour", "Zoë Ørsted"), realm.directNames(group))
        assertEquals(listOf("Sam Lee"), realm.directNames(self))
    }

    // endregion

    // region Sorting

    private fun row(id: Long, conversation: Conversation, unread: Int = 0) = RecentConversation(conversation, message(id, conversation), unread, false, TopicVisibility.INHERIT, emptyList(), false)

    @Test fun sortsLikeTheTableHeaders() {
        val realm = realm()
        val a = row(5, Conversation.Topic(10, "b topic"), unread = 2)
        val b = row(4, Conversation.Topic(12, "a topic"))
        val c = row(3, Conversation.Topic(10, "a topic"), unread = 5)
        val d = row(2, alma, unread = 2)
        val e = row(1, group)
        fun sorted(sort: RecentSort) = realm.recentRows(
            listOf(a, b, c, d, e),
            RecentFilters(includeDms = true),
            "",
            sort,
        ).map { it.lastId }
        assertEquals(listOf(5L, 4, 3, 2, 1), sorted(RecentSort()))
        val oldest = RecentSort().choose(RecentSortBy.TIME)
        assertEquals(listOf(1L, 2, 3, 4, 5), sorted(oldest))
        // Channel: direct messages first, then channels by name; newest first within one either way.
        val channel = RecentSort().choose(RecentSortBy.CHANNEL)
        assertEquals(listOf(2L, 1, 4, 5, 3), sorted(channel))
        assertEquals(listOf(5L, 3, 4, 1, 2), sorted(channel.choose(RecentSortBy.CHANNEL)))
        // Conversation: channel, then topic.
        assertEquals(listOf(2L, 1, 4, 3, 5), sorted(RecentSort().choose(RecentSortBy.CONVERSATION)))
        // Unread: conversations with unread messages first either way.
        val unread = RecentSort().choose(RecentSortBy.UNREAD)
        assertEquals(listOf(2L, 5, 3, 1, 4), sorted(unread))
        assertEquals(listOf(3L, 5, 2, 4, 1), sorted(unread.choose(RecentSortBy.UNREAD)))
        // Each column keeps its direction, as the web app's headers do.
        assertEquals(listOf(1L, 2, 3, 4, 5), sorted(oldest.choose(RecentSortBy.CHANNEL).choose(RecentSortBy.TIME)))
    }

    // endregion

    // region Relative time

    private val zone = ZoneId.of("Europe/Berlin")
    private val now = ZonedDateTime.of(2026, 12, 18, 15, 0, 0, 0, zone).toInstant()
    private fun ago(minutes: Long) = RelativeTime.of(now.minusSeconds(minutes * 60), now, zone)
    private fun on(year: Int, month: Int, day: Int, hour: Int = 12) = RelativeTime.of(ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant(), now, zone)

    @Test fun relativeTimesAsTheWebAppWritesThem() {
        assertEquals(RelativeTime.JustNow, ago(0))
        assertEquals(RelativeTime.JustNow, ago(2))
        assertEquals(RelativeTime.JustNow, RelativeTime.of(now.plusSeconds(600), now, zone))
        assertEquals(RelativeTime.Minutes(3), ago(3))
        assertEquals(RelativeTime.Minutes(59), ago(59))
        assertEquals(RelativeTime.AnHour, ago(60))
        assertEquals(RelativeTime.AnHour, ago(119))
        assertEquals(RelativeTime.Hours(2), ago(120))
        assertEquals(RelativeTime.Hours(23), ago(23 * 60 + 59))
        // Over a day: by calendar days where you are.
        assertEquals(RelativeTime.Yesterday, ago(24 * 60))
        assertEquals(RelativeTime.Days(2), on(2026, 12, 16, hour = 1))
        assertEquals(RelativeTime.Days(89), on(2026, 9, 20))
        assertEquals(RelativeTime.Date(LocalDate.of(2026, 9, 19), withYear = true), on(2026, 9, 19)) // 90 days, as there
        assertEquals(RelativeTime.Date(LocalDate.of(2026, 9, 18), withYear = false), on(2026, 9, 18))
        assertEquals(RelativeTime.Date(LocalDate.of(2025, 9, 18), withYear = true), on(2025, 9, 18))
    }

    // endregion

    @Test fun topicLinksAsTheWebAppMakesThem() {
        assertEquals(
            "https://chat.example.com/#narrow/channel/10-design/topic/lunch.20plans/with/90",
            topicLink("https://chat.example.com/", 10, "design", "lunch plans", 90),
        )
        assertEquals(
            "https://chat.example.com/#narrow/channel/12-Backend-team/topic/v1.2E0.20.28beta.29.21/with/5",
            topicLink("https://chat.example.com", 12, "Backend team", "v1.0 (beta)!", 5),
        )
        // A name that encodes much longer leaves only the ID.
        assertEquals(
            "https://chat.example.com/#narrow/channel/7/topic/.E2.9C.94.20done/with/1",
            topicLink("https://chat.example.com", 7, "дизайн", "✔ done", 1),
        )
    }

    /**
     * Not a benchmark, a guard and a note: the whole list, worked out again on every event,
     * for a long saved history. Prints what it took; the build machine's JVM, warmed up.
     */
    @Test fun aLongHistoryIsWorkedOutQuickly() {
        // 5,000 different conversations: 500 direct ones with people the realm doesn't know, the rest topics.
        val conversations = (0 until 5_000).map { i ->
            if (i % 10 == 0) Conversation.Direct.of(listOf(1_000 + i), me) else Conversation.Topic(listOf(10, 11, 12)[i % 3], "topic $i")
        }
        assertEquals(5_000, conversations.distinct().size)
        val newest = conversations.mapIndexed { i, conversation -> message(i + 1L, conversation) }
        val senders = conversations.associateWith { listOf(2, 3, me) }
        val state = realm()
        val filters = RecentFilters(includeDms = true)
        val all = state.recentConversations(newest, senders, 0)
        fun whole() = state.recentRows(state.recentConversations(newest, senders, 0), filters, "", RecentSort())
        fun sorted(by: RecentSortBy) = state.recentRows(all, filters, "", RecentSort(by))
        fun typed() = state.recentRows(all, filters, "topic 12", RecentSort())

        fun median(what: () -> Unit): Double {
            repeat(30) { what() } // warms the JIT up
            return (1..15).map { kotlin.time.measureTime(what).inWholeMicroseconds }.sorted()[7] / 1000.0
        }
        val times = mapOf(
            "conversations and rows" to median { whole() },
            "rows by time" to median { sorted(RecentSortBy.TIME) },
            "rows by channel" to median { sorted(RecentSortBy.CHANNEL) },
            "rows by conversation" to median { sorted(RecentSortBy.CONVERSATION) },
            "rows for a filter" to median { typed() },
        )
        println("Recent, 5,000 conversations, medians: " + times.entries.joinToString { "${it.key} ${it.value} ms" })
        // Muted channel "social" is left out of the standard view.
        assertTrue(whole().size > 3_000)
        assertTrue(times.values.all { it < 500 })
    }
}
