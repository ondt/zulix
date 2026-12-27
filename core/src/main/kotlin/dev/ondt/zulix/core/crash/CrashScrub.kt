package dev.ondt.zulix.core.crash

/**
 * Takes out of crash reports what must never leave the phone: the login key and other keys and
 * tokens, passwords, email addresses, auth headers, the query strings of URLs, and the server's
 * replies and JSON that error messages sometimes quote, which can hold messages.
 *
 * [secrets] are exact strings to take out wherever they are, such as the account's API key and
 * email. Everything else is found by its shape, so it also catches keys Zulix doesn't know about.
 */
object CrashScrub {
    const val REMOVED = "[removed]"

    fun scrub(text: String, secrets: Collection<String> = emptyList()): String {
        var result = text
        // Longest first, so a secret inside another doesn't leave the rest of the longer one.
        for (secret in secrets.filter { it.length >= 4 }.sortedByDescending { it.length }) {
            result = result.replace(secret, REMOVED)
        }
        result = AUTH_HEADER.replace(result) { "${it.groupValues[1]}: $REMOVED" }
        result = AUTH_SCHEME.replace(result) { "${it.groupValues[1]} $REMOVED" }
        result = KEY_VALUE.replace(result) {
            val value = it.groupValues[3]
            // A quoted value goes whole, spaces and all, and keeps its quotes.
            val quote = value.first().takeIf { c -> c == '"' || c == '\'' }?.toString().orEmpty()
            "${it.groupValues[1]}${it.groupValues[2]}$quote$REMOVED$quote"
        }
        result = JSON_INPUT.replace(result) { "${it.groupValues[1]}$REMOVED" }
        result = RESPONSE_TEXT.replace(result) { "${it.groupValues[1]}$REMOVED" }
        result = URL_USER.replace(result) { "${it.groupValues[1]}$REMOVED@" }
        // A closing parenthesis right at the end is the text's, as in Ktor's "Client request(GET …)".
        result = URL_QUERY.replace(result) { "${it.groupValues[1]}?$REMOVED${if (it.value.endsWith(')')) ")" else ""}" }
        result = EMAIL.replace(result, "[email removed]")
        result = TOKEN.replace(result) { if (looksLikeToken(it.value)) REMOVED else it.value }
        return result
    }

    /**
     * A long run with letters and digits mixed in one stretch, as random keys and tokens have.
     * Words joined by dashes (thread names like DefaultDispatcher-worker-1), hex alone (build IDs,
     * hashes, addresses, UUIDs) and mangled C++ names, which native stack traces are full of, are kept.
     */
    internal fun looksLikeToken(run: String): Boolean {
        if (run.startsWith("_Z")) return false
        // Stands for the file in R8's stack traces, and says which mapping.txt belongs to them.
        if (R8_MAP_ID.matches(run)) return false
        if (run.all { it in HEX || it == '-' }) return false
        return run.split('-', '_', '+', '=').any { part ->
            part.length >= 8 && part.any { it.isDigit() } && part.any { it.isLetter() }
        }
    }

    private val R8_MAP_ID = Regex("r8-map-id-[0-9a-f]+")
    private const val HEX = "0123456789abcdefABCDEF"

    private val AUTH_HEADER = Regex("""(?i)\b(authorization|proxy-authorization|cookie|set-cookie)\s*[:=]\s*[^\r\n]*""")
    private val AUTH_SCHEME = Regex("""(?i)\b(basic|bearer)\s+[A-Za-z0-9._~+/=-]{6,}""")
    private val KEY_VALUE = Regex(
        """(?i)\b(api[_-]?key|password|passwd|secret|(?:access[_-]?|auth[_-]?|push[_-]?)?token|otp|key)(["']?\s*[:=]\s*)("[^"\r\n]*"?|'[^'\r\n]*'?|[^\s"',&;)}\]]+)""",
    )

    /** kotlinx.serialization's errors end with the JSON they were reading. */
    private val JSON_INPUT = Regex("""(JSON input:\s*)[^\r\n]*""")

    /** Ktor's errors for a reply it didn't expect quote its text. */
    private val RESPONSE_TEXT = Regex("""(Text:\s*")[^\r\n]*""")
    private val URL_USER = Regex("""(\b[A-Za-z][A-Za-z0-9+.-]*://)[^/\s@?#]+@""")
    private val URL_QUERY = Regex("""(\b[A-Za-z][A-Za-z0-9+.-]*://[^\s?#"'<>]*)[?#][^\s"'<>]*""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
    private val TOKEN = Regex("""[A-Za-z0-9_+=-]{20,}""")
}
