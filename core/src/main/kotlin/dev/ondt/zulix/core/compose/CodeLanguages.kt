package dev.ondt.zulix.core.compose

/** The names the server knows languages by, for the start of a code block. */
object CodeLanguages {
    private class Language(val name: String, val popularity: Int?, val id: Int)

    /** From tools/generate-code-languages.py. */
    private val all: List<Language> by lazy {
        val lines = checkNotNull(javaClass.getResourceAsStream("/code/languages.txt")).bufferedReader().readLines()
        lines.filterNot { it.startsWith("# ") }.flatMapIndexed { id, line ->
            line.split(' ').map { Language(it.substringBefore('='), it.substringAfter('=', "0").toInt(), id) }
        }
    }

    /** What people also call some, which the server doesn't know. */
    private val spoken = listOf(
        "none" to "text",
        "plain text" to "text",
        "plaintext" to "text",
        "txt" to "text",
        "assembly" to "asm",
        "c sharp" to "c#",
        "cmd" to "batch",
        "common lisp" to "common-lisp",
        "kt" to "kotlin",
        "objective c" to "objective-c",
        "visual basic" to "vb.net",
    )

    /**
     * The languages that fit [query], as the web app sorts them (typeahead_helper.ts sort_languages): the
     * organization's [default] first, then exact matches, those that start with it and the rest, more popular ones
     * first. Only one name of each. [custom] ones are from the organization's code playgrounds.
     */
    fun find(query: String, default: String = "", custom: Collection<String> = emptyList()): List<String> {
        val wanted = query.lowercase()
        val known = all.associateBy { it.name }
        val meant = if (wanted.length < 2) emptySet() else spoken.filter { it.first.startsWith(wanted) }.mapTo(HashSet()) { it.second }
        val names = (listOf(default).filter { it.isNotEmpty() } + custom).filter { it !in known }.distinct()
        val candidates = all + names.mapIndexed { index, name -> Language(name, popularity = null, id = -1 - index) }
        fun rank(language: Language) = when {
            language.name.lowercase() == wanted -> 0
            language.name in meant || language.name.startsWith(wanted, ignoreCase = true) -> 1
            Regex("[ _/-]" + Regex.escape(wanted)).containsMatchIn(language.name.lowercase()) -> 2
            else -> 3
        }
        return candidates.filter { wanted in it.name.lowercase() || it.name in meant }
            .sortedWith(
                compareBy<Language> { if (it.name == default && rank(it) < 3) -1 else rank(it) }
                    .thenByDescending { it.popularity ?: -1 }.thenBy { it.name },
            )
            .distinctBy { it.id }
            .map { it.name }
    }
}
