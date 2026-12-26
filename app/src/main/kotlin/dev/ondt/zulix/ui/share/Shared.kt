package dev.ondt.zulix.ui.share

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.ui.compose.EMOJI_CHARACTERS
import dev.ondt.zulix.ui.compose.FILE_CHARACTERS

/** What another app shares: [text], and [files] that Zulix may read only for a while. Any app can send anything here. */
class Shared(
    val text: String,
    val files: List<Uri>,
    /** What the files are, if the app says it for all of them. */
    val type: String?,
    /** How many files Zulix doesn't take. */
    val leftOut: Int,
    /** The address, if that's all of it. Browsers add the page's title to the [text]. */
    val address: String? = null,
) {
    val isEmpty get() = text.isEmpty() && files.isEmpty()

    /** Keeps the text and addresses out of logs. */
    override fun toString() = "Shared(${files.size} files)"

    companion object {
        /** Each is a line of a message, which has a limit too. */
        private const val MOST_FILES = 100

        private val ADDRESS = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

        fun isIn(intent: Intent) = intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE

        /** Asks Android about each file, so not on the main thread. */
        fun read(context: Context, intent: Intent): Shared = try {
            val sent = streams(intent).distinct()
            val files = sent.filter { isForeign(context, it) }.take(MOST_FILES)
            val address = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { sent.isEmpty() && ADDRESS.matches(it) }
            Shared(textOf(intent), files, intent.type?.takeUnless { '*' in it }, sent.size - files.size, address?.toString())
        } catch (_: RuntimeException) {
            // It has something in it that Android can't unpack.
            Shared("", emptyList(), null, 0)
        }

        private fun streams(intent: Intent): List<Uri> {
            val streams = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            } else {
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }
            val clip = intent.clipData
            if (streams.isNotEmpty() || clip == null) return streams
            return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        }

        /** Not a path, which could lead to Zulix's own files, nor from a provider of Zulix's, which it may always read. */
        private fun isForeign(context: Context, uri: Uri): Boolean {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
            // Before the @ can be an Android user's number.
            val authority = uri.authority?.substringAfterLast('@') ?: return false
            return context.packageManager.resolveContentProvider(authority, 0)?.packageName != context.packageName
        }

        private fun textOf(intent: Intent): String {
            val text = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.filterNotNull()?.joinToString("\n")
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            } else {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            }?.toString().orEmpty().trim()
            // Browsers give the page's title apart from its address.
            val title = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty().trim()
            val whole = if (title.isNotEmpty() && ADDRESS.matches(text)) "$title\n$text" else text
            // These mean files and emoji only in the message box.
            return FileUploads.withoutPending(whole.filter { it !in FILE_CHARACTERS && it !in EMOJI_CHARACTERS })
        }
    }
}
