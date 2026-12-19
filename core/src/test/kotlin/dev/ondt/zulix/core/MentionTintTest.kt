package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.MentionTint
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.model.mentionTint
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** The row tints of the web app's message_list_view.ts, mention_classname. */
class MentionTintTest {
    private val me = 5
    private val subscribed = Conversation.Topic(7, "lunch")
    private val unsubscribed = Conversation.Topic(9, "elsewhere")
    private val direct = Conversation.Direct.of(listOf(8), me)

    private val ofMe = """<span class="user-mention" data-user-id="5">@Me</span>"""
    private val ofMeSilent = """<span class="user-mention silent" data-user-id="5">Me</span>"""
    private val ofAaron = """<span class="user-mention" data-user-id="8">@Aaron</span>"""
    private val ofGroup = """<span class="user-group-mention" data-user-group-id="12">@backend</span>"""
    private val ofAll = """<span class="user-mention channel-wildcard-mention" data-user-id="*">@all</span>"""
    private val ofTopic = """<span class="topic-mention">@topic</span>"""

    private fun tint(html: String, vararg flags: String, conversation: Conversation = subscribed) = Message(
        1, conversation, 8, "Aaron", null, html, parseMessageContent(html), Instant.EPOCH, flags.toSet(),
        isMeMessage = false, isEdited = false,
    )
        .mentionTint(me) { it == subscribed.channelId }

    @Test fun noMentionFlagNoTint() {
        assertEquals(null, tint("<p>hi $ofMe</p>"))
        assertEquals(null, tint("<p>hi $ofGroup</p>", "read"))
    }

    @Test fun aMentionOfYouByNameIsDirect() {
        assertEquals(MentionTint.YOU, tint("<p>hi $ofMe</p>", "mentioned"))
        assertEquals(MentionTint.YOU, tint("<p>hi $ofMe</p>", "mentioned", conversation = direct))
        // Anywhere in the message, and it wins over the others.
        assertEquals(
            MentionTint.YOU,
            tint(
                "<blockquote><ul><li><p><strong>$ofMe</strong> $ofGroup $ofAll</p></li></ul></blockquote>",
                "mentioned",
                "stream_wildcard_mentioned",
            ),
        )
        assertEquals(
            MentionTint.YOU,
            tint(
                "<table><thead><tr><th>a</th></tr></thead><tbody><tr><td>$ofMe</td></tr></tbody></table>",
                "mentioned",
            ),
        )
    }

    @Test fun inAChannelYoureNotSubscribedToADirectMentionHasNoTint() = assertEquals(null, tint("<p>hi $ofMe</p>", "mentioned", conversation = unsubscribed))

    @Test fun aGroupYoureInIsAGroupMention() {
        // The server flags a mention of your group "mentioned" too.
        assertEquals(MentionTint.GROUP, tint("<p>hi $ofGroup</p>", "mentioned"))
        assertEquals(MentionTint.GROUP, tint("<p>hi $ofGroup $ofAaron</p>", "mentioned", conversation = direct))
        // Wherever it is.
        assertEquals(MentionTint.GROUP, tint("<p>hi $ofGroup</p>", "mentioned", conversation = unsubscribed))
    }

    @Test fun aSilentMentionOfYouDoesntMakeItDirect() = assertEquals(MentionTint.GROUP, tint("<p>$ofMeSilent $ofGroup</p>", "mentioned"))

    @Test fun wildcardsAreGroupMentions() {
        assertEquals(MentionTint.GROUP, tint("<p>$ofAll</p>", "stream_wildcard_mentioned"))
        assertEquals(MentionTint.GROUP, tint("<p>$ofTopic</p>", "topic_wildcard_mentioned"))
        assertEquals(MentionTint.GROUP, tint("<p>$ofAll</p>", "wildcard_mentioned", conversation = unsubscribed))
        // A mention of you without the "mentioned" flag, as after an edit the flags don't know of yet.
        assertEquals(MentionTint.GROUP, tint("<p>$ofMe $ofAll</p>", "stream_wildcard_mentioned"))
    }
}
