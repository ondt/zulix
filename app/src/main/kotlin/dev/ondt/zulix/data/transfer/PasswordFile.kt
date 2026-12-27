package dev.ondt.zulix.data.transfer

import androidx.annotation.VisibleForTesting
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.PwHash
import com.goterl.lazysodium.interfaces.SecretStream
import com.sun.jna.NativeLong
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer

/**
 * A file encrypted with a password, as libsodium's documentation builds one: Argon2id makes the key from the password, and
 * a secretstream (XChaCha20-Poly1305) encrypts the content in chunks. Nobody can change, cut off, repeat or reorder a chunk unnoticed.
 *
 * The file, with numbers in big-endian:
 * - [MAGIC], then the [ExportFile.FORMAT] in one byte
 * - Argon2id's passes and its memory in KiB, four bytes each, and the salt
 * - the secretstream's header
 * - an empty first chunk, authenticated together with everything before it
 * - SHA-256 of everything before it. It protects nothing, and only tells a damaged start from a wrong password
 * - the content, in chunks of [CHUNK] bytes. The last one, which can be shorter, has the tag FINAL
 */
object PasswordFile {
    private val MAGIC = "ZULIX-EXPORT".encodeToByteArray()

    /** How many bytes [isOne] needs. */
    val NAME_BYTES = MAGIC.size

    // libsodium's MODERATE, well over what OWASP asks for at least.
    private const val PASSES = 3
    private const val MEMORY_KIB = 256 * 1024

    // A file can ask for anything. More than this would only keep the phone busy or use up its memory.
    private const val MOST_PASSES = 10
    private const val MOST_MEMORY_KIB = MEMORY_KIB
    private const val LEAST_MEMORY_KIB = 8

    private const val CHUNK = 64 * 1024
    private const val HASH_BYTES = 32
    private const val PARAMETER_BYTES = 8
    private val HEAD_BYTES = MAGIC.size + 1 + PARAMETER_BYTES + PwHash.SALTBYTES + SecretStream.HEADERBYTES

    private val sodium by lazy { LazySodiumAndroid(SodiumAndroid()) }

    /** Writes the start of the file to [output]. What's written to the result is encrypted, and only [Encrypting.finish] makes it whole. */
    fun encrypt(output: OutputStream, password: CharSequence): Encrypting = encrypt(output, password, PASSES, MEMORY_KIB)

    /** With another strength of the key, only so that tests are fast. */
    @VisibleForTesting
    internal fun encrypt(output: OutputStream, password: CharSequence, passes: Int, memoryKib: Int): Encrypting {
        val salt = ByteArray(PwHash.SALTBYTES).also { SecureRandom().nextBytes(it) }
        val key = key(password, salt, passes, memoryKib)
        val state = SecretStream.State()
        val streamHeader = ByteArray(SecretStream.HEADERBYTES)
        try {
            check(sodium.cryptoSecretStreamInitPush(state, streamHeader, key)) { "init_push failed" }
        } finally {
            key.fill(0)
        }
        val start = ByteBuffer.allocate(HEAD_BYTES)
        start.put(MAGIC).put(ExportFile.FORMAT.toByte()).putInt(passes).putInt(memoryKib).put(salt).put(streamHeader)
        val head = start.array()
        val first = ByteArray(SecretStream.ABYTES)
        check(
            sodium.cryptoSecretStreamPush(state, first, LongArray(1), ByteArray(1), 0, head, head.size.toLong(), SecretStream.TAG_MESSAGE),
        ) { "push failed" }
        output.write(head)
        output.write(first)
        output.write(hash(head, first))
        return Encrypting(output, state)
    }

    /** Collects what's written into chunks. [close] writes nothing, so that a file whose writing failed never looks whole. */
    class Encrypting internal constructor(private val output: OutputStream, private val state: SecretStream.State) :
        OutputStream() {
        private val chunk = ByteArray(CHUNK)
        private var size = 0
        private val encrypted = ByteArray(CHUNK + SecretStream.ABYTES)

        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            var from = offset
            var left = length
            while (left > 0) {
                if (size == CHUNK) push(SecretStream.TAG_MESSAGE)
                val count = minOf(left, CHUNK - size)
                bytes.copyInto(chunk, size, from, from + count)
                size += count
                from += count
                left -= count
            }
        }

        /** Writes the last chunk. */
        fun finish() {
            push(SecretStream.TAG_FINAL)
        }

        /** Forgets the key, whether it's finished or not. */
        fun erase() {
            chunk.fill(0)
            state.erase()
        }

        private fun push(tag: Byte) {
            check(sodium.cryptoSecretStreamPush(state, encrypted, chunk, size.toLong(), tag)) { "push failed" }
            output.write(encrypted, 0, size + SecretStream.ABYTES)
            size = 0
        }
    }

    /** The start of a file, which can be read without the password. */
    class Start internal constructor(internal val input: InputStream, internal val head: ByteArray, internal val first: ByteArray)

    /** Whether [bytes], the first of a file, are those of one like this. */
    fun isOne(bytes: ByteArray) = bytes.size >= MAGIC.size && bytes.copyOf(MAGIC.size).contentEquals(MAGIC)

    /** Reads the start of [input], and throws a [FileProblemException] if it isn't a file that this version can open. */
    fun open(input: InputStream): Start {
        val name = ByteArray(MAGIC.size + 1)
        val length = input.readFully(name)
        if (length < MAGIC.size || !isOne(name)) throw FileProblemException(FileProblem.NOT_ZULIX)
        if (length < name.size) throw FileProblemException(FileProblem.DAMAGED)
        // Before anything else, as another format may go on differently.
        if (name.last() != ExportFile.FORMAT.toByte()) throw FileProblemException(FileProblem.NEWER)
        val head = name.copyOf(HEAD_BYTES)
        val first = ByteArray(SecretStream.ABYTES)
        val expected = ByteArray(HASH_BYTES)
        val isWhole = input.readFully(head, name.size) == head.size && input.readFully(first) == first.size &&
            input.readFully(expected) == expected.size
        if (!isWhole || !hash(head, first).contentEquals(expected)) throw FileProblemException(FileProblem.DAMAGED)
        return Start(input, head, first)
    }

    /**
     * The content of the file. Reading it throws a [FileProblemException] where it was changed or cut off, so nothing of it may be used
     * before [Decrypting.requireEnd] has returned.
     */
    fun decrypt(start: Start, password: CharSequence): Decrypting {
        val head = ByteBuffer.wrap(start.head, MAGIC.size + 1, start.head.size - MAGIC.size - 1)
        val passes = head.getInt()
        val memory = head.getInt()
        val salt = ByteArray(PwHash.SALTBYTES).also(head::get)
        val streamHeader = ByteArray(SecretStream.HEADERBYTES).also(head::get)
        if (passes !in 1..MOST_PASSES || memory !in LEAST_MEMORY_KIB..MOST_MEMORY_KIB) throw FileProblemException(FileProblem.DAMAGED)
        val key = key(password, salt, passes, memory)
        val state = SecretStream.State()
        val tag = ByteArray(1)
        val isRight = try {
            sodium.cryptoSecretStreamInitPull(state, streamHeader, key) && sodium.cryptoSecretStreamPull(
                state,
                ByteArray(1),
                LongArray(1),
                tag,
                start.first,
                start.first.size.toLong(),
                start.head,
                start.head.size.toLong(),
            )
        } finally {
            key.fill(0)
        }
        if (!isRight) {
            state.erase()
            throw FileProblemException(FileProblem.WRONG_PASSWORD)
        }
        if (tag[0] != SecretStream.TAG_MESSAGE) throw FileProblemException(FileProblem.DAMAGED)
        return Decrypting(start.input, state)
    }

    class Decrypting internal constructor(private val input: InputStream, private val state: SecretStream.State) : InputStream() {
        private val encrypted = ByteArray(CHUNK + SecretStream.ABYTES)
        private val chunk = ByteArray(CHUNK)
        private var position = 0
        private var size = 0
        private var isLast = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (position == size) {
                if (isLast) return -1
                pull()
            }
            val count = minOf(length, size - position)
            chunk.copyInto(bytes, offset, position, position + count)
            position += count
            return count
        }

        private fun pull() {
            val length = input.readFully(encrypted)
            val tag = ByteArray(1)
            // Shorter ones make no sense, and libsodium has to be spared them.
            if (length < SecretStream.ABYTES || !sodium.cryptoSecretStreamPull(state, chunk, tag, encrypted, length.toLong())) {
                throw FileProblemException(FileProblem.DAMAGED)
            }
            isLast = tag[0] == SecretStream.TAG_FINAL
            // Every chunk but the last is full, and nothing comes after that one.
            if (if (isLast) input.read() >= 0 else length < encrypted.size) throw FileProblemException(FileProblem.DAMAGED)
            position = 0
            size = length - SecretStream.ABYTES
        }

        /** Reads what's left of the content. Throws a [FileProblemException] unless the file is whole. */
        fun requireEnd() {
            while (!isLast) pull()
        }

        /** Forgets the key and the content. */
        fun erase() {
            chunk.fill(0)
            state.erase()
        }
    }

    private fun key(password: CharSequence, salt: ByteArray, passes: Int, memoryKib: Int): ByteArray {
        // Keyboards may write the same letter as one character or as two.
        val bytes = Normalizer.normalize(password, Normalizer.Form.NFKC).encodeToByteArray()
        val key = ByteArray(SecretStream.KEYBYTES)
        try {
            val isMade = sodium.cryptoPwHash(
                key,
                key.size,
                bytes,
                bytes.size,
                salt,
                passes.toLong(),
                NativeLong(memoryKib * 1024L),
                PwHash.Alg.PWHASH_ALG_ARGON2ID13,
            )
            if (!isMade) throw FileProblemException(FileProblem.NO_MEMORY)
        } finally {
            bytes.fill(0)
        }
        return key
    }

    /** Also what's in native memory. */
    private fun SecretStream.State.erase() {
        clear()
        k.fill(0)
        nonce.fill(0)
    }

    private fun hash(head: ByteArray, first: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
        update(head)
        digest(first)
    }

    /** Fills [bytes] from [from] on, and returns how many it has then, which is fewer only at the end. */
    private fun InputStream.readFully(bytes: ByteArray, from: Int = 0): Int {
        var size = from
        while (size < bytes.size) {
            val count = read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        return size
    }
}
