package dev.ondt.zulix.ui.widget

import dev.ondt.zulix.core.api.ApiMutedUser
import dev.ondt.zulix.core.api.ApiUser
import dev.ondt.zulix.core.api.InitialSnapshot
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.session.RealmState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Voters' names as the web app's get_display_full_name gives them. */
class VoterNameTest {
    private val labels = VoterLabels("Muted user", "Muted user (guest)", "Unknown user", { "$it (guest)" })

    private fun realm(indicator: Boolean) = RealmState.from(
        InitialSnapshot(
            "q",
            0,
            userId = 1,
            guestIndicator = indicator,
            users = listOf(ApiUser(1, "Me"), ApiUser(2, "Gina", role = User.ROLE_GUEST), ApiUser(3, "Mo"), ApiUser(4, "Gus", role = User.ROLE_GUEST)),
            mutedUsers = listOf(ApiMutedUser(3), ApiMutedUser(4)),
        ),
    )

    @Test fun guestsAreMarkedWhereTheOrganizationSaysSo() {
        val marked = realm(indicator = true)
        assertEquals(
            listOf("Me", "Gina (guest)", "Muted user", "Muted user (guest)", "Unknown user"),
            listOf(1, 2, 3, 4, 99).map { voterName(it, marked, labels) },
        )
        val unmarked = realm(indicator = false)
        assertEquals(listOf("Me", "Gina", "Muted user", "Muted user"), listOf(1, 2, 3, 4).map { voterName(it, unmarked, labels) })
        assertEquals("Unknown user", voterName(1, null, labels))
    }
}
