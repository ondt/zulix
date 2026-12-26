package dev.ondt.zulix.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Something the organization asks everyone to say about themselves (https://zulip.com/api/get-custom-profile-fields). */
@Serializable
data class ProfileField(
    val id: Int,
    val name: String,
    val type: Int,
    /** Whether a user card shows it. The full profile shows all of them. */
    val isOnCard: Boolean,
    /** What each value of a [DROPDOWN] means. */
    val choices: Map<String, String> = emptyMap(),
    /** Where an [EXTERNAL_ACCOUNT] is, with "%(username)s" for its name. Null for a kind that has no address. */
    val urlPattern: String? = null,
    /** Whether what someone wrote there finds them where people are suggested. */
    val findsPeople: Boolean = false,
    val isRequired: Boolean = false,
    /** Only administrators can fill in the others. */
    val isEditable: Boolean = true,
    /** What to write there, if the organization says. */
    val hint: String = "",
) {
    companion object {
        const val SHORT_TEXT = 1
        const val PARAGRAPH = 2
        const val DROPDOWN = 3
        const val DATE = 4
        const val URL = 5
        const val USER = 6
        const val EXTERNAL_ACCOUNT = 7
        const val PRONOUNS = 8
        const val USERNAME = "%(username)s"
    }
}

/** What someone filled in for a [ProfileField], as the server keeps it. */
@Serializable
data class ProfileValue(
    val value: String,
    /** The HTML of a text, which may have formatting and links. */
    val html: String? = null,
)

/** A filled in [ProfileField], ready to be shown. */
sealed interface ProfileEntry {
    val field: ProfileField

    data class Text(override val field: ProfileField, val text: String, val html: String?) : ProfileEntry

    /** Too long for a card. */
    data class LongText(override val field: ProfileField, val text: String) : ProfileEntry
    data class Link(override val field: ProfileField, val text: String, val url: String) : ProfileEntry
    data class Date(override val field: ProfileField, val date: LocalDate) : ProfileEntry
    data class People(override val field: ProfileField, val userIds: List<Int>) : ProfileEntry
}

/**
 * What a card or profile says about [user] of the organization's [fields], long texts last (user_profile.ts
 * get_custom_profile_field_data). A value that can't be read is left out.
 */
fun profileEntries(user: User, fields: List<ProfileField>): List<ProfileEntry> =
    fields.mapNotNull { field -> user.profile[field.id]?.let { entry(field, it) } }
        .sortedBy { it is ProfileEntry.LongText }

private fun entry(field: ProfileField, value: ProfileValue): ProfileEntry? {
    val text = value.value
    if (text.isBlank()) return null
    return when (field.type) {
        ProfileField.PARAGRAPH -> ProfileEntry.LongText(field, text)

        ProfileField.DROPDOWN -> field.choices[text]?.let { ProfileEntry.Text(field, it, html = null) }

        ProfileField.DATE -> try {
            ProfileEntry.Date(field, LocalDate.parse(text))
        } catch (_: DateTimeParseException) {
            null
        }

        ProfileField.URL -> ProfileEntry.Link(field, text, text)

        ProfileField.USER -> userIds(text).ifEmpty { null }?.let { ProfileEntry.People(field, it) }

        ProfileField.EXTERNAL_ACCOUNT -> if (field.urlPattern.isNullOrEmpty()) {
            ProfileEntry.Text(field, text, html = null)
        } else {
            ProfileEntry.Link(field, text, field.urlPattern.replace(ProfileField.USERNAME, text))
        }

        else -> ProfileEntry.Text(field, text, value.html)
    }
}

/** The people in the value of a [ProfileField.USER], which is a list of their IDs in JSON. */
fun userIds(json: String): List<Int> = try {
    Json.parseToJsonElement(json).jsonArray.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
} catch (_: IllegalArgumentException) {
    emptyList()
}

/**
 * Reads a field's own data, which the server sends as JSON in a string. [accountUrls] has the
 * addresses of the kinds of accounts the server knows, by their "subtype".
 */
internal fun profileField(
    id: Int,
    name: String,
    type: Int,
    isOnCard: Boolean,
    data: String,
    accountUrls: Map<String, String>,
): ProfileField {
    val values = try {
        Json.parseToJsonElement(data.ifEmpty { "{}" }) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }.orEmpty()
    return ProfileField(
        id,
        name,
        type,
        isOnCard,
        choices = if (type != ProfileField.DROPDOWN) {
            emptyMap()
        } else {
            values.entries.mapNotNull { (key, choice) -> (choice as? JsonObject)?.get("text").string?.let { key to it } }.toMap()
        },
        urlPattern = if (type == ProfileField.EXTERNAL_ACCOUNT) {
            values["url_pattern"].string ?: accountUrls[values["subtype"].string]
        } else {
            null
        },
    )
}

private val JsonElement?.string get() = (this as? JsonPrimitive)?.contentOrNull
