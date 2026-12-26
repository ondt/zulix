package dev.ondt.zulix.ui

import dev.ondt.zulix.core.api.ApiUser
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.compose.findQuery
import dev.ondt.zulix.ui.compose.suggest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutocompleteTest {
    private val realm = RealmState.from(
        InitialSnapshot(
            "q",
            0,
            userId = 1,
            users = listOf(
                ApiUser(1, "Žofie Malá"),
                ApiUser(2, "Adam Zof"),
                ApiUser(3, "Sam"),
                ApiUser(4, "Sam"),
                ApiUser(5, "Zoe", isActive = false),
            ),
        ),
    )

    private fun insertions(text: String) = realm.suggest(findQuery(text, text.length)!!).map { it.insertion }

    @Test fun ignoresAccentsAndRanksFirstNamesFirst() = assertEquals(listOf("@**Žofie Malá** ", "@**Adam Zof** ", "@**Zoe** "), insertions("hi @zo"))

    @Test fun tellsNamesakesApart() = assertEquals(listOf("@**Sam|3** ", "@**Sam|4** "), insertions("@sam"))

    @Test fun onlyTriggersWhereANameCanStart() {
        assertNull(findQuery("me@example", 10))
        assertNull(findQuery("price @ 5", 9))
        assertNull(findQuery("@**Sam** hello", 14))
        assertEquals("Sam B", findQuery("(@Sam B", 7)?.text)
    }
}
