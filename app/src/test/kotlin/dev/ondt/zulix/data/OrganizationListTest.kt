package dev.ondt.zulix.data

import dev.ondt.zulix.ui.organizations.OrganizationsUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganizationListTest {
    private val acme = Account("https://acme.example.com", "alex@example.com", "a", 5, "Acme", openedAt = 3)
    private val greenhouse = Account("https://greenhouse.example.com", "alex@example.com", "g", 5, "Greenhouse", openedAt = 1)
    private val club = Account("https://club.example.com", "alex@example.com", "c", 5, "Club", openedAt = 2)

    @Test fun `an organization goes by its name, or its address if that's shared or unknown`() {
        val twin = club.copy(realmName = "Acme")
        val unnamed = greenhouse.copy(realmName = "")
        val list = OrganizationList(listOf(acme, twin, unnamed), acme.key)
        assertEquals(listOf("acme.example.com", "club.example.com", "greenhouse.example.com"), list.all.map(list::nameOf))
        assertEquals("Acme", OrganizationList(listOf(acme, greenhouse), acme.key).nameOf(acme))
    }

    @Test fun `two logins in one organization are told apart by their emails`() {
        val onCall = acme.copy(userId = 6, email = "oncall@example.com")
        val list = OrganizationList(listOf(acme, onCall, club), acme.key)
        assertEquals(listOf("Acme (alex@example.com)", "Acme (oncall@example.com)", "Club"), list.all.map(list::nameOf))
    }

    @Test fun `screens name their own organization, also once another one is open`() {
        val list = OrganizationList(listOf(acme, greenhouse), open = greenhouse.key)
        val screens = OrganizationsUi(list, acme.key, openList = {}, open = {}, logOut = {})
        assertEquals(acme, screens.account)
        assertEquals("Acme", screens.name)
        assertNull(OrganizationsUi(OrganizationList(listOf(acme), acme.key), acme.key, {}, {}, {}).name)
    }

    @Test fun `only another organization has news to tell of`() {
        val news = greenhouse.copy(news = setOf(1))
        assertTrue(OrganizationList(listOf(acme, news), acme.key).hasNews)
        assertFalse(OrganizationList(listOf(acme, news), news.key).hasNews)
    }

    @Test fun `the way back leads to the last one opened that's still logged in`() {
        assertEquals(club, OrganizationList(listOf(acme, greenhouse, club), acme.key).previous)
        assertEquals(greenhouse, OrganizationList(listOf(acme, greenhouse, club.copy(hasEnded = true)), acme.key).previous)
        assertNull(OrganizationList(listOf(acme), acme.key).previous)
    }
}
