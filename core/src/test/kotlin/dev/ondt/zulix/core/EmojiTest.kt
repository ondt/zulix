package dev.ondt.zulix.core

import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.emojiCatalog
import dev.ondt.zulix.core.model.emojiSections
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.model.frequentEmoji
import dev.ondt.zulix.core.model.search
import dev.ondt.zulix.core.content.parseMessageContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EmojiTest {
    private val snail = Emoji(Emoji.UNICODE, "1f40c", "snail")
    private val party = Emoji(Emoji.CUSTOM, "3", "party")

    @Test fun theCatalogIsComplete() {
        val standard = EmojiCategory.entries - EmojiCategory.FREQUENT - EmojiCategory.CUSTOM
        assertEquals(standard, emojiCatalog.keys.toList())
        val codes = emojiCatalog.values.flatten()
        assertTrue(codes.size > 1800)
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(codes.all { emojiText(it) != null })
        assertTrue(Emoji.popular.all { it.code in codes })
        assertEquals("1f600", emojiCatalog.getValue(EmojiCategory.SMILEYS).first())
    }

    @Test fun sectionsFollowTheCatalogAndLoseNothing() {
        val names = mapOf("1f603" to listOf("smiley"), "1f600" to listOf("grinning", "happy"), "1f40c" to listOf("snail"),
            "1fffe" to listOf("from_the_future"), "2764" to listOf("heart"))
        val sections = emojiSections(names, custom = listOf(party), frequent = listOf(snail, party, Emoji.popular.first()))
        assertEquals(listOf(
            EmojiCategory.FREQUENT to listOf("snail", "party"), // no thumbs up on this server
            EmojiCategory.SMILEYS to listOf("grinning", "smiley", "heart"),
            EmojiCategory.ANIMALS to listOf("snail"),
            EmojiCategory.SYMBOLS to listOf("from_the_future"),
            EmojiCategory.CUSTOM to listOf("party"),
        ), sections.map { section -> section.category to section.choices.map { it.emoji.name } })
        assertEquals(listOf("party", "grinning", "smiley", "heart", "snail", "from_the_future"), sections.allChoices().map { it.emoji.name })
    }

    @Test fun searchPutsTheBestMatchFirst() {
        fun choice(code: String, vararg names: String) = EmojiChoice(Emoji(Emoji.UNICODE, code, names.first()), names.toList())
        val choices = listOf(choice("1f60d", "heart_eyes"), choice("1f44d", "+1", "thumbs_up"), choice("1f49a", "green_heart"),
            choice("1f493", "heartbeat"), choice("2764", "heart", "love"))
        fun found(query: String, preferred: Set<Emoji> = emptySet()) = choices.search(query, preferred).map { it.emoji.name }
        assertEquals(listOf("heart", "heart_eyes", "heartbeat", "green_heart"), found(":heart"))
        assertEquals(listOf("heart", "green_heart", "heart_eyes", "heartbeat"), found("Heart", setOf(choices[2].emoji)))
        assertEquals(listOf("+1"), found("thumbs up"))
        assertEquals(listOf("heart"), found("love"))
        assertEquals(emptyList<String>(), found("nothing"))
        assertEquals(choices.size, found(" ").size)
    }

    private fun message(id: Long, vararg reactions: Reaction) = Message(id, Conversation.Topic(1, "t"), 8, "Aaron", null, "",
        parseMessageContent(""), Instant.EPOCH, emptySet(), isMeMessage = false, isEdited = false, reactions = reactions.toList())

    @Test fun frequentEmojiStartWithThePopularOnes() = assertEquals(Emoji.popular, frequentEmoji(emptyList(), 5))

    @Test fun yourOwnReactionsCountMost() {
        val messages = (1L..4).map { message(it, Reaction(snail, 5), Reaction(party, 8)) }
        val frequent = frequentEmoji(messages, 5)
        assertEquals(snail, frequent.first())
        assertEquals(Emoji.popular, frequent.drop(1).take(6))
        assertEquals(listOf(party), frequent.drop(7)) // joins the row the snail started
        assertEquals(Emoji.popular, frequentEmoji(messages.take(1), 5)) // once isn't a habit
    }
}
