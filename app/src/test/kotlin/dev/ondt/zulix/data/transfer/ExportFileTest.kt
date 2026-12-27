package dev.ondt.zulix.data.transfer

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.EmojiPickStore
import dev.ondt.zulix.data.TwoAccounts
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** The content of an export, which is all of one without a password. PasswordFileTest, on Android, has the encryption around it. */
class ExportFileTest {
    private val json = """{"format": 1}""".encodeToByteArray()

    // Random, so that it's as long in the ZIP.
    private val upload = Random(1).nextBytes(100_000)
    private val names = listOf(ExportFile.DATA, ExportFile.UPLOADS + "seedlings")

    private val whole = runBlocking {
        val output = ByteArrayOutputStream()
        val writer = ExportFile.Writer(output)
        writer.add(names[0]) { it.write(json) }
        writer.add(names[1]) { it.write(upload) }
        writer.finish()
        output.toByteArray()
    }

    private fun read(file: ByteArray): Map<String, ByteArray> = runBlocking {
        buildMap { ExportFile.read(file.inputStream()) { name, content -> put(name, content.readBytes()) } }
    }

    private fun problem(action: () -> Unit) = assertThrows(FileProblemException::class.java) { action() }.problem

    @Test fun `what's written is read again`() {
        val read = read(whole)
        assertEquals(names, read.keys.toList())
        assertArrayEquals(json, read[names[0]])
        assertArrayEquals(upload, read[names[1]])
    }

    @Test fun `a file that was cut off is damaged`() {
        // In the upload, and right before the checksums and in them, where all the content is still there.
        val sums = String(whole, Charsets.ISO_8859_1).lastIndexOf("PK\u0003\u0004")
        for (size in listOf(whole.size / 2, sums, sums + 40)) assertEquals("$size", FileProblem.DAMAGED, problem { read(whole.copyOf(size)) })
    }

    @Test fun `a changed byte is damage`() {
        val changed = whole.copyOf().also { it[whole.size / 2] = (it[whole.size / 2] + 1).toByte() }
        assertEquals(FileProblem.DAMAGED, problem { read(changed) })
    }

    @Test fun `a newer format is told from damage`() {
        assertEquals(FileProblem.NEWER, problem { ExportedData.decode("""{"format": 2, "accounts": "changed"}""") })
        assertEquals(FileProblem.DAMAGED, problem { ExportedData.decode("""{"format": 1, "accounts": "changed"}""") })
        assertEquals(FileProblem.NEWER, problem { PasswordFile.open("ZULIX-EXPORT\u0002".byteInputStream()) })
    }

    @Test fun `preferences stay the same`() {
        val account = TwoAccounts.acme.key.name
        val inbox = preferencesOf(stringSetPreferencesKey("folded $account") to setOf("a", "b"), stringPreferencesKey("filter $account") to "x")
        assertEquals(inbox, inbox.export().fitting(ChoiceFile.INBOX.fileName))
        val filters = preferencesOf(booleanPreferencesKey("channels_unread $account") to true, intPreferencesKey("channels_folder $account") to 3)
        assertEquals(filters, filters.export().fitting(ChoiceFile.TAB_FILTERS.fileName))
        val debug = preferencesOf(floatPreferencesKey(DebugOptions.SPEED_NAME) to 0.5f)
        assertEquals(debug, debug.export().fitting(DebugOptions.FILE))
    }

    @Test fun `a preference with a value of the wrong type is left out`() {
        val account = TwoAccounts.acme.key.name
        assertLeftOut(ChoiceFile.INBOX.fileName, "folded $account", """{"text": "x"}""")
        assertLeftOut(ChoiceFile.INBOX_INDENT.fileName, "is_on", """{"int": 1}""")
        assertLeftOut(EmojiPickStore.FILE, account, """{"boolean": true}""")
        assertLeftOut(DebugOptions.FILE, DebugOptions.SPEED_NAME, """{"boolean": true}""")
        // The right one doesn't help if there's another.
        assertLeftOut(ChoiceFile.INBOX.fileName, "folded $account", """{"boolean": true, "texts": []}""")
        assertLeftOut(ChoiceFile.INBOX.fileName, "folded $account", "{}")
    }

    private fun Map<String, ExportedValue>.fitting(file: String) = filter { (name, value) -> value.fits(file, name) }.toPreferences()

    private fun assertLeftOut(file: String, name: String, value: String) = assertFalse("$name $value", Json.decodeFromString(ExportedValue.serializer(), value).fits(file, name))
}
