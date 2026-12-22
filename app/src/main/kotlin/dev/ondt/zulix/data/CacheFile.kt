package dev.ondt.zulix.data

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.Executors

/**
 * A few strings by key, in a file in the app's cache folder: for what describes other things
 * in the cache, so that "Clear cache" takes both together. A missing or unreadable file reads
 * as empty. Changes are written in the background, the last one winning, and atomically: a
 * new file renamed over the old one.
 */
class CacheFile(context: Context, name: String) {
    private val file = File(folder(context), "$name.json")
    private val values = LinkedHashMap<String, String>()
    private var isRead = false
    private var isWriting = false

    /** Everything in it. Reads the file the first time, so call it off the main thread. */
    @Synchronized fun all(): Map<String, String> {
        read()
        return values.toMap()
    }

    @Synchronized operator fun get(key: String): String? {
        read()
        return values[key]
    }

    /** Null removes it. */
    @Synchronized operator fun set(key: String, value: String?) {
        read()
        if (value == null) values.remove(key) else values[key] = value
        if (isWriting) return
        isWriting = true
        writer.execute(::write)
    }

    private fun read() {
        if (isRead) return
        isRead = true
        val text = runCatching { file.readText() }.getOrNull() ?: return
        runCatching {
            for ((key, value) in Json.parseToJsonElement(text) as JsonObject) value.jsonPrimitive.contentOrNull?.let { values[key] = it }
        }
    }

    private fun write() {
        val text = synchronized(this) {
            isWriting = false
            JsonObject(values.mapValues { JsonPrimitive(it.value) }).toString()
        }
        runCatching {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + ".new")
            temporary.writeText(text)
            if (!temporary.renameTo(file)) temporary.delete()
        }
    }

    companion object {
        /** Where they all are. */
        fun folder(context: Context) = File(context.cacheDir, "emoji-state")

        /** One thread for every file's writes, in order. */
        private val writer = Executors.newSingleThreadExecutor { Thread(it, "CacheFile").apply { isDaemon = true } }

        /** Deletes the preferences that versions before 0.13 kept this in, with the app's data. */
        fun deleteOldPreferences(context: Context) {
            val folder = File(context.dataDir, "shared_prefs")
            for (file in folder.listFiles().orEmpty()) {
                val name = file.name.removeSuffix(".xml")
                if (name == "emoji_preload" || name.startsWith("emoji_originals_")) context.deleteSharedPreferences(name)
            }
        }
    }
}
