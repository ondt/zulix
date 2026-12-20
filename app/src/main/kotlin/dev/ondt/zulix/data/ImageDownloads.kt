package dev.ondt.zulix.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException

/**
 * Saves images from messages to the phone's Pictures/Zulix, where the gallery apps find them.
 * MediaStore needs no storage permission for an app's own files from Android 10 on; older phones
 * would need one, so they don't get the choice ([canSave]). The image is read through
 * [MediaClient], which sends the login to your own server only.
 */
object ImageDownloads {
    val canSave get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Saves the image at [url] (absolute), named after [title] or its address. True when it's saved. */
    suspend fun save(context: Context, url: String, title: String): Boolean {
        if (!canSave) return false
        return withContext(Dispatchers.IO) {
            try {
                save(context.applicationContext, MediaClient.get(context).client, url, title)
                true
            } catch (e: IOException) {
                // Not the message: it can carry the address, and that a token.
                Log.i(TAG, "Couldn't save an image: ${e.javaClass.simpleName}")
                false
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun save(context: Context, client: okhttp3.OkHttpClient, url: String, title: String) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            // Some storage serves uploads as plain bytes; their names still say what they are.
            val type = body.contentType()?.let { "${it.type}/${it.subtype}" }?.takeIf { it.startsWith("image/") }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(url).lowercase())
                    ?.takeIf { it.startsWith("image/") }
                ?: throw IOException("Not an image")
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName(url, title, type))
                put(MediaStore.Images.Media.MIME_TYPE, type)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Zulix")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val item: Uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IOException("No place to save")
            try {
                resolver.openOutputStream(item)?.use { out -> body.byteStream().use { it.copyTo(out) } }
                    ?: throw IOException("Can't write")
                resolver.update(item, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(item, null, null)
                throw e as? IOException ?: IOException(e.javaClass.simpleName)
            }
        }
    }

    /** The upload's own name, as the web app's Download keeps it, with an extension for [type]. */
    private fun fileName(url: String, title: String, type: String): String {
        val fromUrl = Uri.parse(url).lastPathSegment?.takeIf { '.' in it }
        val name = (fromUrl ?: title.ifBlank { "image" }).replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: return name
        return if (name.substringAfterLast('.', "").isNotEmpty()) name else "$name.$extension"
    }

    private const val TAG = "ImageDownloads"
}
