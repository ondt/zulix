package dev.ondt.zulix.core.licenses

/**
 * One line of licenses/index.txt, which the app's "Open source licenses" screen lists: a part of the
 * app made by others, its license, the files in licenses/ that hold the texts, and a line to show
 * above them, if any.
 */
data class LicensedComponent(val name: String, val license: String, val files: List<String>, val note: String?)

/**
 * Reads licenses/index.txt: `name | license | files, separated by commas | note`, with # comments; in
 * the note, `\n` breaks the line, so `\n\n` starts a paragraph.
 */
fun parseLicenseIndex(text: String): List<LicensedComponent> = text.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .map { line ->
        val fields = line.split("|", limit = 4).map { it.trim() }
        require(fields.size >= 3 && fields.take(3).all { it.isNotEmpty() }) { "Bad line in the license index: $line" }
        LicensedComponent(
            fields[0],
            fields[1],
            fields[2].split(",").map { it.trim() },
            fields.getOrNull(3)?.takeIf { it.isNotEmpty() }?.replace("\\n", "\n"),
        )
    }
    .toList()
