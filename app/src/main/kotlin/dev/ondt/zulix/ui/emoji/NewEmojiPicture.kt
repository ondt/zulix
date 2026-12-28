package dev.ondt.zulix.ui.emoji

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.Picture
import dev.ondt.zulix.core.image.ImageFrames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** An image chosen for a new emoji, which goes to the server as it is. */
class NewEmojiPicture(val picture: Picture) {
    val isAnimated = ImageFrames.isAnimated(picture.bytes)
}

enum class PictureProblem { TOO_BIG, TYPE, UNREADABLE }

class PictureProblemException(val problem: PictureProblem) : IOException()

/** The most that the web app and the server take (upload_widget.ts, MAX_EMOJI_FILE_SIZE_MIB, which the server doesn't tell). */
internal const val MAX_EMOJI_MB = 5
private const val MAX_BYTES = MAX_EMOJI_MB * 1024 * 1024

/** What the server takes for an emoji: the images that it can shrink and that every browser shows (realm_emoji.py). */
internal val EMOJI_TYPES =
    mapOf("image/png" to "PNG", "image/gif" to "GIF", "image/jpeg" to "JPEG", "image/webp" to "WebP", "image/avif" to "AVIF")

/** Reads the image at [uri], or throws a [PictureProblemException] if it can't become an emoji. */
internal suspend fun readEmojiPicture(context: Context, uri: Uri): NewEmojiPicture = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val bytes = try {
        (resolver.openInputStream(uri) ?: throw PictureProblemException(PictureProblem.UNREADABLE)).use(::readLimited)
    } catch (e: PictureProblemException) {
        throw e
    } catch (_: IOException) {
        throw PictureProblemException(PictureProblem.UNREADABLE)
    } catch (_: RuntimeException) {
        // Whatever the other app's provider throws.
        throw PictureProblemException(PictureProblem.UNREADABLE)
    }
    // What the file is, whatever it's called.
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val type = options.outMimeType ?: throw PictureProblemException(PictureProblem.UNREADABLE)
    if (type !in EMOJI_TYPES) throw PictureProblemException(PictureProblem.TYPE)
    if (!isWhole(bytes, options)) throw PictureProblemException(PictureProblem.UNREADABLE)
    NewEmojiPicture(Picture(bytes, type))
}

private fun readLimited(input: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return out.toByteArray()
        out.write(buffer, 0, read)
        if (out.size() > MAX_BYTES) throw PictureProblemException(PictureProblem.TOO_BIG)
    }
}

/** Whether all of the (first) picture can be decoded. Before Android 9, one that's cut short counts too. */
private fun isWhole(bytes: ByteArray, bounds: BitmapFactory.Options): Boolean {
    val sample = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / CHECKED_SIDE).takeHighestOneBit()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) != null
    }
    return try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sample)
        }
        true
    } catch (_: IOException) {
        false
    }
}

/** In pixels. Enough to find out, at little memory. */
private const val CHECKED_SIDE = 128

/** Opens the phone's file picker for an image that can become an emoji. */
@Composable
internal fun rememberEmojiFilePicker(onPick: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val files = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? -> uri?.let(onPick) }
    return {
        try {
            files.launch(EMOJI_TYPES.keys.toTypedArray())
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.file_no_app, Toast.LENGTH_SHORT).show()
        }
    }
}
