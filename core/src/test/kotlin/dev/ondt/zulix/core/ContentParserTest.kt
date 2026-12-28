package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.CodeToken
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.content.MessageContent
import dev.ondt.zulix.core.content.parseMessageContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentParserTest {
    private fun parse(html: String) = parseMessageContent(html).blocks

    /** Nothing the server can produce may lose text, checked on the server's own rendering tests. */
    @Test fun keepsAllTextOfEveryServerFixture() {
        val json = javaClass.getResource("/markdown_test_cases.json")!!.readText()
        val cases = Json.parseToJsonElement(json).jsonObject.getValue("regular_tests").jsonArray
        val problems = cases.mapNotNull { case ->
            val html = case.jsonObject.getValue("expected_output").jsonPrimitive.content
            val expected = Jsoup.parseBodyFragment(html).apply {
                select(".katex-html, .katex-mathml mrow, .message_embed").remove()
                select("time").forEach { it.text("TIME") }
                select("span.emoji").forEach { it.text("") }
            }.text()
            val actual = parseMessageContent(html).allText()
            if (expected.squashed() == actual.squashed()) {
                null
            } else {
                "${case.jsonObject["name"]}:\n  expected ${expected.squashed()}\n  but was  ${actual.squashed()}"
            }
        }
        assertEquals(problems.joinToString("\n"), 0, problems.size)
        assertTrue(cases.size > 200)
    }

    private fun String.squashed() = filterNot { it.isWhitespace() || it == '\u00a0' || it == '\u200b' }

    private fun MessageContent.allText() = blocks.joinToString(" ") { it.allText() }
    private fun List<Inline>.allText(): String = joinToString("") {
        when (it) {
            is Inline.Text -> it.text
            is Inline.Styled -> it.children.allText()
            is Inline.Code -> it.text
            is Inline.Link -> it.children.allText()
            is Inline.Mention -> it.text
            is Inline.Emoji, is Inline.CustomEmoji -> ""
            is Inline.Time -> "TIME"
            is Inline.Math -> it.tex
            is Inline.Picture -> ""
            Inline.LineBreak -> " "
        }
    }
    private fun Block.allText(): String = when (this) {
        is Block.Paragraph -> inlines.allText()

        is Block.Heading -> inlines.allText()

        is Block.Code -> text

        is Block.Quote -> blocks.joinToString(" ") { it.allText() }

        is Block.ItemList -> items.flatten().joinToString(" ") { it.allText() }

        is Block.Spoiler -> (header + content).joinToString(" ") { it.allText() }

        is Block.MathBlock -> tex

        is Block.Table -> (header + rows.flatten()).joinToString(" ") { it.inlines.allText() }

        // These show attributes, not text.
        is Block.Media, is Block.Images, is Block.LinkPreview, is Block.Tweet, Block.Rule -> ""
    }

    @Test fun collapsesWhitespaceAroundLineBreaks() = assertEquals(
        listOf(Block.Paragraph(listOf(Inline.Text("one two"), Inline.LineBreak, Inline.Text("three")))),
        parse("<p>one\ntwo <br>\n three </p>"),
    )

    @Test fun keepsSpacesBetweenStyledWords() = assertEquals(
        "a bold word",
        parseMessageContent("<p>a <strong>bold</strong> word</p>").plainText,
    )

    @Test fun readsCodeWithLanguageAndTokens() = assertEquals(
        listOf(Block.Code("Python", listOf(CodeToken("x", "n"), CodeToken(" ", null), CodeToken("=", "o")))),
        parse(
            """<div class="codehilite" data-code-language="Python"><pre><span></span><code><span class="n">x</span> <span class="o">=</span>
</code></pre></div>""",
        ),
    )

    @Test fun readsMentions() {
        val inlines = (
            parse(
                """<p><span class="user-mention" data-user-id="31">@Cordelia</span>
            <span class="user-mention silent" data-user-id="*">all</span></p>""",
            ).single() as Block.Paragraph
            ).inlines
        assertEquals(Inline.Mention("@Cordelia", 31, Inline.MentionKind.USER, isSilent = false), inlines[0])
        assertEquals(Inline.Mention("all", null, Inline.MentionKind.WILDCARD, isSilent = true), inlines[2])
    }

    @Test fun readsGroupMentionsWithTheirGroup() {
        val inlines = (
            parse(
                """<p><span class="user-group-mention" data-user-group-id="12">@backend</span>
            <span class="user-group-mention silent" data-user-group-id="13">frontend</span></p>""",
            ).single() as Block.Paragraph
            ).inlines
        assertEquals(Inline.Mention("@backend", null, Inline.MentionKind.GROUP, isSilent = false, groupId = 12), inlines[0])
        assertEquals(Inline.Mention("frontend", null, Inline.MentionKind.GROUP, isSilent = true, groupId = 13), inlines[2])
    }

    @Test fun readsEmojiSequences() {
        val inlines = (
            parse("""<p><span aria-label="x" class="emoji emoji-1f1e8-1f1ff" role="img" title="czechia">:czechia:</span><span class="emoji emoji-2764" title="heart">:heart:</span></p>""")
                .single() as Block.Paragraph
            ).inlines
        assertEquals(listOf(Inline.Emoji("🇨🇿", "czechia", "1f1e8-1f1ff"), Inline.Emoji("❤️", "heart", "2764")), inlines)
    }

    @Test fun previewsKeepEmojiOnOneLine() {
        val content = MessageContent(
            parse(
                """<p>Hi <strong>you</strong> <span class="emoji emoji-1f44d" title="thumbs up">:+1:</span></p>
            <ul><li>next</li></ul>""",
            ),
        )
        assertEquals(listOf(Inline.Text("Hi you "), Inline.Emoji("👍", "thumbs up", "1f44d"), Inline.Text(", next")), content.preview)
    }

    @Test fun groupsConsecutiveImages() {
        fun image(n: Int) = """<div class="message_inline_image"><a href="/user_uploads/$n.png" title="$n.png"><img data-original-dimensions="1920x1080" src="/user_uploads/thumbnail/$n.png/840x560.webp"></a></div>"""
        val block = parse("<p>two</p>\n" + image(1) + image(2))[1] as Block.Images
        assertEquals(listOf("/user_uploads/1.png", "/user_uploads/2.png"), block.images.map { it.originalUrl })
        assertEquals(1920 to 1080, block.images[0].let { it.width to it.height })
    }

    // Samples from the server's tests (zerver/tests/test_markdown.py and test_markdown_thumbnail.py at 13.5).

    @Test fun readsYouTubePreviewsAsVideos() {
        val html = """<p><a href="https://youtu.be/hx1mjT73xYE">https://youtu.be/hx1mjT73xYE</a></p>
<div class="youtube-video message_inline_image"><a data-id="hx1mjT73xYE" href="https://youtu.be/hx1mjT73xYE"><img src="https://i.ytimg.com/vi/hx1mjT73xYE/default.jpg"></a></div>"""
        val video = (parse(html)[1] as Block.Images).images.single()
        assertEquals(MediaKind.YOUTUBE, video.kind)
        assertEquals("https://youtu.be/hx1mjT73xYE", video.originalUrl)
        // The web app's sharper picture for older messages.
        assertEquals("https://i.ytimg.com/vi/hx1mjT73xYE/mqdefault.jpg", video.thumbnailUrl)
    }

    @Test fun readsOEmbedVideosAsVideos() {
        val html = """<div class="embed-video message_inline_image"><a data-id="&lt;iframe src=&quot;https://player.vimeo.com/video/58336187&quot;&gt;&lt;/iframe&gt;" href="https://vimeo.com/58336187" title="Big Buck Bunny"><img src="https://external-content.zulipcdn.net/external_content/abc/123"></a></div>"""
        val video = (parse(html).single() as Block.Images).images.single()
        assertEquals(MediaKind.EMBED_VIDEO to "https://vimeo.com/58336187", video.kind to video.originalUrl)
        assertEquals("Big Buck Bunny", video.title)
    }

    @Test fun putsVideosInGalleriesWithImages() {
        val html = """<div class="message_inline_image message_inline_video"><a href="/user_uploads/2/ab/clip.mp4" title="clip.mp4"><video preload="metadata" src="/user_uploads/2/ab/clip.mp4"></video></a></div><div class="message_inline_image"><a href="/user_uploads/2/cd/a.png" title="a.png"><img data-original-dimensions="128x56" data-animated="true" src="/user_uploads/thumbnail/2/cd/a.png/840x560-anim.webp"></a></div>"""
        val (video, image) = (parse(html).single() as Block.Images).images
        assertEquals(MediaKind.VIDEO, video.kind)
        assertEquals("/user_uploads/2/ab/clip.mp4", video.thumbnailUrl)
        assertEquals(MediaKind.IMAGE, image.kind)
        assertTrue(image.isAnimated)
        assertEquals(128 to 56, image.width to image.height)
    }

    @Test fun readsExternalVideosFromTheirLink() {
        val html = """<div class="message_inline_image message_inline_video"><a href="https://example.com/v.mp4"><video preload="metadata" src="https://external-content.zulipcdn.net/external_content/785b/6874"></video></a></div>"""
        val video = (parse(html).single() as Block.Images).images.single()
        assertEquals("https://external-content.zulipcdn.net/external_content/785b/6874", video.thumbnailUrl)
        assertEquals("https://example.com/v.mp4", video.originalUrl)
    }

    @Test fun readsAudioAsAPlayer() = assertEquals(
        listOf(Block.Media("https://external-content.zulipcdn.net/external_content/57cf/6874", "Audio link")),
        parse("""<p><audio controls data-original-url="http://example.com/audio.mp3" preload="metadata" src="https://external-content.zulipcdn.net/external_content/57cf/6874" title="Audio link"></audio></p>"""),
    )

    private fun inlineImage(name: String) = """<img alt="$name" class="inline-image" data-original-content-type="image/png" data-original-dimensions="128x128" data-original-src="/user_uploads/2/ab/$name.png" src="/user_uploads/thumbnail/2/ab/$name.png/840x560.webp">"""

    @Test fun makesAGalleryOfAnImageAloneInItsParagraph() {
        val images = parse("<p>${inlineImage("a")}</p>").single() as Block.Images
        assertEquals("/user_uploads/2/ab/a.png", images.images.single().originalUrl)
        assertEquals(false to false, images.textBefore to images.textAfter)
    }

    @Test fun makesAGalleryOfImagesOnTheirOwnLines() {
        val blocks = parse("<p>before<br>\n${inlineImage("a")}<br>\n${inlineImage("b")}<br>\nafter</p>")
        assertEquals(listOf("Paragraph", "Images", "Paragraph"), blocks.map { it::class.simpleName })
        val images = blocks[1] as Block.Images
        assertEquals(2, images.images.size)
        assertEquals(true to true, images.textBefore to images.textAfter)
        assertEquals(listOf(Inline.Text("before")), (blocks[0] as Block.Paragraph).inlines)
        assertEquals(listOf(Inline.Text("after")), (blocks[2] as Block.Paragraph).inlines)
    }

    @Test fun keepsImagesThatRunOnWithTheTextInTheLine() {
        val inlines = (parse("<p>before ${inlineImage("a")} after</p>").single() as Block.Paragraph).inlines
        assertEquals(listOf("Text", "Picture", "Text"), inlines.map { it::class.simpleName })
        assertEquals(128, (inlines[1] as Inline.Picture).image.width)
    }

    @Test fun keepsImagesOutsideParagraphsInTheLine() {
        val item = (parse("<ul>\n<li>${inlineImage("a")}</li>\n</ul>").single() as Block.ItemList).items.single()
        assertEquals("Picture", ((item.single() as Block.Paragraph).inlines.single())::class.simpleName)
    }

    @Test fun readsSpoilersAndNestedLists() {
        val spoiler = parse("""<div class="spoiler-block"><div class="spoiler-header"><p>Head</p></div><div class="spoiler-content" aria-hidden="true"><ul><li>a<ul><li>b</li></ul></li></ul></div></div>""")
            .single() as Block.Spoiler
        val list = spoiler.content.single() as Block.ItemList
        assertEquals(listOf("Paragraph", "ItemList"), list.items.single().map { it::class.simpleName })
    }

    @Test fun tellsLooseListsFromTightOnes() {
        val tight = parse("<ul>\n<li>One</li>\n<li>Two<ul>\n<li>\n<p>A</p>\n</li>\n</ul>\n</li>\n</ul>").single() as Block.ItemList
        assertEquals(false, tight.loose)
        assertEquals(true, (tight.items[1][1] as Block.ItemList).loose)
        val loose = parse("<ol start=\"3\">\n<li>\n<p>A</p>\n</li>\n<li>\n<p>B</p>\n</li>\n</ol>").single() as Block.ItemList
        assertEquals(3 to true, loose.start to loose.loose)
    }

    @Test fun tellsMessagesOfOnlyEmojiAsTheWebAppDoes() {
        fun emoji(n: Int) = """<span class="emoji emoji-1f44d" title="thumbs up">:+1:</span>""".repeat(n)
        val custom = """<img alt=":party:" class="emoji" src="/user_avatars/2/emoji/images/1.png" title="party">"""
        fun only(html: String) = parseMessageContent(html).isOnlyEmoji
        assertEquals(true, only("<p>${emoji(1)}</p>"))
        // No limit on how many.
        assertEquals(true, only("<p>${emoji(8)} $custom</p>"))
        assertEquals(false, only("<p>${emoji(2)} hi</p>"))
        assertEquals(false, only("<p>${emoji(1)}<br>${emoji(1)}</p>"))
        assertEquals(false, only("<p><strong>${emoji(1)}</strong></p>"))
        // Only the message as a whole: not a quote, list or second paragraph of only emoji.
        assertEquals(false, only("<blockquote>\n<p>${emoji(1)}</p>\n</blockquote>"))
        assertEquals(false, only("<ul>\n<li>${emoji(1)}</li>\n</ul>"))
        assertEquals(false, only("<p>${emoji(1)}</p>\n<p>${emoji(1)}</p>"))
    }

    @Test fun tellsTheDirectionByTheFirstStrongCharacter() {
        fun rtl(html: String) = parseMessageContent(html).isRtl
        assertEquals(true, rtl("<p>שלום world</p>"))
        assertEquals(true, rtl("<p>123 — مرحبا</p>"))
        assertEquals(false, rtl("<p>hello שלום</p>"))
        assertEquals(false, rtl("<p>123 !?</p>"))
        // A mention's name counts, as it's text there too.
        assertEquals(false, rtl("""<p><span class="user-mention" data-user-id="1">@Alice</span> שלום</p>"""))
        // Isolated text doesn't.
        assertEquals(false, rtl("<p>\u2067שלום\u2069 hello</p>"))
    }
}
