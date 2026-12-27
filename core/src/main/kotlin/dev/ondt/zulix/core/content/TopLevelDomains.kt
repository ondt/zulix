package dev.ondt.zulix.core.content

/** The ones the server knows. Read only once a name has something like "example.com". */
internal object TopLevelDomains {
    /** All in one text, with a space around each. */
    private val all: String by lazy {
        val lines = checkNotNull(javaClass.getResourceAsStream("/links/top-level-domains.txt")) { "No top-level domains" }
            .bufferedReader().use { it.readLines() }
        " ${lines.last()} "
    }

    /** They're all lower case, and the server compares them as they are. */
    fun has(name: String) = name.length > 1 && name[0] in 'a'..'z' && " $name " in all
}
