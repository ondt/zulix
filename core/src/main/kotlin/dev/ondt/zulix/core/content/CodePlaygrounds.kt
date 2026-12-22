package dev.ondt.zulix.core.content

import kotlinx.serialization.Serializable

/**
 * A code playground the organization set up (realm_playgrounds): code blocks in
 * [pygmentsLanguage] can be opened in it, at [urlTemplate], an RFC 6570 template whose only
 * variable is "code".
 */
@Serializable
data class CodePlayground(val id: Int, val name: String, val pygmentsLanguage: String, val urlTemplate: String) {
    /** Where to open [code] in it, as the web app expands the template (playground_links_popover.ts). */
    fun url(code: String): String = expandUriTemplate(urlTemplate, mapOf("code" to code))
}

/**
 * The organization's playgrounds by language, as the web app keeps them (realm_playground.ts):
 * a code block offers those whose language is exactly its data-code-language, in the order the
 * server lists them.
 */
class CodePlaygrounds(playgrounds: List<CodePlayground>) {
    private val byLanguage = playgrounds.groupBy { it.pygmentsLanguage }

    fun forLanguage(language: String?): List<CodePlayground> = language?.let { byLanguage[it] }.orEmpty()

    val isEmpty get() = byLanguage.isEmpty()

    companion object {
        val NONE = CodePlaygrounds(emptyList())
    }
}

/**
 * RFC 6570 expansion of string variables, as the web app's uri-template-lite 23.4 does it (its
 * expand), so a playground gets the same link from Zulix as from the web app:
 * - "{name}", "{.name}", "{/name}", "{;name}", "{?name}" and "{&name}" encode everything but
 *   letters, digits and - _ . ~ *, as JavaScript's encodeURIComponent then escaping ! ' ( ).
 * - "{+name}" and "{#name}" keep reserved characters, as encodeURI does, so a "%" is still encoded.
 * - "{name:3}" takes the first 3 UTF-16 units, before encoding; "{name*}" is the same as "{name}"
 *   for a string. A variable without a value is left out, with its prefix where none is left.
 * Anything else, including text that isn't a valid expression, stays as it is.
 */
fun expandUriTemplate(template: String, values: Map<String, String>): String = EXPRESSION.replace(template) { match ->
    val op = match.groupValues[1]
    val sep = when (op) {
        "", "+", "#" -> ","
        "?" -> "&"
        else -> op
    }
    val named = sep == ";" || sep == "&"
    val encode: (String) -> String = if (op.isNotEmpty() && sep == ",") ::encodeUri else ::encodeUriComponentStrict
    val parts = match.groupValues[2].split(",").filter { it.isNotEmpty() }.mapNotNull { spec ->
        val modifier = spec.split('*', ':')
        val name = modifier[0]
        val value = values[name] ?: return@mapNotNull null
        val prefix = modifier.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
        val encoded = encode(if (prefix != null) value.take(prefix) else value)
        if (named) name + (if (encoded.isNotEmpty() || sep == "&") "=$encoded" else encoded) else encoded
    }
    if (parts.isEmpty()) {
        ""
    } else {
        val out = parts.joinToString(sep)
        if (op != "+") op + out else out
    }
}

// uri-template-lite's expandRe.
private val EXPRESSION = Regex("""\{([#&+./;?]?)((?:[-\w%.]+(?:\*|:\d+)?(?:,|(?=\})))+)\}""")

private const val URI_KEPT = "-_.!~*'();/?:@&=+$,#"

/** encodeURIComponent, then ! ' ( ) escaped too (uri-template-lite's encodeNormal). */
private fun encodeUriComponentStrict(value: String) = percentEncode(value, "-_.~*")

private fun encodeUri(value: String) = percentEncode(value, URI_KEPT)

private fun percentEncode(value: String, kept: String): String = buildString {
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val char = (byte.toInt() and 0xFF).toChar()
        if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || (char.code < 0x80 && char in kept)) {
            append(char)
        } else {
            append('%').append(HEX[char.code shr 4]).append(HEX[char.code and 0xF])
        }
    }
}

private const val HEX = "0123456789ABCDEF"
