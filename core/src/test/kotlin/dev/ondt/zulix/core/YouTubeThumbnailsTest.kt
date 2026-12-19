package dev.ondt.zulix.core

import dev.ondt.zulix.core.content.Block
import dev.ondt.zulix.core.content.Image
import dev.ondt.zulix.core.content.MediaKind
import dev.ondt.zulix.core.content.PreviewSource
import dev.ondt.zulix.core.content.nextPreviewSource
import dev.ondt.zulix.core.content.parseMessageContent
import dev.ondt.zulix.core.content.previewSources
import dev.ondt.zulix.core.content.proxiedOriginal
import dev.ondt.zulix.core.content.sendsLoginTo
import dev.ondt.zulix.core.content.youTubeVideoId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeThumbnailsTest {
    private val id = "hx1mjT73xYE"
    private val mq = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    /** As zerver/lib/camo.py writes it; the digest is the server's secret's, any hex here. */
    private fun camo(url: String, base: String = "/external_content/") = base + "0123456789abcdef0123456789abcdef01234567/" + url.toByteArray().joinToString("") { "%02x".format(it) }

    private fun preview(src: String, dataId: String? = id, kind: String = "youtube-video") = parseMessageContent("""<div class="$kind message_inline_image"><a ${dataId?.let { "data-id=\"$it\"" }.orEmpty()} href="https://www.youtube.com/watch?v=$id"><img src="$src"></a></div>""")
        .blocks.filterIsInstance<Block.Images>().single().images.single()

    @Test fun readsTheIdFromTheProxiedAddress() {
        assertEquals(mq, proxiedOriginal(camo(mq)))
        assertEquals(id, youTubeVideoId(camo(mq), id))
        assertEquals(id, preview(camo(mq)).youTubeId)
        // A proxy elsewhere, as on Zulip Cloud.
        assertEquals(id, preview(camo(mq, "https://uploads.zulipusercontent.net/")).youTubeId)
        // The server's address for the picture stays what the preview falls back to.
        assertEquals(camo(mq), preview(camo(mq)).thumbnailUrl)
    }

    @Test fun readsTheIdFromThePlainAddress() {
        assertEquals(id, youTubeVideoId(mq, id))
        assertEquals(id, preview(mq).youTubeId)
        // Older messages' 120x90 picture, which the parser reads as the 320x180 one.
        assertEquals(id, preview("https://i.ytimg.com/vi/$id/default.jpg").youTubeId)
    }

    @Test fun takesTheIdOnlyWhenTheDataIdAgrees() {
        assertEquals(id, preview(camo(mq), dataId = null).youTubeId)
        assertEquals(id, preview(mq, dataId = id).youTubeId)
        assertNull(preview(camo(mq), dataId = "someOtherId").youTubeId)
        assertNull(youTubeVideoId(mq, "someOtherId"))
    }

    @Test fun leavesOtherPicturesAlone() {
        // Another picture through the proxy, or the proxy's address undecodable.
        assertNull(preview(camo("https://example.com/vi/$id/mqdefault.jpg")).youTubeId)
        assertNull(preview(camo("http://i.ytimg.com/vi/$id/mqdefault.jpg")).youTubeId)
        assertNull(preview("/external_content/abc/123").youTubeId)
        assertNull(preview("/external_content/abc/zz").youTubeId)
        assertNull(preview("https://i.ytimg.com.example.com/vi/$id/mqdefault.jpg").youTubeId)
        // Old proxied 120x90 pictures keep their own size, so they aren't enlarged and stay as they are.
        assertNull(preview(camo("https://i.ytimg.com/vi/$id/default.jpg")).youTubeId)
        // Not a YouTube preview, even with YouTube's picture.
        assertNull(preview(camo(mq), kind = "embed-video").youTubeId)
        assertNull(preview(camo(mq), dataId = null, kind = "message_inline_ref").youTubeId)
    }

    @Test fun triesYouTubesLargerPicturesThenTheServers() {
        val server = "https://chat.example.com" + camo(mq)
        val sources = previewSources(preview(camo(mq)), server)
        assertEquals(
            listOf(
                PreviewSource("https://i.ytimg.com/vi/$id/maxresdefault.jpg"),
                PreviewSource("https://i.ytimg.com/vi/$id/hqdefault.jpg", cropsToWide = true),
                PreviewSource(server, isServers = true),
            ),
            sources,
        )
        assertEquals(0, nextPreviewSource(sources, -1) { false })
        assertEquals(1, nextPreviewSource(sources, 0) { false })
        assertEquals(2, nextPreviewSource(sources, 1) { false })
        assertNull(nextPreviewSource(sources, 2) { false })
        // A picture known to be missing is passed over, never the server's.
        assertEquals(1, nextPreviewSource(sources, -1) { it.endsWith("maxresdefault.jpg") })
        assertEquals(2, nextPreviewSource(sources, -1) { true })
    }

    @Test fun otherPicturesHaveOnlyTheServers() {
        val image = Image("/user_uploads/thumbnail/1/a.png/840x560.webp", "/user_uploads/1/a.png", "", 10, 10, false)
        assertEquals(
            listOf(PreviewSource("https://chat.example.com/x", isServers = true)),
            previewSources(image, "https://chat.example.com/x"),
        )
        // An ID on anything but a YouTube preview is ignored.
        assertEquals(1, previewSources(image.copy(kind = MediaKind.EMBED_VIDEO, youTubeId = id), "x").size)
    }

    @Test fun sendsTheLoginOnlyToYourOwnServersUploads() {
        val realm = "https://chat.example.com"
        assertTrue(sendsLoginTo("https://chat.example.com/user_uploads/2/ab/a.png", realm))
        assertTrue(sendsLoginTo("https://CHAT.example.com:443/user_uploads/thumbnail/2/ab/a.png/840x560.webp", realm))
        // YouTube's pictures, and every other host.
        assertFalse(sendsLoginTo("https://i.ytimg.com/vi/$id/maxresdefault.jpg", realm))
        assertFalse(sendsLoginTo("https://i.ytimg.com/vi/$id/hqdefault.jpg", realm))
        assertFalse(sendsLoginTo("https://i.ytimg.com/user_uploads/a.png", realm))
        assertFalse(sendsLoginTo("https://chat.example.com.evil.com/user_uploads/a.png", realm))
        assertFalse(sendsLoginTo("https://evil.com/user_uploads/a.png?https://chat.example.com", realm))
        assertFalse(sendsLoginTo("https://chat.example.com@evil.com/user_uploads/a.png", realm))
        assertFalse(sendsLoginTo("https://uploads.zulipusercontent.net/user_uploads/a.png", realm))
        // Your server, but not by the same scheme or port, or not an upload: the image proxy too.
        assertFalse(sendsLoginTo("http://chat.example.com/user_uploads/a.png", realm))
        assertFalse(sendsLoginTo("https://chat.example.com:8443/user_uploads/a.png", realm))
        assertFalse(sendsLoginTo("https://chat.example.com" + camo(mq), realm))
        assertFalse(sendsLoginTo("https://chat.example.com/static/images/a.png", realm))
        assertFalse(sendsLoginTo("not a url", realm))
    }
}
