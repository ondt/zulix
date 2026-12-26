package dev.ondt.zulix.core.content

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import kotlinx.serialization.Serializable
import java.net.URLDecoder

/**
 * What the organization makes a link in messages (realm_linkifiers): text that matches [pattern], a regular
 * expression as RE2 has them, goes to the first of [urlTemplates], RFC 6570 templates with the pattern's named groups
 * as variables. [reverseTemplate] is the text again, with "{name}" for each group, or null.
 */
@Serializable
data class Linkifier(val pattern: String, val urlTemplates: List<String>, val reverseTemplate: String? = null) {
    /** By RE2 too, which can't take forever as Java's own can. Null for the little that only the server's can read. */
    private val compiled: Pattern? by lazy {
        try {
            // Around it as the server has it (prepare_linkifier_pattern).
            Pattern.compile("(?:^|\\s|\\x{0085}|\\pZ|['\"(,:<])($pattern)(?:$|[^\\pL\\pN])")
        } catch (_: PatternSyntaxException) {
            null
        }
    }

    /** What it makes links of in the name of a [topic]. */
    internal fun linksIn(topic: String): List<TopicLink> = buildList {
        val pattern = compiled ?: return@buildList
        val template = urlTemplates.firstOrNull() ?: return@buildList
        var from = 0
        while (from < topic.length) {
            // Of the rest alone, as what's around one may also be around the next.
            val match = pattern.matcher(topic.substring(from))
            if (!match.find()) return@buildList
            val start = from + match.start(1)
            val end = from + match.end(1)
            val values = pattern.namedGroups().keys.mapNotNull { name -> match.group(name)?.let { name to it } }.toMap()
            if (end > start) add(TopicLink(start, end, expandUriTemplate(template, values)))
            from = maxOf(end, from + 1)
        }
    }

    private val templates by lazy { urlTemplates.map(::UriTemplate) }

    /** The text that becomes a link to [url], or null if none does (compose_ui.ts reverse_linkify_segment). */
    fun textFor(url: String): String? {
        val reverse = reverseTemplate ?: return null
        val pattern = compiled ?: return null
        for (template in templates) {
            val values = template.valuesIn(url) ?: continue
            val text = filled(reverse, values) ?: continue
            val match = pattern.matcher(text)
            if (!match.find()) continue
            // Only what leads back to the same place.
            val again = pattern.namedGroups().keys.mapNotNull { name -> match.group(name)?.let { name to it } }.toMap()
            if (expandUriTemplate(template.text, again) == url) return text
        }
        return null
    }
}

/** [text] with the addresses in it as what the organization's linkifiers make them of, or null if there are none. */
fun List<Linkifier>.withoutAddresses(text: String): String? {
    if (none { it.reverseTemplate != null } || "://" !in text) return null
    val changed = WORD.replace(text) { word ->
        val address = word.value
        if ("://" in address) firstNotNullOfOrNull { it.textFor(address) } ?: address else address
    }
    return changed.takeIf { it != text }
}

private val WORD = Regex("""\S+""")
private val VARIABLE = Regex("""\{\{|\}\}|\{([^{}]+)\}""")

/** [template] with [values] for its "{name}"s, and "{{" and "}}" for braces. Null where one has no value. */
private fun filled(template: String, values: Map<String, String>): String? {
    var isWhole = true
    val text = VARIABLE.replace(template) { match ->
        when (match.value) {
            "{{" -> "{"
            "}}" -> "}"
            else -> values[match.groupValues[1]] ?: "".also { isWhole = false }
        }
    }
    return text.takeIf { isWhole }
}

private val EXPRESSION = Regex("""\{([+#./;?&]?)([^{}]+)\}""")

/** An RFC 6570 template, to find its variables' values again in an address. Only one whose expressions have one variable each. */
private class UriTemplate(val text: String) {
    private val names = ArrayList<String>()

    /** With a group for each of [names], or null if the template isn't that simple. */
    private val pattern: Pattern? = run {
        val pattern = StringBuilder()
        var end = 0
        for (match in EXPRESSION.findAll(text)) {
            pattern.append(Pattern.quote(text.substring(end, match.range.first)))
            end = match.range.last + 1
            val operator = match.groupValues[1]
            val name = match.groupValues[2]
            if (name.any { it == ',' || it == ':' || it == '*' }) return@run null
            names += name
            pattern.append(
                when (operator) {
                    "" -> "([^/?#&]*)"
                    "+" -> "(.*)"
                    "?", "&", ";" -> Pattern.quote("$operator$name=") + "([^&#;]*)"
                    else -> Pattern.quote(operator) + "([^/?#]*)"
                },
            )
        }
        Pattern.compile(pattern.append(Pattern.quote(text.substring(end))).toString())
    }

    /** What the variables are in [url], or null if it isn't made from this. */
    fun valuesIn(url: String): Map<String, String>? {
        val match = pattern?.matcher(url)?.takeIf { it.matches() } ?: return null
        return names.withIndex().associate { (index, name) -> name to (decoded(match.group(index + 1)) ?: return null) }
    }
}

private fun decoded(value: String) = runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrNull()
