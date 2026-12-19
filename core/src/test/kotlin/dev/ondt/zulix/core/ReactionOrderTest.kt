package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.UserSettings
import dev.ondt.zulix.core.model.reactionGroups
import dev.ondt.zulix.core.model.withReaction
import dev.ondt.zulix.core.model.withoutReaction
import dev.ondt.zulix.core.session.Reactor
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.Unreads
import dev.ondt.zulix.core.session.reactionPills
import dev.ondt.zulix.core.session.reactorsByEmoji
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.toPersistentHashMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Reaction pills, their names and their order, as the web app's reactions.ts makes them. */
class ReactionOrderTest {
    private val me = 5
    private val alice = 8
    private val bob = 9
    private val carol = 10
    private val guest = 11

    private val thumbsUp = Emoji(Emoji.UNICODE, "1f44d", "+1")
    private val tada = Emoji(Emoji.UNICODE, "1f389", "tada")
    private val octopus = Emoji(Emoji.UNICODE, "1f419", "octopus")

    private fun realm(showNames: Boolean = true, muted: Set<Int> = emptySet(), guestIndicator: Boolean = true) = RealmState(
        selfUserId = me, realmIconUrl = null, featureLevel = 400, emptyTopicName = "general chat", mandatoryTopics = false,
        maxMessageLength = 10000, maxTopicLength = 60,
        users = listOf(
            User(me, "Me Myself", null, false),
            User(alice, "Alice", null, false),
            User(bob, "Bob", null, false),
            User(carol, "Carol", null, false),
            User(guest, "Gus", null, false, role = User.ROLE_GUEST),
        )
            .associateBy { it.id }.toPersistentHashMap(),
        channels = persistentHashMapOf(), folders = persistentHashMapOf(), topicVisibility = persistentHashMapOf(),
        mutedUserIds = muted, unreads = Unreads(), recentDirect = persistentHashMapOf(),
        settings = UserSettings(showReactionNames = showNames), customEmoji = emptyMap(), emojiDataUrl = "",
        isPresenceOff = false, presenceInterval = 60.seconds, presenceOfflineAfter = 140.seconds,
        guestIndicator = guestIndicator,
    )

    private fun reactions(vararg pairs: Pair<Emoji, Int>) = pairs.map { (emoji, id) -> Reaction(emoji, id) }

    private fun RealmState.labels(reactions: List<Reaction>) = reactionPills(reactions).map { pill ->
        pill.emoji.name to (pill.names?.map(::label) ?: pill.count)
    }

    private fun label(reactor: Reactor) = when {
        reactor.isYou -> "You"
        reactor.isMuted -> if (reactor.isGuest) "Muted user (guest)" else "Muted user"
        reactor.isGuest -> "${reactor.name} (guest)"
        else -> reactor.name
    }

    @Test fun youAreNamedWhereYouReacted() {
        // comma_separated_usernames puts "You" in your own place: first, middle or last.
        assertEquals(
            listOf("+1" to listOf("You", "Alice", "Bob")),
            realm().labels(reactions(thumbsUp to me, thumbsUp to alice, thumbsUp to bob)),
        )
        assertEquals(
            listOf("+1" to listOf("Alice", "You", "Bob")),
            realm().labels(reactions(thumbsUp to alice, thumbsUp to me, thumbsUp to bob)),
        )
        assertEquals(
            listOf("+1" to listOf("Alice", "Bob", "You")),
            realm().labels(reactions(thumbsUp to alice, thumbsUp to bob, thumbsUp to me)),
        )
    }

    @Test fun theTooltipOrderPutsYouFirst() {
        // generate_title: "You (click to remove), Alice and Bob reacted with :+1:", whenever you reacted.
        for (order in listOf(listOf(me, alice, bob), listOf(alice, me, bob), listOf(alice, bob, me))) {
            val listed = realm().reactorsByEmoji(order.map { Reaction(thumbsUp, it) })
            assertEquals(listOf(thumbsUp to listOf(me, alice, bob)), listed.map { (emoji, who) -> emoji to who.map { it.userId } })
        }
        val withoutYou = realm().reactorsByEmoji(reactions(thumbsUp to bob, thumbsUp to alice))
        assertEquals(listOf(bob, alice), withoutYou.single().second.map { it.userId })
    }

    @Test fun namesShowWhileTheWholeMessageHasAtMostThreeReactions() {
        // check_should_display_reactors: the sum over every pill, not per pill.
        assertEquals(
            listOf("+1" to listOf("Alice", "You"), "tada" to listOf("Bob")),
            realm().labels(reactions(thumbsUp to alice, thumbsUp to me, tada to bob)),
        )
        assertEquals(
            listOf("+1" to 2, "tada" to 1, "octopus" to 1),
            realm().labels(reactions(thumbsUp to alice, thumbsUp to me, tada to bob, octopus to carol)),
        )
        assertEquals(listOf("+1" to 4), realm().labels(reactions(thumbsUp to alice, thumbsUp to me, thumbsUp to bob, thumbsUp to carol)))
    }

    @Test fun theSettingTurnsNamesOff() {
        assertEquals(listOf("+1" to 1), realm(showNames = false).labels(reactions(thumbsUp to me)))
        assertNull(realm(showNames = false).reactionPills(reactions(thumbsUp to alice)).single().names)
    }

    @Test fun mutedPeopleAndGuestsAreNamedAsTheWebAppDoes() {
        assertEquals(
            listOf("+1" to listOf("Muted user", "Gus (guest)"), "tada" to listOf("You")),
            realm(muted = setOf(alice)).labels(reactions(thumbsUp to alice, thumbsUp to guest, tada to me)),
        )
        assertEquals(listOf("+1" to listOf("Muted user (guest)")), realm(muted = setOf(guest)).labels(reactions(thumbsUp to guest)))
        assertEquals(listOf("+1" to listOf("Gus")), realm(guestIndicator = false).labels(reactions(thumbsUp to guest)))
    }

    @Test fun pillsGoByTheirFirstReaction() {
        val groups = reactions(tada to alice, thumbsUp to bob, tada to me, octopus to carol, thumbsUp to alice).reactionGroups()
        assertEquals(
            listOf(tada to listOf(alice, me), thumbsUp to listOf(bob, alice), octopus to listOf(carol)),
            groups.map { it.emoji to it.userIds },
        )
    }

    @Test fun aRepeatFromTheServerCountsOnce() {
        val groups = reactions(thumbsUp to alice, thumbsUp to alice, thumbsUp to bob).reactionGroups()
        assertEquals(listOf(alice, bob), groups.single().userIds)
        assertEquals(listOf("+1" to listOf("Alice", "Bob")), realm().labels(reactions(thumbsUp to alice, thumbsUp to alice, thumbsUp to bob)))
    }

    @Test fun aPillKeepsItsNameFromItsFirstReaction() {
        val alias = Emoji(Emoji.UNICODE, "1f44d", "thumbs_up")
        assertEquals("thumbs_up", listOf(Reaction(alias, alice), Reaction(thumbsUp, bob)).reactionGroups().single().emoji.name)
    }

    @Test fun aNewReactionGoesLast() {
        val start = reactions(thumbsUp to alice, tada to bob)
        assertEquals(
            listOf(thumbsUp to listOf(alice, me), tada to listOf(bob)),
            start.withReaction(Reaction(thumbsUp, me)).reactionGroups().map { it.emoji to it.userIds },
        )
        assertEquals(listOf(thumbsUp, tada, octopus), start.withReaction(Reaction(octopus, me)).reactionGroups().map { it.emoji })
        assertSame(start, start.withReaction(Reaction(thumbsUp, alice)))
    }

    @Test fun takingBackTheFirstReactionKeepsThePillInPlace() {
        // add_reaction and remove_reaction keep message.clean_reactions in place: a pill only moves
        // once it's empty and someone reacts again.
        val start = reactions(thumbsUp to me, tada to bob, thumbsUp to alice, thumbsUp to carol)
        val after = start.withoutReaction(Reaction(thumbsUp, me))
        assertEquals(listOf(thumbsUp to listOf(alice, carol), tada to listOf(bob)), after.reactionGroups().map { it.emoji to it.userIds })
        // Then yours again goes at the end of the pill.
        assertEquals(
            listOf(thumbsUp to listOf(alice, carol, me), tada to listOf(bob)),
            after.withReaction(Reaction(thumbsUp, me)).reactionGroups().map { it.emoji to it.userIds },
        )
        // An emptied pill comes back at the end.
        val emptied = start.withoutReaction(Reaction(tada, bob))
        assertEquals(listOf(thumbsUp, tada), emptied.withReaction(Reaction(tada, bob)).reactionGroups().map { it.emoji })
        assertSame(start, start.withoutReaction(Reaction(octopus, me)))
    }

    @Test fun takingBackFromTheMiddleKeepsTheOthersInOrder() {
        val start = reactions(thumbsUp to alice, thumbsUp to me, tada to bob, thumbsUp to carol)
        assertEquals(
            listOf(thumbsUp to listOf(alice, carol), tada to listOf(bob)),
            start.withoutReaction(Reaction(thumbsUp, me)).reactionGroups().map { it.emoji to it.userIds },
        )
        assertEquals(
            listOf("+1" to listOf("Alice", "Carol"), "tada" to listOf("Bob")),
            realm().labels(start.withoutReaction(Reaction(thumbsUp, me))),
        )
    }
}
