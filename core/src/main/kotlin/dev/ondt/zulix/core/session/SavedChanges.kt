package dev.ondt.zulix.core.session

import dev.ondt.zulix.core.api.Event
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** One of the [WaitingChanges] as it's saved. */
internal class SavedChange(
    val key: ChangeKey,
    val wanted: JsonElement,
    /** What the server had, as far as the app knew. */
    val onServer: JsonElement,
    /** Where a message marked unread is, to count it there. */
    val place: Event.MessageDetail? = null,
)

/**
 * Keeps the [WaitingChanges] in [SavedParts.Part.CHANGES]. [set] takes the list as it is now, and
 * [write] writes it if it isn't written yet, so it may be called from several places at once.
 */
internal class SavedChanges(private val parts: SavedParts, private val onError: (Throwable) -> Unit) {
    @Volatile private var latest: List<SavedChange> = emptyList()

    /** The list the file has. Guarded by this. */
    private var written: List<SavedChange> = latest

    @Volatile private var isClosed = false

    /** Blocks. What can't be read is left out: another version may have written it. */
    fun read(): List<SavedChange> = try {
        parts.read(SavedParts.Part.CHANGES)?.let { decode(it.decodeToString()) }.orEmpty()
    } catch (e: Exception) {
        onError(e)
        emptyList()
    }

    fun set(changes: List<SavedChange>) {
        latest = changes
    }

    /** Blocks. After a failure, the next call tries again. */
    @Synchronized fun write() {
        val changes = latest
        if (isClosed || changes === written) return
        try {
            parts.write(SavedParts.Part.CHANGES, if (changes.isEmpty()) null else encode(changes).encodeToByteArray())
            written = changes
        } catch (e: Exception) {
            onError(e)
        }
    }

    /** From now on, nothing is written. */
    fun close() {
        isClosed = true
    }

    /** Flags of many messages are saved together, as thousands may wait after a long time offline. */
    @Serializable
    private class Flags(
        val flag: String,
        val wanted: JsonElement,
        val onServer: JsonElement,
        val messages: List<Long>,
        val places: Map<Long, Event.MessageDetail> = emptyMap(),
    )

    @Serializable
    private class Other(val key: ChangeKey, val wanted: JsonElement, val onServer: JsonElement)

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        fun encode(changes: List<SavedChange>): String {
            val flags =
                changes.filter { it.key is ChangeKey.Flag }.groupBy { Triple((it.key as ChangeKey.Flag).flag, it.wanted, it.onServer) }
                    .map { (same, those) ->
                        Flags(
                            same.first,
                            same.second,
                            same.third,
                            those.map { it.key.messageId!! },
                            those.mapNotNull { change -> change.place?.let { change.key.messageId!! to it } }.toMap(),
                        )
                    }
            val others = changes.filter { it.key !is ChangeKey.Flag }.map { Other(it.key, it.wanted, it.onServer) }
            return JsonObject(
                mapOf(
                    "flags" to json.encodeToJsonElement(kotlinx.serialization.serializer<List<Flags>>(), flags),
                    "others" to json.encodeToJsonElement(kotlinx.serialization.serializer<List<Other>>(), others),
                ),
            ).toString()
        }

        fun decode(text: String): List<SavedChange> {
            val saved = json.parseToJsonElement(text) as JsonObject
            fun entries(name: String) = (saved[name] as? JsonArray).orEmpty()
            val flags = entries("flags").mapNotNull { runCatching { json.decodeFromJsonElement<Flags>(it) }.getOrNull() }
                .flatMap { of -> of.messages.map { SavedChange(ChangeKey.Flag(it, of.flag), of.wanted, of.onServer, of.places[it]) } }
            val others = entries("others").mapNotNull { runCatching { json.decodeFromJsonElement<Other>(it) }.getOrNull() }
                .map { SavedChange(it.key, it.wanted, it.onServer) }
            return (flags + others).filter { it.key.canHave(it.wanted) && it.key.canHave(it.onServer) }
        }
    }
}
