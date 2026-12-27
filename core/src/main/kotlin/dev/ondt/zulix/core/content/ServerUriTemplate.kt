package dev.ondt.zulix.core.content

/**
 * RFC 6570 expansion as the server does it for linkifiers, with the Python package uri-template 1.3.0. [expandUriTemplate] is the
 * web app's, and they differ in details:
 * - What's outside of expressions is encoded too, except for reserved characters and what is encoded already.
 * - "{name}" also keeps "~" but not "*", and "{+name}" keeps what is encoded already.
 * - "{name:3}" counts code points.
 * - Extensions of that package: "{name=default}", "{name/key}", "{name[]}", "{,name}", and a sign at the end, as in "{name/}",
 *   which stands behind the value in place of the one in front.
 * A value that is null is left out, unlike an empty one. An invalid template gives null, as the server doesn't accept one.
 */
internal fun expandServerTemplate(template: String, values: Map<String, String?>): String? = buildString {
    var from = 0
    while (from < template.length) {
        val open = template.indexOf('{', from).let { if (it < 0) template.length else it }
        append(encoded(template.substring(from, open), keepsReserved = true))
        if (open == template.length) break
        val close = template.indexOf('}', open)
        if (close < 0) return null
        append(expanded(template.substring(open + 1, close), values) ?: return null)
        from = close + 1
    }
}

private fun expanded(expression: String, values: Map<String, String?>): String? {
    val operator = OPERATORS.firstOrNull { expression.startsWith(it) }.orEmpty()
    var names = expression.substring(operator.length)
    val last = names.takeLast(1).takeIf { it.isNotEmpty() && it in ",./;&" }.orEmpty()
    names = names.dropLast(last.length)
    val isNamed = operator == ";" || operator == "?" || operator == "&"
    val parts = names.split(',').mapNotNull { spec ->
        val variable = VARIABLE.matchEntire(spec) ?: return null
        val (first, second, length, modifier) = variable.destructured
        val key = second.ifEmpty { first }
        val value = (if (key in values) values[key] else variable.groups[5]?.value) ?: return@mapNotNull null
        val text =
            encoded(
                if (length.isEmpty()) value else value.takeCodePoints(length.toInt()),
                keepsReserved = '+' in operator || operator == "#",
            )
        when {
            !isNamed -> text
            operator == ";" && text.isEmpty() && modifier.isEmpty() -> first
            else -> encoded(first, keepsReserved = true) + "=" + text
        }
    }
    if (parts.isEmpty()) return ""
    val prefix = when {
        last.isNotEmpty() || operator == "+" -> ""
        operator == ",+" -> ","
        else -> operator
    }
    val separator = when (operator) {
        ".", "/", ";" -> operator
        "?", "&" -> "&"
        else -> ","
    }
    return prefix + parts.joinToString(separator) + last
}

private fun String.takeCodePoints(count: Int) = if (codePointCount(0, length) <= count) this else substring(0, offsetByCodePoints(0, count))

/** ",+" before ",". */
private val OPERATORS = listOf("+", "#", ".", "/", ";", "?", "&", ",+", ",")

private const val NAME = "(?:[a-zA-Z0-9_.]|%[0-9a-fA-F]{2})"
private val VARIABLE = Regex("($NAME+)(?:/($NAME+))?(?::([0-9]{1,3})|(\\*|\\[]))?(?:=(.*))?", RegexOption.DOT_MATCHES_ALL)

private const val UNRESERVED = "-._~"
private const val RESERVED = ":/?#[]@!$&'()*+,;="

/** [keepsReserved] also keeps "%" where it already encodes something. */
private fun encoded(text: String, keepsReserved: Boolean): String = buildString {
    val bytes = text.toByteArray()
    for ((i, byte) in bytes.withIndex()) {
        val char = (byte.toInt() and 0xFF).toChar()
        val isKept = char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in UNRESERVED ||
            (keepsReserved && (char in RESERVED || (char == '%' && bytes.isHexAt(i + 1) && bytes.isHexAt(i + 2))))
        if (isKept) append(char) else append('%').append(HEX[char.code shr 4]).append(HEX[char.code and 0xF])
    }
}

private fun ByteArray.isHexAt(index: Int) = getOrNull(index)?.toInt()?.toChar()?.let { it in HEX || it in 'a'..'f' } == true

private const val HEX = "0123456789ABCDEF"
