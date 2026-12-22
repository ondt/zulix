package dev.ondt.zulix.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.SavedParts
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What each account looked like last time, for the next start to open from: a few files per
 * account in the app's cache folder, like the messages ([MessageDatabases]), which they're of no
 * use without. Backups leave them out, and "Clear cache" takes both. Then the next start asks the
 * server first, as after a login. No login or key goes in there.
 */
@Singleton
class SavedAccounts @Inject constructor(@ApplicationContext private val context: Context) {
    val folder get() = File(context.cacheDir, "accounts")

    fun open(account: Account): SavedParts = Files(folder, account.fileKey())

    /** Deletes what's saved of every account but [keep], for example after logging out. */
    fun deleteAllExcept(keep: Account?) {
        val kept = keep?.fileKey()
        for (file in folder.listFiles().orEmpty()) if (file.name.substringBefore('.') != kept) file.delete()
    }

    /** Deletes what [account] looked like, but not what it hasn't told the server yet. */
    fun deleteState(account: Account) = open(account).write(SavedParts.Part.STATE, null)

    private class Files(private val folder: File, private val key: String) : SavedParts {
        private fun file(part: SavedParts.Part) = File(
            folder,
            when (part) {
                SavedParts.Part.STATE -> "$key.state"
                SavedParts.Part.PENDING_READS -> "$key.reads"
            },
        )

        override fun read(part: SavedParts.Part): ByteArray? = try {
            file(part).readBytes()
        } catch (_: FileNotFoundException) {
            null
        }

        override fun write(part: SavedParts.Part, bytes: ByteArray?) {
            val file = file(part)
            if (bytes == null) {
                file.delete()
                return
            }
            folder.mkdirs() // "Clear cache" takes the folder too
            val temporary = File(file.path + ".new")
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(file)) {
                temporary.delete()
                throw IOException("Couldn't replace ${file.name}")
            }
        }
    }
}
