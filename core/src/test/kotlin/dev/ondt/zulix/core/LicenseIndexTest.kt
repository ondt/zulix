package dev.ondt.zulix.core

import dev.ondt.zulix.core.licenses.LicensedComponent
import dev.ondt.zulix.core.licenses.parseLicenseIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicenseIndexTest {
    private val folder = File("../licenses")

    /** Made by the app's build from Google Play services' libraries, so not in the folder. */
    private val generated = setOf("google-play-services-notices.txt")

    /** Copied in by the app's build from the repository's root, so not in the folder either. */
    private val fromRoot = mapOf("Zulix-NOTICE.txt" to File("../NOTICE"))

    @Test fun readsNameLicenseFilesAndNote() = assertEquals(
        listOf(
            LicensedComponent("A", "MIT License", listOf("a.txt", "b.txt"), "Copyright A."),
            LicensedComponent("B", "ISC License", listOf("b.txt"), null),
        ),
        parseLicenseIndex("# comment\nA | MIT License | a.txt, b.txt | Copyright A.\n\nB | ISC License | b.txt\n"),
    )

    @Test fun aNotesBackslashNBreaksTheLine() = assertEquals(
        "One.\n\nTwo,\nthree.",
        parseLicenseIndex("A | MIT License | a.txt | One.\\n\\nTwo,\\nthree.\n").single().note,
    )

    /** No note is blank, nor has a blank paragraph, nor starts or ends a paragraph with a space. */
    @Test fun noNoteIsEmpty() {
        for (component in parseLicenseIndex(folder.resolve("index.txt").readText())) {
            val paragraphs = component.note?.split("\n\n") ?: continue
            assertTrue(component.name, paragraphs.all { it.isNotBlank() && it == it.trim() })
        }
    }

    @Test fun everyFileTheIndexNamesExists() {
        val missing = parseLicenseIndex(folder.resolve("index.txt").readText()).flatMap { it.files }
            .filter { it !in generated && !(fromRoot[it] ?: folder.resolve(it)).isFile }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun everyLicenseFileIsInTheIndex() {
        val named = parseLicenseIndex(folder.resolve("index.txt").readText()).flatMap { it.files }.toSet()
        val left = folder.list()!!.filter { it != "index.txt" && it !in named }
        assertTrue("Not in licenses/index.txt: $left", left.isEmpty())
    }
}
