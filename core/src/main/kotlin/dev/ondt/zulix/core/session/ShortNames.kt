package dev.ondt.zulix.core.session

import java.text.BreakIterator

/**
 * The names of a group's people where there's little room: "Alice N." for Alice Novak. Whoever isn't surely a person
 * ([Named.isPerson]) or has a name of another kind ([shortName]) keeps the full one, and so do those who would
 * look the same.
 */
fun shortNames(people: List<Named>): List<String> {
    val short = people.map { if (it.isPerson) shortName(it.name) ?: it.name else it.name }
    val uses = short.groupingBy { it.lowercase() }.eachCount()
    return short.mapIndexed { i, name -> if (uses.getValue(name.lowercase()) == 1) name else people[i].name }
}

class Named(val name: String, val isPerson: Boolean)

/**
 * The first name and the first letter of the last, or null if [name] isn't plainly those two. In longer names nothing
 * says where the last name starts ("Anna van der Berg", "José García López", "Mary Ann Smith"), and a period, comma,
 * bracket, digit or emoji means that something else is in there. Nor does anything tell that a family name comes first,
 * so then it's the one that stays whole: "Kim M." for Kim Minjun.
 */
private fun shortName(name: String): String? {
    val words = name.trim().split(WHITESPACE)
    if (words.size != 2 || !words.all { it.isNameWord() }) return null
    if (words.any { it.lowercase() in NOT_NAMES }) return null
    val (first, last) = words
    // A letter as people see it can be several characters, such as one with an accent of its own.
    val end = BreakIterator.getCharacterInstance().run {
        setText(last)
        next()
    }
    val short = "$first ${last.substring(0, end)}."
    return short.takeIf { it.length < name.trim().length }
}

/**
 * Letters that start with a capital, as only some scripts have, and end with a small one, unlike "QA" and "PhD".
 * A hyphen or an apostrophe can be inside, and more capitals: "Smith-Jones", "O'Brien", "McDonald".
 */
private fun String.isNameWord(): Boolean {
    val isName = NAME_WORD.matches(this) && !startsWithTwoCapitals()
    return isName && count(Char::isLetter) > 1
}

/** As degrees do: "MSc", "BSc", "JUDr". */
private fun String.startsWithTwoCapitals() = TWO_CAPITALS.containsMatchIn(this)

private val WHITESPACE = Regex("\\s+")
private val NAME_WORD = Regex("""[\p{Lu}\p{Lt}]\p{M}*(?:['’-]?\p{L}\p{M}*)*(?<=\p{Ll}\p{M}{0,4})""")
private val TWO_CAPITALS = Regex("""^\p{Lu}\p{M}*\p{Lu}""")

/** Titles written without a period, and what accounts that aren't a person's are often called. */
private val NOT_NAMES = setOf(
    "dr", "mr", "mrs", "ms", "miss", "mx", "prof", "professor", "doctor", "sir", "dame", "lord", "lady", "rev",
    "father", "sister", "brother",
    "ing", "mgr", "bc", "doc", "dipl", "mag", "phd", "phdr", "msc", "bsc", "mba", "esq", "jr", "sr", "junior", "senior",
    "herr", "frau", "pan", "paní", "madame", "monsieur", "señor", "señora", "don", "doña",
    "bot", "team", "support", "admin", "administrator", "office", "desk", "helpdesk", "service", "services", "system", "test", "tester",
    "user", "guest", "account", "info", "sales", "marketing", "engineering", "alerts", "notifications", "monitor", "monitoring",
    "deploy", "build", "builds", "release", "releases", "group", "channel", "the",
)
