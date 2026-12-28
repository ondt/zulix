package dev.ondt.zulix.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.SavedParts
import java.io.File
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What each account looked like last time, for the next start to open from: a few files per
 * account in the app's cache folder, like the messages ([MessageDatabases]), which they're of no
 * use without. Backups leave them out, and "Clear cache" takes both. Then the next start asks the
 * server first, as after a login. No login or key goes in there.
 *
 * What the server hasn't heard of yet is no copy of anything, so it's in a folder that neither "Clear cache"
 * nor Android empties. Only logging out deletes it.
 */
@Singleton
class SavedAccounts @Inject constructor(@ApplicationContext private val context: Context) {
    val folder get() = folder(context)

    val unsentFolder get() = unsentFolder(context)

    fun open(account: Account): SavedParts = Files(folder, unsentFolder, account.key.id)

    /** Deletes what's saved of every account but those to [keep], for example after logging out. */
    fun deleteAllExcept(keep: List<Account>) {
        val kept = keep.map { it.key.id }
        for (file in listOf(folder, unsentFolder).flatMap { it.listFiles().orEmpty().asList() }) {
            if (file.name.substringBefore('.') !in kept) file.delete()
        }
    }

    /** Deletes everything of [account]. */
    fun delete(account: AccountKey) {
        for (file in listOf(folder, unsentFolder).flatMap { it.listFiles().orEmpty().asList() }) {
            if (file.name.substringBefore('.') == account.id) file.delete()
        }
    }

    /** What [account] hasn't told the server yet, as it's saved, or null if there's nothing. */
    internal fun changes(account: AccountKey): String? = try {
        File(unsentFolder, changesName(account)).readText()
    } catch (_: FileNotFoundException) {
        null
    }

    /** The organization's usage statistics, as they were last. */
    internal fun statistics(account: Account) = File(folder, "${account.key.id}.statistics")

    /** Deletes what [account] looked like, but not what it hasn't told the server yet. */
    fun deleteState(account: Account) = open(account).write(SavedParts.Part.STATE, null)

    private class Files(private val folder: File, private val unsentFolder: File, private val key: String) : SavedParts {
        private fun file(part: SavedParts.Part) = when (part) {
            SavedParts.Part.STATE -> File(folder, "$key.state")
            SavedParts.Part.EMOJI -> File(folder, "$key.emoji")
            SavedParts.Part.CHANGES -> File(unsentFolder, "$key.$CHANGES")
        }

        override fun read(part: SavedParts.Part): ByteArray? = try {
            file(part).readBytes()
        } catch (_: FileNotFoundException) {
            null
        }

        override fun write(part: SavedParts.Part, bytes: ByteArray?) {
            val file = file(part)
            if (bytes == null) file.delete() else file.replaceWith(bytes)
        }
    }

    companion object {
        /** Files in it start with the account's id and a dot, by which they're deleted with it. */
        fun folder(context: Context) = File(context.cacheDir, "accounts")

        internal fun unsentFolder(context: Context) = File(context.noBackupFilesDir, "unsent")
        internal fun changesName(account: AccountKey) = "${account.id}.$CHANGES"

        private const val CHANGES = "changes"
    }
}
