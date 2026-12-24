package dev.ondt.zulix.core

import dev.ondt.zulix.core.session.Named
import dev.ondt.zulix.core.session.shortNames
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortNamesTest {
    private fun short(vararg names: String) = shortNames(names.map { Named(it, isPerson = true) })

    @Test fun shortensPlainNames() {
        val expected = mapOf(
            "Alice Novak" to "Alice N.",
            "Zoë Öman" to "Zoë Ö.",
            "Kim Minjun" to "Kim M.",
            "Jean-Marc Dubois" to "Jean-Marc D.",
            "Ada Smith-Jones" to "Ada S.",
            "Ada McDonald" to "Ada M.",
            "Sean O'Brien" to "Sean O.",
            "Sean O’Brien" to "Sean O.",
            "Ada  Winter" to "Ada W.",
            " Ada Winter " to "Ada W.",
            // Other scripts with capitals.
            "Анна Петрова" to "Анна П.",
            "Νίκος Παππάς" to "Νίκος Π.",
            // Accents that are characters of their own stay with their letters.
            "Zoe\u0301 E\u0301mile" to "Zoe\u0301 E\u0301.",
        )
        assertEquals(expected, expected.mapValues { (name, _) -> short(name).single() })
    }

    @Test fun keepsOtherNamesWhole() {
        val names = listOf(
            "",
            "Bob",
            // Nothing says where the last name starts.
            "Anna van der Berg", "José García López", "Mary Ann Smith", "Leo d'Orsay",
            // Titles and degrees.
            "Ing. Novak", "Dr Smith", "Novak PhD", "Novak MSc", "Petr Novak PhD",
            // Something else is in there.
            "Dave Kim (QA)", "Kim, Dave", "Dave Kim - QA", "Dave - QA", "Dave QA", "Dave Kim2", "Eve 🌸", "Eve Laine 🌸",
            // Not a person's.
            "Support Team", "Deploy Bot",
            // An initial already.
            "Alice N.", "Alice N", "J. Smith", "J Smith",
            // No capital only at the start, or none in the script.
            "dave kim", "DAVE KIM", "김민준", "山田 太郎", "محمد علي", "राम शर्मा",
            // It wouldn't be shorter.
            "Jan Li", "Li Wu",
        )
        assertEquals(names, names.map { short(it).single() })
    }

    @Test fun keepsBotsWhole() = assertEquals(listOf("Build Helper"), shortNames(listOf(Named("Build Helper", isPerson = false))))

    @Test fun keepsThoseWholeWhoWouldLookTheSame() = assertEquals(listOf("Alice Novak", "Alice Nelson", "Bob D."), short("Alice Novak", "Alice Nelson", "Bob Dvorak"))
}
