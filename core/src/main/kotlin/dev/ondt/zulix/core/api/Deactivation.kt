package dev.ondt.zulix.core.api

import org.jsoup.Jsoup

/** An organization nobody can log in to any more. It may have [movedTo] another address, which others can log in to. */
data class Deactivation(val movedTo: String?)

/** Reads the server's page (deactivated.html), or null if it's another one. The only other links on it are to email addresses. */
internal fun deactivationOn(page: String): Deactivation? {
    val text = Jsoup.parse(page).selectFirst(".deactivated-realm-container") ?: return null
    return Deactivation(text.selectFirst("a[href^=https://]")?.attr("href"))
}
