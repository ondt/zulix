package dev.ondt.zulix.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import dev.ondt.zulix.BuildConfig
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.days

/** The server refused to give a file, with status [code]. */
class FileRefusedException(val code: Int) : IOException("HTTP $code")

/**
 * Files from messages, for keeping on the phone and for other apps. They're read through [MediaClient], which sends the login to
 * your own server only. Each function ends with an IOException if it fails, and leaves nothing half done, also when it's cancelled.
 */
object FileDownloads {
    /** How much of a file has arrived, of [total] if the server says how much there is. */
    data class Progress(val received: Long, val total: Long?)

    /** A copy of a file that other apps may read, at [uri]. */
    class Shared(val uri: Uri, val type: String)

    /**
     * Whether files can be saved. MediaStore needs no storage permission for an app's own files from Android 10 on; older phones
     * would need one, so they don't get the choice.
     */
    val canSave get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /**
     * Saves the file at [url] (absolute) where the phone's other apps find it, and returns the folder: images in Pictures, videos
     * in Movies, the rest in Download, each in a folder of Zulix. It's named after its address, or without a name there, [title].
     */
    suspend fun save(context: Context, url: String, title: String, onProgress: (Progress) -> Unit = {}): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("Needs a permission")
        return download(context, url) { response ->
            val type = typeOf(response, url)
            val (collection, folder) = place(type)
            saveFile(context, collection, "$folder/Zulix", fileName(url, title, type), type) { out ->
                response.body.byteStream().use { copy(it, out, response, onProgress) }
            }
            "$folder/Zulix"
        }
    }

    /** Puts the file at [url] into the cache for another app, for a day. */
    suspend fun share(context: Context, url: String, title: String, onProgress: (Progress) -> Unit = {}): Shared =
        download(context, url) { response ->
            val type = typeOf(response, url)
            shareFile(context, fileName(url, title, type), type) { out ->
                response.body.byteStream().use { copy(it, out, response, onProgress) }
            }
        }

    /** The same as the other two, for a file called [name] that Zulix makes itself. Its type keeps MediaStore from changing the name. */
    suspend fun saveText(context: Context, name: String, text: String): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("Needs a permission")
        val (collection, folder) = place(ANY_TYPE)
        saveFile(context, collection, "$folder/Zulix", name, ANY_TYPE) { it.write(text.toByteArray()) }
        "$folder/Zulix"
    }

    suspend fun shareText(context: Context, name: String, text: String): Shared =
        withContext(Dispatchers.IO) { shareFile(context, name, ANY_TYPE) { it.write(text.toByteArray()) } }

    private suspend fun shareFile(context: Context, name: String, type: String, write: suspend (OutputStream) -> Unit): Shared {
        val folder = folder(context)
        deleteOld(folder)
        // One of its own for each, as names repeat.
        val own = File(folder, UUID.randomUUID().toString())
        val file = File(own, name)
        try {
            if (!own.mkdirs()) throw IOException("No place for it")
            file.outputStream().use { write(it) }
            return Shared(FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".files", file), type)
        } catch (e: Throwable) {
            own.deleteRecursively()
            throw e
        }
    }

    /** Deletes the copies made for other apps, all of them or only [deleteOld] ones. */
    suspend fun deleteShared(context: Context, onlyOld: Boolean) = withContext(Dispatchers.IO) {
        if (onlyOld) deleteOld(folder(context)) else folder(context).deleteRecursively()
    }

    /** By then the other app has read it. */
    private fun deleteOld(folder: File) {
        val oldest = System.currentTimeMillis() - 1.days.inWholeMilliseconds
        folder.listFiles().orEmpty().filter { it.lastModified() < oldest }.forEach { it.deleteRecursively() }
    }

    /** FileProvider gives other apps access to files in it (file_paths.xml). */
    fun folder(context: Context) = File(context.cacheDir, "shared")

    private suspend fun <T> download(context: Context, url: String, use: suspend (Response) -> T): T = coroutineScope {
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            throw IOException("Not a web address", e)
        }
        val call = MediaClient.get(context).client.newCall(request)
        // Reading blocks, and only this ends it at once.
        val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        val result = withContext(Dispatchers.IO) {
            call.execute().use { response ->
                if (!response.isSuccessful) throw FileRefusedException(response.code)
                use(response)
            }
        }
        canceller.cancel()
        result
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun saveFile(
        context: Context,
        collection: Uri,
        folder: String,
        name: String,
        type: String,
        write: suspend (OutputStream) -> Unit,
    ) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val item = resolver.insert(collection, values) ?: throw IOException("No place to save")
        try {
            resolver.openOutputStream(item)?.use { write(it) } ?: throw IOException("Can't write")
            resolver.update(item, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(item, null, null)
            throw e
        }
    }

    private suspend fun copy(from: InputStream, to: OutputStream, response: Response, onProgress: (Progress) -> Unit) {
        val total = response.body.contentLength().takeIf { it >= 0 }
        val buffer = ByteArray(BUFFER)
        var received = 0L
        var reported = 0L
        onProgress(Progress(0, total))
        while (true) {
            coroutineContext.ensureActive()
            val read = from.read(buffer)
            if (read < 0) break
            to.write(buffer, 0, read)
            received += read
            if (received - reported >= REPORT_STEP) {
                reported = received
                onProgress(Progress(received, total))
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun place(type: String): Pair<Uri, String> {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        return when {
            type.startsWith("image/") -> MediaStore.Images.Media.getContentUri(volume) to Environment.DIRECTORY_PICTURES
            type.startsWith("video/") -> MediaStore.Video.Media.getContentUri(volume) to Environment.DIRECTORY_MOVIES
            else -> MediaStore.Downloads.getContentUri(volume) to Environment.DIRECTORY_DOWNLOADS
        }
    }

    /**
     * What the server says for images and videos. Otherwise what the name says, as some storage serves uploads as plain bytes, and
     * MediaStore adds an extension to a name that doesn't fit the type.
     */
    private fun typeOf(response: Response, url: String): String {
        val said = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
        if (said != null && (said.startsWith("image/") || said.startsWith("video/"))) return said
        val extension = nameIn(url)?.substringAfterLast('.')?.lowercase() ?: return said ?: ANY_TYPE
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: ANY_TYPE
    }

    /** The file's name in its address, if it has one. */
    fun nameIn(url: String): String? = Uri.parse(url).lastPathSegment?.takeIf { '.' in it.trim('.') }

    /** The upload's own name, as the web app's Download keeps it, with an extension for [type]. */
    private fun fileName(url: String, title: String, type: String): String {
        val name =
            (nameIn(url) ?: title.ifBlank { "file" }).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimStart('.').takeLast(LONGEST_NAME)
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: return name
        return if (name.substringAfterLast('.', "").isNotEmpty()) name else "$name.$extension"
    }

    private const val ANY_TYPE = "application/octet-stream"
    private const val BUFFER = 64 * 1024
    private const val REPORT_STEP = 256 * 1024

    /** File systems take 255 bytes, and a character may have up to 4. */
    private const val LONGEST_NAME = 60
}
