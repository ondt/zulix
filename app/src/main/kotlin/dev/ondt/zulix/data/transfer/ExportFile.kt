package dev.ondt.zulix.data.transfer

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Why a file can't be imported. */
enum class FileProblem {
    /** It isn't one that Zulix exported. */
    NOT_ZULIX,

    /** Its format is one that this version doesn't know. */
    NEWER,

    /** Something in it is missing or was changed. */
    DAMAGED,
    WRONG_PASSWORD,

    /** Making the key takes more memory than the phone has free. */
    NO_MEMORY,
}

class FileProblemException(val problem: FileProblem) : Exception(problem.name)

/**
 * The file that an export writes: a ZIP with
 * - `zulix.json`, always first: [ExportedData] as JSON
 * - `uploads/<id>` for each file that a draft waits for
 * - `SHA256SUMS`, always last: the checksums of all the others, as `sha256sum` writes and checks them. Without it the file is cut off
 *
 * With a password, that ZIP is the content of a [PasswordFile].
 */
internal object ExportFile {
    /** Goes up when an older version couldn't read the file, whether it's in how that's encrypted or what's in it. */
    const val FORMAT = 1

    const val DATA = "zulix.json"
    const val UPLOADS = "uploads/"
    private const val SUMS = "SHA256SUMS"

    /** Far more than anyone's drafts have files. */
    private const val MOST_ENTRIES = 10_000
    private const val LONGEST_NAME = 100
    private const val MOST_SUM_BYTES = 4 * 1024 * 1024

    class Writer(output: OutputStream) {
        private val zip = ZipOutputStream(output)
        private val sums = LinkedHashMap<String, String>()

        /** Adds what [write] writes as the file [name]. */
        suspend fun add(name: String, write: suspend (OutputStream) -> Unit) {
            val digest = MessageDigest.getInstance("SHA-256")
            zip.putNextEntry(ZipEntry(name))
            write(
                object : OutputStream() {
                    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        zip.write(bytes, offset, length)
                        digest.update(bytes, offset, length)
                    }
                },
            )
            zip.closeEntry()
            sums[name] = digest.digest().toHexString()
        }

        /** Without it, the file counts as cut off. */
        fun finish() {
            zip.putNextEntry(ZipEntry(SUMS))
            zip.write(text(sums).encodeToByteArray())
            zip.closeEntry()
            zip.finish()
        }
    }

    /**
     * Reads the ZIP in [input] and gives each file in it to [onFile], which doesn't have to read it. The first is always [DATA]. Throws a
     * [FileProblemException] if it isn't whole, so nothing of it may be used before this returns.
     */
    suspend fun read(input: InputStream, onFile: suspend (name: String, content: InputStream) -> Unit) = try {
        val zip = ZipInputStream(input)
        val sums = LinkedHashMap<String, String>()
        while (true) {
            val name = zip.nextEntry?.name ?: throw FileProblemException(if (sums.isEmpty()) FileProblem.NOT_ZULIX else FileProblem.DAMAGED)
            if (sums.isEmpty() && name != DATA) throw FileProblemException(FileProblem.NOT_ZULIX)
            if (name == SUMS) {
                if (zip.readAtMost(MOST_SUM_BYTES).decodeToString() != text(sums)) throw FileProblemException(FileProblem.DAMAGED)
                break
            }
            if (name in sums || sums.size == MOST_ENTRIES || name.length > LONGEST_NAME) throw FileProblemException(FileProblem.DAMAGED)
            val content = Summed(zip)
            onFile(name, content)
            val rest = ByteArray(DEFAULT_BUFFER_SIZE)
            while (content.read(rest) >= 0) currentCoroutineContext().ensureActive()
            sums[name] = content.sum()
        }
    } catch (_: EOFException) {
        throw FileProblemException(FileProblem.DAMAGED)
    } catch (_: ZipException) {
        throw FileProblemException(FileProblem.DAMAGED)
    } catch (_: IllegalArgumentException) {
        throw FileProblemException(FileProblem.DAMAGED) // a name that isn't UTF-8
    }

    private fun text(sums: Map<String, String>) = sums.entries.joinToString("") { (name, sum) -> "$sum  $name\n" }

    /** What's read of the current file, which closing leaves open. */
    private class Summed(private val zip: ZipInputStream) : InputStream() {
        private val digest = MessageDigest.getInstance("SHA-256")

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
            zip.read(bytes, offset, length).also { if (it > 0) digest.update(bytes, offset, it) }

        fun sum(): String = digest.digest().toHexString()
    }
}

/** All of it, or a [FileProblemException] if that's more than [limit]. */
internal fun InputStream.readAtMost(limit: Int): ByteArray {
    val all = ByteArrayOutputStream()
    val piece = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(piece)
        if (count < 0) return all.toByteArray()
        if (all.size() + count > limit) throw FileProblemException(FileProblem.DAMAGED)
        all.write(piece, 0, count)
    }
}
