package dev.ondt.zulix.data.transfer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.DraftStores
import dev.ondt.zulix.data.EmojiPickStore
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.data.LauncherIcons
import dev.ondt.zulix.data.RecentSearches
import dev.ondt.zulix.data.SavedAccounts
import dev.ondt.zulix.data.replaceWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Writes [ExportedData] to a file that the person chose, as [ExportFile] says. */
@Singleton
class DataExport @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountStore,
    private val choices: ChoiceStores,
    private val searches: RecentSearches,
    private val emojiPicks: EmojiPickStore,
    private val debugOptions: DebugOptions,
    private val drafts: DraftStores,
    private val savedAccounts: SavedAccounts,
    private val icons: LauncherIcons,
) {
    // Never two at once, as they'd share [unfinished].
    private val writing = Mutex()

    /** Has the address of the file while it's being written, for [removeUnfinished]. */
    private val unfinished by lazy { File(context.noBackupFilesDir, "export.unfinished") }

    /** Without a [password], anyone can read the file. Throws an [IOException] or a [FileProblemException], and then the file is deleted again, as when it's cancelled. */
    suspend fun write(file: Uri, password: CharSequence?) = writing.withLock {
        discardUnfinished()
        // Until then, it may be an older export that was chosen to be replaced, and is still whole.
        var hasOpened = false
        var isDone = false
        try {
            writeAll(file, password) {
                hasOpened = true
                remember(file)
            }
            currentCoroutineContext().ensureActive()
            isDone = true
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (!isDone) if (hasOpened) discard(file) else discardEmpty(file)
                if (hasOpened) forget(file)
            }
        }
    }

    /** Deletes what's left of an export that Android ended the app in: it can have logins that anyone can read. Tried only once, as not every provider can. */
    suspend fun removeUnfinished() = writing.withLock { discardUnfinished() }

    private suspend fun discardUnfinished() = withContext(NonCancellable + Dispatchers.IO) {
        val file = try {
            unfinished.readText().ifEmpty { null }?.toUri()
        } catch (_: IOException) {
            null
        } ?: return@withContext // nearly always
        discard(file)
        forget(file)
    }

    /** Keeps the access to [file] too, which otherwise may end with the app. */
    private fun remember(file: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(file, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Not every provider allows it. Then deleting it later may fail.
        }
        unfinished.writeText(file.toString())
    }

    private fun forget(file: Uri) {
        try {
            unfinished.replaceWith("") // unlike a deletion, it's on the disk at once, and a finished export must never be deleted
        } catch (_: IOException) {
            // The deletion is enough, unless the power fails right now.
        }
        unfinished.delete()
        try {
            context.contentResolver.releasePersistableUriPermission(file, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            // It was never kept, or ended with the file.
        }
    }

    private suspend fun writeAll(file: Uri, password: CharSequence?, onOpened: () -> Unit) = withContext(Dispatchers.IO) {
        val data = collect()
        val json = ExportedData.json.encodeToString(ExportedData.serializer(), data).encodeToByteArray()
        if (json.size > ExportedData.MOST_BYTES) throw IOException("There's too much to export")
        val opened = try {
            // The provider may give an existing file, which could be longer.
            context.contentResolver.openOutputStream(file, "wt")
        } catch (e: RuntimeException) {
            throw IOException(e.javaClass.simpleName) // whatever the other app's provider throws
        } ?: throw IOException("The file can't be opened")
        opened.use { output ->
            onOpened()
            val encrypting = password?.let { PasswordFile.encrypt(output, it) }
            try {
                ensureActive() // making the key takes a while
                val writer = ExportFile.Writer(encrypting ?: output)
                writer.add(ExportFile.DATA) { it.write(json) }
                for (upload in data.uploads) writer.writeUpload(upload.id)
                writer.finish()
                encrypting?.finish()
            } finally {
                encrypting?.erase()
            }
            output.flush()
        }
    }

    /** Deletes [file] if it was only just made for an export that doesn't happen. */
    suspend fun discardEmpty(file: Uri) = withContext(Dispatchers.IO) {
        val size = try {
            context.contentResolver.query(file, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
        } catch (_: RuntimeException) {
            null // whatever the other app's provider throws
        }
        if (size == 0L) discard(file)
    }

    private fun discard(file: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, file)
        } catch (e: Exception) {
            // Not every provider can. What's left of it can't be imported.
            Log.w(TAG, "Couldn't delete an unfinished export: ${e::class.simpleName}")
        }
    }

    private suspend fun collect(): ExportedData {
        choices.save()
        val all = accounts.all()
        val names = all.mapTo(HashSet()) { it.key.name }
        // Their file has them a moment after they're written, long before a password is typed.
        val drafts = drafts.stored().let { stored -> stored.copy(accounts = stored.accounts.filterKeys { it in names }) }
        val waiting = drafts.accounts.flatMap { (account, those) ->
            FileUploads.toExport(
                context,
                account,
                those.flatMapTo(LinkedHashSet()) { draft -> FileUploads.pendingIn(draft.text).map { it.second } },
            )
        }
        return ExportedData(
            format = ExportFile.FORMAT,
            exportedAt = System.currentTimeMillis(),
            accounts = all.map { it.copy(push = null, news = emptySet()) },
            openKey = accounts.open()?.key,
            drafts = drafts,
            uploads = waiting,
            changes = all.mapNotNull { account -> savedAccounts.changes(account.key)?.let { account.key.name to it } }.toMap(),
            preferences = preferences().mapValues { it.value.export() },
            icon = icons.awaitChosen().name,
        )
    }

    private suspend fun preferences(): Map<String, Preferences> = buildMap {
        for (file in ChoiceFile.entries) {
            val chosen = choices[file].all.value ?: continue
            put(
                file.fileName,
                chosen.toMutablePreferences().apply { chosen.asMap().keys.filter { file.isOfPhone(it.name) }.forEach { remove(it) } },
            )
        }
        put(RecentSearches.FILE, searches.stored())
        put(EmojiPickStore.FILE, emojiPicks.stored())
        put(DebugOptions.FILE, DebugOptions.withoutSimulation(debugOptions.stored()))
    }

    /** One that can't be read any more is left out, or too short, which an import takes for the same. */
    private suspend fun ExportFile.Writer.writeUpload(id: String) {
        val input = try {
            FileUploads.openToExport(context, id)
        } catch (_: IOException) {
            null
        } ?: return
        input.use {
            add(ExportFile.UPLOADS + id) { output ->
                val piece = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = it.readOrNull(piece) ?: break
                    if (count < 0) break
                    output.write(piece, 0, count)
                }
            }
        }
    }

    /** Null if it fails: that's about this file, and not the exported one. */
    private fun InputStream.readOrNull(bytes: ByteArray): Int? = try {
        read(bytes)
    } catch (_: IOException) {
        null
    }

    companion object {
        private const val TAG = "DataExport"

        /** For the encrypted file. File managers know no type for it, and keep the name as it is with this one. */
        const val ENCRYPTED_TYPE = "application/octet-stream"
        const val PLAIN_TYPE = "application/zip"

        fun fileName(isEncrypted: Boolean, day: LocalDate = LocalDate.now()) = "zulix-$day." + if (isEncrypted) "zulix-backup" else "zip"
    }
}
