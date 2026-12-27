package dev.ondt.zulix.data.transfer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random

/** Here, because the app has libsodium only for Android. */
class PasswordFileTest {
    private val content = Random(1).nextBytes(CHUNK * 2 + 1000)

    /** With the least that libsodium takes for making the key, which is fast. */
    private fun encrypt(content: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        val encrypting = PasswordFile.encrypt(output, PASSWORD, passes = 1, memoryKib = 8)
        encrypting.write(content)
        encrypting.finish()
        encrypting.erase()
        return output.toByteArray()
    }

    private fun decrypt(file: ByteArray, password: String = PASSWORD): ByteArray {
        val decrypting = PasswordFile.decrypt(PasswordFile.open(file.inputStream()), password)
        return decrypting.readBytes().also {
            decrypting.requireEnd()
            decrypting.erase()
        }
    }

    private fun problem(file: ByteArray, password: String = PASSWORD) = assertThrows(FileProblemException::class.java) { decrypt(file, password) }.problem

    private fun ByteArray.changedAt(index: Int) = copyOf().also { it[index] = (it[index] + 1).toByte() }

    @Test fun whatIsEncryptedIsReadAgain() {
        // Around the ends of chunks too.
        for (size in listOf(0, 1, CHUNK - 1, CHUNK, CHUNK + 1, content.size)) {
            val some = content.copyOf(size)
            assertArrayEquals("$size", some, decrypt(encrypt(some)))
        }
    }

    @Test fun anExportHasTheFullStrength() {
        val output = ByteArrayOutputStream()
        PasswordFile.encrypt(output, PASSWORD).apply {
            write(content)
            finish()
            erase()
        }
        val file = output.toByteArray()
        assertEquals(3, ByteBuffer.wrap(file).getInt(PARAMETERS))
        assertEquals(256 * 1024, ByteBuffer.wrap(file).getInt(PARAMETERS + 4))
        assertArrayEquals(content, decrypt(file))
    }

    @Test fun aWrongPasswordIsToldFromDamage() {
        assertEquals(FileProblem.WRONG_PASSWORD, problem(encrypt(content), "greenhouse-lettuce"))
        assertEquals(FileProblem.WRONG_PASSWORD, problem(encrypt(content), ""))
    }

    @Test fun aFileThatWasCutOffIsDamaged() {
        val file = encrypt(content)
        // In the start, right after it, in a chunk, between two and by a single byte.
        for (size in listOf(PARAMETERS + 2, START, START + 1000, START + CHUNK + CHUNK_EXTRA, file.size - 1)) {
            assertEquals("$size", FileProblem.DAMAGED, problem(file.copyOf(size)))
        }
        assertEquals("longer", FileProblem.DAMAGED, problem(file + 0))
    }

    @Test fun aChangedByteInTheHeaderIsNoticed() {
        val file = encrypt(content)
        assertEquals(FileProblem.NOT_ZULIX, problem(file.changedAt(0)))
        assertEquals(FileProblem.NEWER, problem(file.changedAt(PARAMETERS - 1)))
        for (index in PARAMETERS until START) assertEquals("$index", FileProblem.DAMAGED, problem(file.changedAt(index)))
    }

    @Test fun aChangedByteInAChunkIsNoticed() {
        val file = encrypt(content)
        for (index in listOf(START, START + 1000, START + CHUNK + CHUNK_EXTRA, file.size - 1)) {
            assertEquals("$index", FileProblem.DAMAGED, problem(file.changedAt(index)))
        }
    }

    private companion object {
        const val PASSWORD = "greenhouse-tomato"

        // As PasswordFile describes the file, written out so that a change of the format is noticed.
        const val CHUNK = 64 * 1024
        const val CHUNK_EXTRA = 17
        const val PARAMETERS = 12 + 1
        const val START = PARAMETERS + 8 + 16 + 24 + CHUNK_EXTRA + 32
    }
}
