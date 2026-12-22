package dev.ondt.zulix.core.image

import kotlin.math.max
import kotlin.math.min

/**
 * When to draw a custom emoji from the picture it was uploaded as rather than the server's copy.
 *
 * The server keeps each upload at the emoji's address plus ".original" (zerver/lib/upload upload_emoji_image)
 * and serves a copy made 64 px square (zerver/lib/thumbnail.py resize_emoji): a still picture is scaled
 * until its shorter side is 64 px and cropped to the middle square; an animated one is scaled until its
 * longer side is 64 px and padded with transparency. The copy can't add detail to an emoji drawn above
 * 64 px, and the upload can't add any if it's no larger than 64 px on the side that counts.
 *
 * Uploads can be large (5 MiB by default, MAX_EMOJI_FILE_SIZE_MIB), so the app keeps a copy of each made
 * no larger than it ever draws one, see [storedSide], and remembers per address what it found, see
 * [OriginalRecord]. An emoji uploaded again gets a new id and so a new address.
 */
object EmojiOriginals {
    /** The side of the server's copy (zerver/lib/thumbnail.py DEFAULT_EMOJI_SIZE). */
    const val SERVER_SIZE = 64

    /** Stored copies are a multiple of this, so a small change of font size doesn't make new ones. */
    const val STEP = 64

    /** An animated upload is kept as it is, as there's no way to make a smaller animated copy on the phone, if not larger than this. */
    const val ANIMATED_KEEP_BYTES = 1L shl 20

    /** Nor larger than this on its longer side: each frame is read whole before it's scaled. */
    const val ANIMATED_KEEP_SIDE = 640

    /** Larger uploads aren't fetched. It's far more than servers take, as only a small copy is kept. */
    private const val MAX_DOWNLOAD_BYTES = 50L shl 20

    /** The most pixels of an upload that may be in memory at once: they take 64 MB. Most formats have to be read whole. */
    const val MAX_PIXELS = 16L * 1000 * 1000

    /** The most pixels of an upload that's scaled down while it's read ([StillPictures.isReadInRows]), which only takes time. */
    const val MAX_PIXELS_IN_ROWS = 210L * 1000 * 1000

    /** The most fetched ahead of time each time the app runs. The rest come as they're drawn, or the next time. */
    const val MAX_PRELOAD_BYTES = 32L shl 20

    /** The most to fetch of the upload of the emoji at [url]. GIFs are nearly always animated, and larger ones wouldn't be kept. */
    fun maxDownload(url: String): Long = if (url.endsWith(".gif", ignoreCase = true)) ANIMATED_KEEP_BYTES else MAX_DOWNLOAD_BYTES

    fun originalUrl(url: String) = "$url.original"

    /** Where a stored copy is kept in the emoji disk cache. The side is in it, so that a larger copy replaces it cleanly. */
    fun diskKey(url: String, stored: Int) = "original $stored $url"

    /**
     * The side of the copies to store, for [largestDrawn] px, the largest an emoji is drawn on this
     * phone (emoji-only messages at its font size and screen density): rounded up to a [STEP],
     * which leaves some room for a larger font, and never below two steps.
     */
    fun storedSide(largestDrawn: Int): Int = max(2 * STEP, (largestDrawn + STEP - 1) / STEP * STEP)

    /** How many pixels of an upload would end up across the emoji: the shorter side of a still one, the longer of an animated one. */
    fun detailSide(width: Int, height: Int, isAnimated: Boolean): Int = if (isAnimated) max(width, height) else min(width, height)

    /** What to do with an upload that's arrived. */
    fun decide(width: Int, height: Int, isAnimated: Boolean, bytes: Long, cap: Int, isReadInRows: Boolean = false): OriginalDecision {
        val side = detailSide(width, height, isAnimated)
        val pixels = width.toLong() * height
        val sample = if (isReadInRows) sampleSize(side, min(side, cap)) else 1
        return when {
            side <= SERVER_SIZE -> OriginalDecision.Small(side)

            pixels > MAX_PIXELS_IN_ROWS || pixels / sample / sample > MAX_PIXELS -> OriginalDecision.Heavy(side)

            isAnimated && (bytes > ANIMATED_KEEP_BYTES || side > ANIMATED_KEEP_SIDE) -> OriginalDecision.Heavy(side)

            isAnimated -> OriginalDecision.KeepAsIs(side)

            else -> {
                val stored = min(side, cap)
                OriginalDecision.Derive(side, stored, sampleSize(side, stored))
            }
        }
    }

    /**
     * The largest power of two to shrink a picture by while reading it, so that [side] still has
     * at least [target] pixels left for the bicubic filter to make the rest of the way.
     */
    fun sampleSize(side: Int, target: Int): Int {
        var sample = 1
        while (side / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Whether an emoji drawn [drawn] px square is drawn from its stored copy. */
    fun uses(record: OriginalRecord?, drawn: Int): Boolean =
        drawn > SERVER_SIZE && record is OriginalRecord.Ready && record.stored > SERVER_SIZE

    /** Whether the upload is worth fetching (again), with copies stored at [cap] px. */
    fun needsFetch(record: OriginalRecord?, cap: Int): Boolean = when (record) {
        null -> true

        // the font got larger
        is OriginalRecord.Ready -> !record.isAnimated && record.stored < min(record.side, cap)

        OriginalRecord.Absent, is OriginalRecord.Small, is OriginalRecord.Heavy -> false
    }

    /**
     * Which of [urls] (in the order they're wanted) to fetch ahead of time: only on a network that
     * doesn't count data, as uploads can add up to tens of MB (see [MAX_PRELOAD_BYTES]). Otherwise
     * the server's copies do.
     */
    fun toPreload(urls: List<String>, records: (String) -> OriginalRecord?, cap: Int, isUnmetered: Boolean): List<String> =
        if (!isUnmetered) emptyList() else urls.distinct().filter { needsFetch(records(it), cap) }

    /**
     * Whether an emoji drawn [drawn] px square fetches its upload now, rather than waiting for the
     * preloader. Only where data is free, as profile pictures do; a stored copy is used on any network.
     */
    fun fetchesOnDemand(drawn: Int, record: OriginalRecord?, cap: Int, isUnmetered: Boolean): Boolean =
        isUnmetered && drawn > SERVER_SIZE && needsFetch(record, cap)

    /** The addresses in [records] that none of the organization's emoji ([urls]) has any more. */
    fun stale(records: Set<String>, urls: Set<String>): Set<String> = records - urls
}

/** What's been found about one custom emoji's upload, kept across restarts. */
sealed interface OriginalRecord {
    /** The server has none (emoji uploaded before servers kept them answer 404), or the phone can't read it. */
    data object Absent : OriginalRecord

    /** No larger than the server's copy where it counts ([EmojiOriginals.detailSide]): it adds nothing. */
    data class Small(val side: Int) : OriginalRecord

    /** Too large to fetch or read, or animated and too large to play from: the server's copy is used. */
    data class Heavy(val side: Int) : OriginalRecord

    /**
     * A copy is in the emoji disk cache: a still upload cropped square and made [stored] px, or an
     * animated one as it is ([stored] is then its [side]).
     */
    data class Ready(val side: Int, val stored: Int, val isAnimated: Boolean) : OriginalRecord

    fun encode(): String = when (this) {
        // Not "absent": earlier versions also wrote that for copies that were fine.
        Absent -> "none"

        is Small -> "small $side"

        is Heavy -> "large $side" // not "heavy", which was written at lower limits

        is Ready -> "ready $side $stored ${if (isAnimated) "animated" else "still"}"
    }

    companion object {
        /** Null for anything not made by [encode], such as a later version's. */
        fun decode(text: String): OriginalRecord? {
            val parts = text.split(' ')
            val numbers = parts.drop(1).mapNotNull { it.toIntOrNull() }
            return when (parts[0]) {
                "none" -> Absent

                "small" -> numbers.singleOrNull()?.let(::Small)

                "large" -> numbers.singleOrNull()?.let(::Heavy)

                "ready" -> if (parts.size == 4 && numbers.size == 2 && parts[3] in setOf("animated", "still")) {
                    Ready(numbers[0], numbers[1], parts[3] == "animated")
                } else {
                    null
                }

                else -> null
            }
        }
    }
}

sealed interface OriginalDecision {
    data class Small(val side: Int) : OriginalDecision
    data class Heavy(val side: Int) : OriginalDecision
    data class KeepAsIs(val side: Int) : OriginalDecision

    /** Crop the middle [side] square, read at 1/[sampleSize], and scale it to [stored] px. */
    data class Derive(val side: Int, val stored: Int, val sampleSize: Int) : OriginalDecision
}

/** Tells animated pictures from still ones, as both the server (libvips' pages) and the app's image loader see them. */
object ImageFrames {
    /**
     * At least 2 for a GIF or WebP of more than one frame, else 1. Other formats count as still:
     * neither the server's libvips nor the app's image loader (Coil 3.7: GIF, WebP, HEIF only)
     * plays animated PNG or AVIF, so their 64 px copies are still as well.
     */
    fun count(bytes: ByteArray): Int = when {
        bytes.startsWith("GIF87a") || bytes.startsWith("GIF89a") -> gifFrames(bytes)
        bytes.startsWith("RIFF") && bytes.size >= 12 && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> webpFrames(bytes)
        else -> 1
    }

    fun isAnimated(bytes: ByteArray) = count(bytes) > 1

    /** Whether a picture that starts with [start] can have more than one frame. */
    fun mayBeAnimated(start: ByteArray): Boolean = start.startsWith("GIF8") ||
        (start.size > 20 && start.startsWith("RIFF") && String(start, 8, 8, Charsets.ISO_8859_1) == "WEBPVP8X" && start.u8(20) and 2 != 0)

    private fun ByteArray.startsWith(text: String) = size >= text.length && text.indices.all { this[it] == text[it].code.toByte() }

    private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF

    /** Counts image descriptors, stopping at the second. */
    private fun gifFrames(bytes: ByteArray): Int {
        var at = 13
        if (bytes.size < at) return 1
        val packed = bytes.u8(10)
        if (packed and 0x80 != 0) at += 3 * (1 shl ((packed and 7) + 1))
        var frames = 0
        fun skipBlocks(): Boolean {
            while (at < bytes.size) {
                val length = bytes.u8(at++)
                if (length == 0) return true
                at += length
            }
            return false
        }
        while (at < bytes.size && frames < 2) {
            when (bytes.u8(at++)) {
                // an extension: its label, then its blocks
                0x21 -> {
                    at++
                    if (!skipBlocks()) break
                }

                0x2C -> {
                    if (at + 9 > bytes.size) break
                    val local = bytes.u8(at + 8)
                    at += 9
                    if (local and 0x80 != 0) at += 3 * (1 shl ((local and 7) + 1))
                    at++ // the LZW code size
                    frames++
                    if (!skipBlocks()) break
                }

                else -> break // 0x3B ends it; anything else is damage
            }
        }
        return frames.coerceAtLeast(1)
    }

    /** Counts ANMF chunks, stopping at the second. */
    private fun webpFrames(bytes: ByteArray): Int {
        var at = 12
        var frames = 0
        while (at + 8 <= bytes.size && frames < 2) {
            val type = String(bytes, at, 4, Charsets.ISO_8859_1)
            val length = bytes.u8(at + 4) or (bytes.u8(at + 5) shl 8) or (bytes.u8(at + 6) shl 16) or (bytes.u8(at + 7) shl 24)
            if (length < 0) break
            if (type == "ANMF") frames++
            at += 8 + length + (length and 1)
        }
        return frames.coerceAtLeast(1)
    }
}
