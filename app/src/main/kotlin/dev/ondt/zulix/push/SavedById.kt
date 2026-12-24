package dev.ondt.zulix.push

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Something small about every channel or person, by their ids, from the last session, so that a push
 * that starts the app without one has it too. Kept in the cache folder. The account's whole saved
 * state has all of it, but takes long to read, and an update of the app may not be able to.
 */
internal class SavedById<T>(context: Context, fileName: String, value: KSerializer<T>) {
    val file = File(context.cacheDir, fileName)

    private val serializer = MapSerializer(Int.serializer(), value)

    @Volatile private var saved: Map<Int, T>? = null

    /** Reads the file the first time, so call it off the main thread. */
    operator fun get(id: Int): T? = all()[id]

    /**
     * Saves each of [values] that differs from what's saved. [onChange] can be told of it first, and
     * whatever returns false there is only saved with a later change, or by the next start of the app.
     */
    suspend fun keep(values: Flow<Map<Int, T>>, onChange: suspend () -> Boolean = { true }) = values.distinctUntilChanged().collect { new ->
        withContext(Dispatchers.IO) {
            if (new == all()) return@withContext
            saved = new
            if (onChange()) write(new)
        }
    }

    fun clear() {
        saved = emptyMap()
        file.delete()
    }

    private fun all(): Map<Int, T> = saved ?: read().also { saved = it }

    private fun read(): Map<Int, T> = runCatching { Json.decodeFromString(serializer, file.readText()) }.getOrNull().orEmpty()

    private fun write(values: Map<Int, T>) {
        runCatching {
            val temporary = File(file.path + ".new")
            temporary.writeText(Json.encodeToString(serializer, values))
            if (!temporary.renameTo(file)) temporary.delete()
        }
    }
}
