package dev.ondt.zulix.data

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.AssumptionViolatedException
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Runs Media3's MP4 reader, the one the players and the frame reader use, over two files:
 * even-width.mp4, and odd-width.mp4, whose container gives an odd width. Android's MediaPlayer
 * may refuse such a file, which browsers and other players play. Media3's reader is plain
 * Java, so it runs here as it does on the phone; decoding is the phone's and isn't tested.
 *
 * The files aren't in the repository: the tests look for them in
 * the folder named by the ZULIX_TESTMEDIA environment variable, and are skipped without them.
 */
@OptIn(UnstableApi::class)
class Mp4ExtractorTest {
    @Before
    fun strictReads() {
        // As in Media3's own tests. Left alone, it would look for a test run in android.os.Build,
        // which is empty off a phone.
        ParsableByteArray.setShouldEnforceLimitOnLegacyMethods(true)
    }

    @Test
    fun readsEveryFrameOfTheFileWithAnOddWidth() {
        val read = extract(testFile("odd-width.mp4"))
        val video = read.tracks.single()
        assertEquals("video/avc", video.format!!.sampleMimeType)
        assertEquals(301, video.times.size)
        assertEquals(4, video.keyframes)
        assertTrue("times never go back", video.times.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(9_990_900L, read.seekMap!!.durationUs)
        assertTrue(read.seekMap!!.isSeekable)
        // The container says the picture is 1565 wide, the stream's own header 1564: an odd width
        // that the phone's decoders may refuse when it's handed to them as is.
        assertEquals(1565, video.format!!.width)
        assertEquals(1262, video.format!!.height)
        val sps = video.format!!.initializationData[0]
        assertEquals(1564, NalUnitUtil.parseSpsNalUnit(sps, 4, sps.size).width)
    }

    @Test
    fun seeksIntoTheMiddleOfTheFileWithAnOddWidth() {
        val bytes = testFile("odd-width.mp4")
        val read = extract(bytes, seekToUs = 5_000_000L)
        val video = read.tracks.single()
        // From the last keyframe before 5 s, to the end.
        assertTrue(video.firstIsKeyframe)
        assertTrue(video.times.first() <= 5_000_000L)
        assertEquals(video.times.size, extract(bytes).tracks.single().times.count { it >= video.times.first() })
    }

    @Test
    fun readsEveryFrameOfTheFileWithAnEvenWidth() {
        val read = extract(testFile("even-width.mp4"))
        val video = read.tracks.single()
        assertEquals("video/avc", video.format!!.sampleMimeType)
        assertEquals(429, video.times.size)
        assertEquals(5, video.keyframes)
        assertEquals(1432, video.format!!.width)
        assertEquals(706, video.format!!.height)
    }

    private fun testFile(name: String): ByteArray {
        val dir = System.getenv("ZULIX_TESTMEDIA") ?: throw AssumptionViolatedException("ZULIX_TESTMEDIA isn't set")
        val file = File(dir, name)
        assumeTrue("$file isn't here", file.isFile)
        return file.readBytes()
    }

    private class Track : TrackOutput {
        var format: Format? = null
        val times = mutableListOf<Long>()
        var keyframes = 0
        var firstIsKeyframe = false
        var bytes = 0L

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val skipped = input.read(ByteArray(length), 0, length)
            if (skipped == C.RESULT_END_OF_INPUT) {
                check(allowEndOfInput)
                return C.RESULT_END_OF_INPUT
            }
            bytes += skipped
            return skipped
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
            bytes += length
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val key = flags and C.BUFFER_FLAG_KEY_FRAME != 0
            if (times.isEmpty()) firstIsKeyframe = key
            times += timeUs
            if (key) keyframes++
        }
    }

    private class Read : ExtractorOutput {
        val tracks = mutableListOf<Track>()
        var seekMap: SeekMap? = null
        override fun track(id: Int, type: Int): TrackOutput = Track().also { tracks += it }
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    /** Reads [bytes] to the end as a player does, from [seekToUs] once the header is in. */
    private fun extract(bytes: ByteArray, seekToUs: Long? = null): Read {
        val extractor: Extractor = Mp4Extractor()
        assertTrue(extractor.sniff(input(bytes, 0)))
        val output = Read()
        extractor.init(output)
        var position = 0L
        var seekPending = seekToUs
        val holder = PositionHolder()
        while (true) {
            val map = output.seekMap
            if (seekPending != null && map != null) {
                val point = map.getSeekPoints(seekPending).first
                // As a player does after a seek: what was read before it is dropped.
                output.tracks.forEach {
                    it.times.clear()
                    it.keyframes = 0
                }
                extractor.seek(point.position, point.timeUs)
                position = point.position
                seekPending = null
            }
            val input = input(bytes, position)
            when (extractor.read(input, holder)) {
                Extractor.RESULT_CONTINUE -> position = input.position
                Extractor.RESULT_SEEK -> position = holder.position
                Extractor.RESULT_END_OF_INPUT -> return output
            }
        }
    }

    private fun input(bytes: ByteArray, position: Long) = DefaultExtractorInput(
        object : DataReader {
            var at = position.toInt()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                if (at >= bytes.size) return C.RESULT_END_OF_INPUT
                val count = minOf(length, bytes.size - at)
                System.arraycopy(bytes, at, buffer, offset, count)
                at += count
                return count
            }
        },
        position,
        bytes.size.toLong(),
    )
}
