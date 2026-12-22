package dev.ondt.zulix.core.image

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

object StillPictures {
    /**
     * Whether the picture in [stream] can be scaled down row by row while it's read: a PNG that isn't
     * interlaced, or a JPEG with all its colors in one pass, as cameras write them. A progressive JPEG and
     * every other format is held whole first.
     */
    fun isReadInRows(stream: InputStream): Boolean {
        val data = DataInputStream(stream)
        return try {
            when (data.readUnsignedShort()) {
                0x8950 -> {
                    data.skipFully(26)
                    data.readUnsignedByte() == 0
                }

                0xFFD8 -> isJpegInOnePass(data)

                else -> false
            }
        } catch (_: EOFException) {
            false
        }
    }

    private fun isJpegInOnePass(data: DataInputStream): Boolean {
        var colors = 0
        while (true) {
            if (data.readUnsignedByte() != 0xFF) return false
            var marker = data.readUnsignedByte()
            while (marker == 0xFF) marker = data.readUnsignedByte()
            val length = data.readUnsignedShort() - 2
            when (marker) {
                0xC0, 0xC1 -> {
                    data.skipFully(5)
                    colors = data.readUnsignedByte()
                    data.skipFully(length - 6)
                }

                0xDA -> return data.readUnsignedByte() == colors

                // tables, which share these numbers with the kinds of JPEG
                0xC4, 0xC8, 0xCC -> data.skipFully(length)

                in 0xC2..0xCF -> return false

                else -> data.skipFully(length)
            }
        }
    }

    private fun DataInputStream.skipFully(count: Int) {
        repeat(count) { readUnsignedByte() }
    }
}
