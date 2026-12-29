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

    /** What the server's topic_links finds with it in the name of a [topic]. */
    internal fun matchesIn(topic: String): List<TopicLinkMatch> = buildList {
        val pattern = compiled ?: return@buildList
        val template = urlTemplates.firstOrNull() ?: return@buildList
        val match = pattern.matcher(topic)
        var from = 0
        while (from < topic.length && match.find(from)) {
            val values = pattern.namedGroups().keys.associateWith { name -> match.group(name) }
            val url = expandServerTemplate(template, values) ?: return@buildList
            add(TopicLinkMatch(LinkedText(match.group(1), url), topic.codePointCount(0, match.start())))
            // What's behind one may also be what's in front of the next.
            from = maxOf(match.end(1), from + 1)
        }
    }

    /** Text in a message that becomes a link to [url]. */
    internal class Find(val start: Int, val end: Int, val url: String)

    /** The next it makes a link of in a [text], beginning at [from] or later. */
    internal fun findIn(text: String, from: Int): Find? {
        val pattern = compiled ?: return null
        val template = urlTemplates.firstOrNull() ?: return null
        val match = pattern.matcher(text)
        // What has to stand in front may be the character before.
        var next = maxOf(0, from - 1)
        while (next < text.length && match.find(next)) {
            if (match.start(1) >= from) {
                val values = pattern.namedGroups().keys.associateWith { name -> match.group(name) }
                return expandServerTemplate(template, values)?.let { Find(match.start(1), match.end(1), it) }
            }
            next = maxOf(match.start() + 1, next + 1)
        }
        return null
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

internal fun decoded(value: String) = runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrNull()
