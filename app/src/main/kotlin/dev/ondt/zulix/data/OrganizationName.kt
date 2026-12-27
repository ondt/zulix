package dev.ondt.zulix.data

/**
 * What an organization at [realmUrl] is called, or null if its [name] says nothing that its address doesn't: servers take an
 * empty one, and some organizations are named after their address.
 */
fun organizationName(name: String, realmUrl: String): String? = name.takeIf { it.isVisible() && it.asAddress() != realmUrl.asAddress() }

/** To compare it with another one: without what's the same for every server. */
private fun String.asAddress() = trim().lowercase().substringAfter("://").trimEnd('/').removeSuffix(":443")

/** Some organizations have a name made only of spaces or characters that draw nothing. */
private fun String.isVisible() =
    any { !it.isWhitespace() && !it.isISOControl() && it.category != CharCategory.FORMAT && it !in BLANK_LETTERS }

/** Hangul fillers and the empty braille pattern count as letters and symbols, but look like nothing. */
private const val BLANK_LETTERS = "\u115F\u1160\u2800\u3164\uFFA0"
