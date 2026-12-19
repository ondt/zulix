package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.image.resizePremultiplied
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiChoice
import dev.ondt.zulix.core.model.Emojiset
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.Reaction
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.model.emojiCatalog
import dev.ondt.zulix.core.model.emojiSections
import dev.ondt.zulix.core.model.emojiText
import dev.ondt.zulix.core.model.frequentEmoji
import dev.ondt.zulix.core.model.search
import org.junit.Assert.assertArrayEquals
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
        val names = mapOf(
            "1f603" to listOf("smiley"),
            "1f600" to listOf("grinning", "happy"),
            "1f40c" to listOf("snail"),
            "1fffe" to listOf("from_the_future"),
            "2764" to listOf("heart"),
        )
        val sections = emojiSections(names, custom = listOf(party), frequent = listOf(snail, party, Emoji.popular.first()))
        assertEquals(
            listOf(
                EmojiCategory.FREQUENT to listOf("snail", "party"), // no thumbs up on this server
                EmojiCategory.SMILEYS to listOf("grinning", "smiley", "heart"),
                EmojiCategory.ANIMALS to listOf("snail"),
                EmojiCategory.SYMBOLS to listOf("from_the_future"),
                EmojiCategory.CUSTOM to listOf("party"),
            ),
            sections.map { section -> section.category to section.choices.map { it.emoji.name } },
        )
        assertEquals(listOf("party", "grinning", "smiley", "heart", "snail", "from_the_future"), sections.allChoices().map { it.emoji.name })
    }

    @Test fun searchPutsTheBestMatchFirst() {
        fun choice(code: String, vararg names: String) = EmojiChoice(Emoji(Emoji.UNICODE, code, names.first()), names.toList())
        val choices = listOf(
            choice("1f60d", "heart_eyes"),
            choice("1f44d", "+1", "thumbs_up"),
            choice("1f49a", "green_heart"),
            choice("1f493", "heartbeat"),
            choice("2764", "heart", "love"),
        )
        fun found(query: String, preferred: Set<Emoji> = emptySet()) = choices.search(query, preferred).map { it.emoji.name }
        assertEquals(listOf("heart", "heart_eyes", "heartbeat", "green_heart"), found(":heart"))
        assertEquals(listOf("heart", "green_heart", "heart_eyes", "heartbeat"), found("Heart", setOf(choices[2].emoji)))
        assertEquals(listOf("+1"), found("thumbs up"))
        assertEquals(listOf("heart"), found("love"))
        assertEquals(emptyList<String>(), found("nothing"))
        assertEquals(choices.size, found(" ").size)
    }

    /** What the web app showed for "thi", with made-up names for the organization's own emoji. */
    @Test fun searchRanksLikeTheWebApp() {
        fun own(id: String, name: String) = EmojiChoice(Emoji(Emoji.CUSTOM, id, name), listOf(name))
        fun standard(code: String, vararg names: String) = EmojiChoice(Emoji(Emoji.UNICODE, code, names.first()), names.toList())
        val choices = listOf( // as allChoices() gives them: your organization's own, then the catalog
            own("1", "sad_dog_thinks"), own("2", "this_is_fine"), own("3", "nothing_here"), own("4", "this_is_the_way"),
            own("5", "thinking"),
            standard("1f914", "thinking"),
            standard("2764-fe0f-200d-1fa79", "mending_heart", "healthier", "improving"),
            standard("1f446", "point_up", "this"),
            standard("1f45a", "clothing"),
            standard("1f949", "third_place", "bronze"),
            standard("1fad9", "jar", "container", "nothing"),
            standard("1f9f8", "teddy_bear", "plaything", "plush"),
            standard("1f1ea-1f1f9", "flag_ethiopia"),
            standard("1f600", "grinning"),
        )
        assertEquals(
            listOf(
                "this_is_fine", "this_is_the_way", "thinking", "sad_dog_thinks", // yours that match well, best first
                "point_up", "third_place", // the standard "thinking" gives way to your own
                "nothing_here", "mending_heart", "clothing", "jar", "teddy_bear", "flag_ethiopia", // the name only holds "thi"
            ),
            choices.search("thi").map { it.emoji.name },
        )
        // A frequently used standard emoji with a word that starts so goes first, after an exact match.
        assertEquals(
            listOf("third_place", "this_is_fine"),
            choices.search("thi", preferred = setOf(choices[9].emoji)).map { it.emoji.name }.take(2),
        )
        assertEquals(
            listOf("point_up", "this_is_fine"), // its name "this" is exact
            choices.search("this", preferred = setOf(choices[9].emoji)).map { it.emoji.name }.take(2),
        )
        assertEquals("grinning", choices.search("\uD83D\uDE00").single().emoji.name)
        assertEquals(listOf("this_is_fine"), choices.search("is fine").map { it.emoji.name })
    }

    @Test fun bundledPicturesComeBeforeTheServersOnes() {
        val bundled = mapOf("google" to setOf("1f600", "1f419", "1fae9"), "twitter" to setOf("1f600", "1f419"))
        fun asset(set: String, code: String) = "asset:$set/$code"
        fun server(set: String, code: String) = "https://chat.example/static/generated/emoji/images-$set-64/$code.png"
        val google = server("google", "1f600")
        val twitter = server("twitter", "1f600")
        assertEquals(listOf("asset:google/1f600", google), Emojiset.bundledFirst(listOf(google), bundled, ::asset))
        assertEquals(
            listOf("asset:twitter/1f600", twitter, "asset:google/1f600", google),
            Emojiset.bundledFirst(listOf(twitter, google), bundled, ::asset),
        )
        // Newer than the Twitter set: the server's Twitter picture (which it lacks), then Google's.
        val newer = Emojiset.imageUrls("twitter", "1fae9").map { "https://chat.example$it" }
        assertEquals(listOf(newer[0], "asset:google/1fae9", newer[1]), Emojiset.bundledFirst(newer, bundled, ::asset))
        // Not bundled, or Zulip's own octopus: the server's.
        val other = server("google", "1f40c")
        val octopus = server("google", "1f419")
        assertEquals(listOf(other), Emojiset.bundledFirst(listOf(other), bundled, ::asset))
        assertEquals(listOf(octopus), Emojiset.bundledFirst(listOf(octopus), bundled, ::asset))
        assertEquals(listOf(octopus), Emojiset.bundledFirst(Emojiset.imageUrls("twitter", "1f419").map { "https://chat.example$it" }, bundled, ::asset))
        val custom = "https://chat.example/user_avatars/2/emoji/images/1f600.png"
        assertEquals(listOf(custom), Emojiset.bundledFirst(listOf(custom), bundled, ::asset))
    }

    @Test fun resizingKeepsFlatColorsAndStaysPremultiplied() {
        fun square(size: Int, vararg rgba: Int) = ByteArray(size * size * 4) { rgba[it % 4].toByte() }
        // A flat color stays exactly that color, larger or smaller.
        val red = square(64, 200, 10, 10, 255)
        assertArrayEquals(square(146, 200, 10, 10, 255), resizePremultiplied(red, 64, 64, 146, 146))
        assertArrayEquals(square(41, 200, 10, 10, 255), resizePremultiplied(red, 64, 64, 41, 41))
        assertArrayEquals(red, resizePremultiplied(red, 64, 64, 64, 64))
        // A hard edge between opaque and clear: the filter overshoots, but no color exceeds its alpha.
        val edge = ByteArray(8 * 8 * 4) { i -> if ((i / 4) % 8 < 4) (if (i % 4 == 3) 255 else 120).toByte() else 0 }
        val result = resizePremultiplied(edge, 8, 8, 19, 19)
        for (pixel in 0 until 19 * 19) {
            val alpha = result[pixel * 4 + 3].toInt() and 0xFF
            for (channel in 0 until 3) assertTrue((result[pixel * 4 + channel].toInt() and 0xFF) <= alpha)
        }
        assertEquals(255, result[3].toInt() and 0xFF)
        assertEquals(0, result[18 * 4 + 3].toInt() and 0xFF)
    }
}
