package dev.ondt.zulix.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The preferences in the file [name]. A damaged one starts over empty. Without that, it could never be read or written again. */
internal fun preferencesStore(context: Context, name: String): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
) { preferencesFile(context, name) }

internal fun preferencesFile(context: Context, name: String): File = context.preferencesDataStoreFile(name)

/** Makes [preferences] all that's in [file], which nothing has open. Its name has to end as that of [preferencesStore]'s files. */
internal suspend fun writePreferences(file: File, preferences: Preferences) {
    file.delete()
    val job = Job()
    try {
        PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }.updateData { preferences }
    } finally {
        withContext(NonCancellable) { job.cancelAndJoin() } // DataStore takes the file for open until then
    }
    // Without any, nothing is written. An empty file is read as none.
    if (!file.exists()) file.replaceWith(ByteArray(0))
}

/**
 * Makes [bytes] all that's in this file, or leaves it as it was and throws an [IOException]. They're on the disk before the
 * new file takes the old one's name. Otherwise a phone that loses power right after could be left with an empty file.
 */
internal fun File.replaceWith(bytes: ByteArray) {
    parentFile?.mkdirs() // "Clear cache" takes the cache's folders too
    val temporary = File("$path.new")
    try {
        FileOutputStream(temporary).use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!temporary.renameTo(this)) throw IOException("Couldn't replace $name")
    } catch (e: IOException) {
        temporary.delete()
        throw e
    }
}

internal fun File.replaceWith(text: String) = replaceWith(text.toByteArray())
