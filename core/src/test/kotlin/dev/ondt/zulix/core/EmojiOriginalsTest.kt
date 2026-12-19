package dev.ondt.zulix.core

import dev.ondt.zulix.core.image.EmojiOriginals
import dev.ondt.zulix.core.image.ImageFrames
import dev.ondt.zulix.core.image.OriginalDecision
import dev.ondt.zulix.core.image.OriginalRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class EmojiOriginalsTest {
    private val ready = OriginalRecord.Ready(side = 512, stored = 192, isAnimated = false)

    @Test fun storedCopiesCoverTheLargestEmojiRoundedUp() {
        // Emoji-only messages: 45.7sp, at 3.75x and the usual font size 171 px.
        assertEquals(192, EmojiOriginals.storedSide(171))
        assertEquals(192, EmojiOriginals.storedSide(192))
        assertEquals(256, EmojiOriginals.storedSide(193))
        assertEquals(128, EmojiOriginals.storedSide(80)) // never below two steps
    }

    @Test fun theUploadIsUsedOnlyAboveTheServersSize() {
        assertFalse(EmojiOriginals.uses(ready, 64))
        assertTrue(EmojiOriginals.uses(ready, 65))
        assertTrue(EmojiOriginals.uses(ready, 105)) // the picker at 3.75x
        assertFalse(EmojiOriginals.uses(null, 171)) // not there yet: the server's copy
        assertFalse(EmojiOriginals.uses(OriginalRecord.Absent, 171))
        assertFalse(EmojiOriginals.uses(OriginalRecord.Small(64), 171))
        assertFalse(EmojiOriginals.uses(OriginalRecord.Heavy(900), 171))
        assertTrue(EmojiOriginals.uses(OriginalRecord.Ready(65, 65, isAnimated = false), 171))
    }

    @Test fun anUploadNoLargerThanTheCopyIsNotUsed() {
        // A still one is cropped, so its shorter side counts; an animated one is padded, so its longer.
        assertEquals(OriginalDecision.Small(64), EmojiOriginals.decide(300, 64, isAnimated = false, bytes = 9000, cap = 192))
        assertEquals(OriginalDecision.Small(48), EmojiOriginals.decide(48, 48, isAnimated = false, bytes = 900, cap = 192))
        assertEquals(OriginalDecision.KeepAsIs(300), EmojiOriginals.decide(300, 64, isAnimated = true, bytes = 9000, cap = 192))
        assertEquals(OriginalDecision.Small(64), EmojiOriginals.decide(64, 30, isAnimated = true, bytes = 900, cap = 192))
    }

    @Test fun stillUploadsAreStoredNoLargerThanDrawn() {
        assertEquals(OriginalDecision.Derive(100, 100, 1), EmojiOriginals.decide(100, 120, isAnimated = false, bytes = 9000, cap = 192))
        assertEquals(OriginalDecision.Derive(300, 192, 1), EmojiOriginals.decide(300, 400, isAnimated = false, bytes = 9000, cap = 192))
        // Read at an eighth (250 px), then filtered down to 192.
        assertEquals(OriginalDecision.Derive(2000, 192, 8), EmojiOriginals.decide(2000, 2000, isAnimated = false, bytes = 4_000_000, cap = 192))
        assertEquals(1, EmojiOriginals.sampleSize(383, 192))
        assertEquals(2, EmojiOriginals.sampleSize(384, 192))
    }

    @Test fun heavyAnimatedUploadsAreNotKept() {
        assertEquals(OriginalDecision.KeepAsIs(640), EmojiOriginals.decide(640, 480, isAnimated = true, bytes = 1L shl 20, cap = 192))
        assertEquals(OriginalDecision.Heavy(641), EmojiOriginals.decide(641, 480, isAnimated = true, bytes = 9000, cap = 192))
        assertEquals(OriginalDecision.Heavy(200), EmojiOriginals.decide(200, 200, isAnimated = true, bytes = (1L shl 20) + 1, cap = 192))
    }

    @Test fun whatsKnownIsNotAskedAgain() {
        assertTrue(EmojiOriginals.needsFetch(null, 192))
        assertFalse(EmojiOriginals.needsFetch(OriginalRecord.Absent, 192)) // a 404 is remembered
        assertFalse(EmojiOriginals.needsFetch(OriginalRecord.Small(60), 192))
        assertFalse(EmojiOriginals.needsFetch(OriginalRecord.Heavy(900), 192))
        assertFalse(EmojiOriginals.needsFetch(ready, 192))
        assertFalse(EmojiOriginals.needsFetch(ready, 128)) // a smaller font keeps the larger copy
        // A larger font needs a larger copy, if the upload has the pixels.
        assertTrue(EmojiOriginals.needsFetch(ready, 256))
        assertFalse(EmojiOriginals.needsFetch(OriginalRecord.Ready(150, 150, isAnimated = false), 256))
        assertFalse(EmojiOriginals.needsFetch(OriginalRecord.Ready(500, 500, isAnimated = true), 256))
    }

    @Test fun originalsArePreloadedOnlyWhereDataIsFree() {
        val records = mapOf("a" to OriginalRecord.Absent, "b" to ready)
        val urls = listOf("c", "a", "b", "d", "c")
        assertEquals(emptyList<String>(), EmojiOriginals.toPreload(urls, records::get, 192, isUnmetered = false))
        assertEquals(listOf("c", "d"), EmojiOriginals.toPreload(urls, records::get, 192, isUnmetered = true))
    }

    @Test fun onAMeteredNetworkOnlyMessagesFetchUploads() {
        assertTrue(EmojiOriginals.fetchesOnDemand(171, null, 192, isUnmetered = false, isInMessage = true))
        assertFalse(EmojiOriginals.fetchesOnDemand(105, null, 192, isUnmetered = false, isInMessage = false))
        assertTrue(EmojiOriginals.fetchesOnDemand(105, null, 192, isUnmetered = true, isInMessage = false))
        assertFalse(EmojiOriginals.fetchesOnDemand(64, null, 192, isUnmetered = true, isInMessage = true))
        assertFalse(EmojiOriginals.fetchesOnDemand(171, OriginalRecord.Absent, 192, isUnmetered = true, isInMessage = true))
        assertFalse(EmojiOriginals.fetchesOnDemand(171, ready, 192, isUnmetered = true, isInMessage = true))
    }

    @Test fun recordsSurviveARestart() {
        listOf(
            OriginalRecord.Absent,
            OriginalRecord.Small(64),
            OriginalRecord.Heavy(800),
            ready,
            OriginalRecord.Ready(300, 300, isAnimated = true),
        ).forEach {
            assertEquals(it, OriginalRecord.decode(it.encode()))
        }
        assertNull(OriginalRecord.decode("ready 1 2"))
        assertNull(OriginalRecord.decode("later 3"))
        assertNull(OriginalRecord.decode(""))
    }

    @Test fun anEmojiUploadedAgainIsFetchedAgain() {
        // Uploading under the same name makes a new emoji with a new id, so a new address
        // (zerver/actions/realm_emoji.py check_add_realm_emoji, zerver/lib/emoji.py get_emoji_file_name).
        val old = "https://chat.example/user_avatars/2/emoji/images/aaaa1111.png"
        val new = "https://chat.example/user_avatars/2/emoji/images/bbbb2222.png"
        val records = mapOf(old to ready)
        assertEquals(setOf(old), EmojiOriginals.stale(records.keys, setOf(new)))
        assertEquals(listOf(new), EmojiOriginals.toPreload(listOf(new), records::get, 192, isUnmetered = true))
        assertEquals("original 192 $new", EmojiOriginals.diskKey(new, 192))
        assertEquals("$new.original", EmojiOriginals.originalUrl(new))
    }

    @Test fun animatedPicturesAreToldFromStillOnes() {
        assertEquals(1, ImageFrames.count(gif(frames = 1)))
        assertEquals(2, ImageFrames.count(gif(frames = 2)))
        assertEquals(2, ImageFrames.count(gif(frames = 5))) // stops counting at two
        assertTrue(ImageFrames.isAnimated(gif(frames = 3, colorTable = false)))
        assertEquals(1, ImageFrames.count(webp("VP8L")))
        assertEquals(1, ImageFrames.count(webp("VP8X", "ANIM", "ANMF")))
        assertTrue(ImageFrames.isAnimated(webp("VP8X", "ANIM", "ANMF", "ANMF")))
        assertFalse(ImageFrames.isAnimated(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertFalse(ImageFrames.isAnimated(ByteArray(0)))
        assertFalse(ImageFrames.isAnimated("GIF89a".toByteArray())) // cut short
    }

    /** A 2 by 2 GIF of [frames] frames, each after a graphic control extension, as animated GIFs have. */
    private fun gif(frames: Int, colorTable: Boolean = true) = ByteArrayOutputStream().apply {
        write("GIF89a".toByteArray())
        write(byteArrayOf(2, 0, 2, 0, if (colorTable) 0x80.toByte() else 0, 0, 0))
        if (colorTable) write(ByteArray(6))
        // Netscape looping extension.
        write(byteArrayOf(0x21, 0xFF.toByte(), 11))
        write("NETSCAPE2.0".toByteArray())
        write(byteArrayOf(3, 1, 0, 0, 0))
        repeat(frames) {
            write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0))
            write(byteArrayOf(0x2C, 0, 0, 0, 0, 2, 0, 2, 0, 0x80.toByte()))
            write(ByteArray(6)) // a local color table
            write(byteArrayOf(2, 3, 0x44, 0x01, 0x05, 0))
        }
        write(0x3B)
    }.toByteArray()

    private fun webp(vararg chunks: String) = ByteArrayOutputStream().apply {
        write("RIFF".toByteArray())
        write(ByteArray(4))
        write("WEBP".toByteArray())
        chunks.forEach { type ->
            write(type.toByteArray())
            write(byteArrayOf(5, 0, 0, 0)) // an odd length, padded
            write(ByteArray(6))
        }
    }.toByteArray()
}
