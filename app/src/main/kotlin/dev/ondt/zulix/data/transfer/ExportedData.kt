package dev.ondt.zulix.data.transfer

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountKey
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.EmojiPickStore
import dev.ondt.zulix.data.ExportedUpload
import dev.ondt.zulix.data.RecentSearches
import dev.ondt.zulix.data.StoredDrafts
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * What a person has only in Zulix on this phone, for an [ExportFile]. The files of drafts are beside it there.
 *
 * What isn't in it:
 * - saved messages, pictures and the state of each account, which the servers have
 * - push registrations, which hold only for this installation. The import registers again
 * - what's known of unread messages in accounts that aren't open, as it would be out of date
 * - the height of the keyboard, which is the phone's, and a simulated network
 * - crash reports and debug logs, which are about this installation
 * - what Android keeps, except for the app icon: home screen shortcuts, and the sounds and the like of notification channels
 *
 * Another version may have written it. What's unknown is ignored, and what's missing has its default. A change that isn't fit
 * for that needs another [ExportFile.FORMAT].
 */
@Serializable
internal class ExportedData(
    val format: Int = 0,
    /** In milliseconds since 1970. */
    val exportedAt: Long = 0,
    /** Without their push registrations. */
    val accounts: List<Account> = emptyList(),
    val openKey: AccountKey? = null,
    val drafts: StoredDrafts = StoredDrafts(),
    /** The files that drafts wait for. */
    val uploads: List<ExportedUpload> = emptyList(),
    /** Changes that a server may not have heard of yet, by [AccountKey.name]. */
    val changes: Map<String, String> = emptyMap(),
    /** By the name of their file and their own. */
    val preferences: Map<String, Map<String, ExportedValue>> = emptyMap(),
    /** The name of a [dev.ondt.zulix.data.LauncherIcon]. */
    val icon: String? = null,
) {
    companion object {
        /** An unknown name in an enum counts as missing too. */
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            prettyPrint = true
        }

        /** Far more than drafts and settings take, but no trouble for the phone's memory. */
        const val MOST_BYTES = 8 * 1024 * 1024

        /** Throws a [FileProblemException] if [text] isn't what this version can read. */
        fun decode(text: String): ExportedData = try {
            val format = json.decodeFromString(ExportedFormat.serializer(), text).format
            if (format > ExportFile.FORMAT) throw FileProblemException(FileProblem.NEWER)
            if (format < 1) throw FileProblemException(FileProblem.NOT_ZULIX)
            json.decodeFromString(serializer(), text)
        } catch (_: SerializationException) {
            throw FileProblemException(FileProblem.DAMAGED) // without the cause, which quotes the text
        }

        /** Every preferences file that's exported. Any other in an imported file is ignored. */
        val PREFERENCE_FILES = ChoiceFile.entries.map { it.fileName } + listOf(RecentSearches.FILE, EmojiPickStore.FILE, DebugOptions.FILE)
    }
}

/** All of [ExportedData] that every format has. */
@Serializable
internal class ExportedFormat(val format: Int = 0)

/** The value of a preference, in the one that fits its type. */
@Serializable
internal class ExportedValue(
    val boolean: Boolean? = null,
    val int: Int? = null,
    val long: Long? = null,
    val float: Float? = null,
    val double: Double? = null,
    val text: String? = null,
    val texts: Set<String>? = null,
    val bytes: ByteArray? = null,
)

internal fun Preferences.export(): Map<String, ExportedValue> = asMap().entries.associate { (key, value) ->
    @Suppress("UNCHECKED_CAST")
    key.name to when (value) {
        is Boolean -> ExportedValue(boolean = value)
        is Int -> ExportedValue(int = value)
        is Long -> ExportedValue(long = value)
        is Float -> ExportedValue(float = value)
        is Double -> ExportedValue(double = value)
        is String -> ExportedValue(text = value)
        is Set<*> -> ExportedValue(texts = value as Set<String>)
        is ByteArray -> ExportedValue(bytes = value)
        else -> error("A preference has a type that isn't exported")
    }
}

internal fun Map<String, ExportedValue>.toPreferences(): Preferences = mutablePreferencesOf().also { all ->
    for ((name, value) in this) {
        when {
            value.boolean != null -> all[booleanPreferencesKey(name)] = value.boolean
            value.int != null -> all[intPreferencesKey(name)] = value.int
            value.long != null -> all[longPreferencesKey(name)] = value.long
            value.float != null -> all[floatPreferencesKey(name)] = value.float
            value.double != null -> all[doublePreferencesKey(name)] = value.double
            value.text != null -> all[stringPreferencesKey(name)] = value.text
            value.texts != null -> all[stringSetPreferencesKey(name)] = value.texts
            value.bytes != null -> all[byteArrayPreferencesKey(name)] = value.bytes
        }
    }
}
