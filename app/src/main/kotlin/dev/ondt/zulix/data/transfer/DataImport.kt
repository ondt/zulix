package dev.ondt.zulix.data.transfer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import android.widget.Toast
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.ZulixActivity
import dev.ondt.zulix.data.Account
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.ByteCipher
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import dev.ondt.zulix.data.DebugOptions
import dev.ondt.zulix.data.DraftStore
import dev.ondt.zulix.data.ExportedUpload
import dev.ondt.zulix.data.FileUploads
import dev.ondt.zulix.data.LauncherIcon
import dev.ondt.zulix.data.LauncherIcons
import dev.ondt.zulix.data.MessageDatabases
import dev.ondt.zulix.data.SavedAccounts
import dev.ondt.zulix.data.StoredDrafts
import dev.ondt.zulix.data.StoredState
import dev.ondt.zulix.data.StoredStateSerializer
import dev.ondt.zulix.data.StripCopies
import dev.ondt.zulix.data.preferencesFile
import dev.ondt.zulix.data.replaceWith
import dev.ondt.zulix.data.writePreferences
import dev.ondt.zulix.push.PushRegistrar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/** A file that was read and checked, and only waits for [DataImport.replaceAll]. */
class ReadyImport internal constructor(val exportedAt: Instant, val accounts: List<Account>, val wasEncrypted: Boolean)

/**
 * Puts what [DataExport] wrote in place of everything in Zulix.
 *
 * Nothing may have the app's files open while they change, so it takes a restart of the app. First, everything is read, checked and
 * written to a folder of its own, [readied]. Renaming that to [waiting] is the moment from which the import counts. The
 * next start, [apply], moves the files to their places before anything opens them. If the app ends before that moment, nothing has changed,
 * and if it ends later, the next start goes on.
 */
@Singleton
class DataImport @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val cipher: ByteCipher,
    private val accounts: AccountStore,
    private val icons: LauncherIcons,
    private val pushRegistrar: PushRegistrar,
    @param:AppScope private val scope: CoroutineScope,
) {
    private val working = Mutex()

    /** What [file] is called, or null if that can't be told. */
    suspend fun nameOf(file: Uri): String? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: RuntimeException) {
            null // whatever the other app's provider throws
        }
    }

    /** Whether [file] has a password. Throws a [FileProblemException] if it can't be imported, and an [IOException] if it can't be read. */
    suspend fun isEncrypted(file: Uri): Boolean = withContext(Dispatchers.IO) {
        open(file).use { input -> input.isEncrypted().also { if (it) PasswordFile.open(input) } }
    }

    /**
     * Reads all of [file] and gets it ready. It changes nothing yet. [password] counts only if the file has one. Throws a
     * [FileProblemException], a [NoRoomException] or another [IOException].
     */
    suspend fun read(file: Uri, password: CharSequence): ReadyImport = working.withLock {
        withContext(Dispatchers.IO) {
            val folder = readied(context)
            var isDone = false
            try {
                delete(folder)
                open(file).use { input ->
                    val decrypting = if (input.isEncrypted()) PasswordFile.decrypt(PasswordFile.open(input), password) else null
                    currentCoroutineContext().ensureActive()
                    try {
                        prepare(folder, decrypting ?: input, wasEncrypted = decrypting != null).also { decrypting?.requireEnd() }
                    } finally {
                        decrypting?.erase()
                    }
                }.also { isDone = true }
            } catch (e: IOException) {
                throw if (e.isFull()) NoRoomException() else e
            } finally {
                if (!isDone) folder.deleteRecursively()
            }
        }
    }

    private fun open(file: Uri): BufferedInputStream = try {
        context.contentResolver.openInputStream(file)?.buffered()
    } catch (e: RuntimeException) {
        throw IOException(e.javaClass.simpleName) // whatever the other app's provider throws
    } ?: throw IOException("The file can't be opened")

    /** Tells it by the first bytes, and leaves them to be read. */
    private fun BufferedInputStream.isEncrypted(): Boolean {
        val start = ByteArray(PasswordFile.NAME_BYTES)
        mark(start.size)
        var size = 0
        while (size < start.size) size += read(start, size, start.size - size).also { if (it < 0) break }
        reset()
        return PasswordFile.isOne(start)
    }

    private suspend fun prepare(folder: File, input: InputStream, wasEncrypted: Boolean): ReadyImport {
        val uploads = File(folder, UPLOADS).apply { mkdirs() }
        var ready: ReadyImport? = null
        val waiting = HashMap<String, ExportedUpload>()
        ExportFile.read(input) { name, content ->
            if (name == ExportFile.DATA) {
                val data = ExportedData.decode(content.readAtMost(ExportedData.MOST_BYTES).decodeToString())
                ready = prepare(folder, data, wasEncrypted)
                val names = data.accounts.mapTo(HashSet()) { it.key.name }
                data.uploads.filter { it.account in names && FileUploads.isId(it.id) }.associateByTo(waiting) { it.id }
                // Before the phone is full.
                if (waiting.values.sumOf { it.size.coerceAtLeast(0).toDouble() } > folder.usableSpace - LEFT_FREE) throw NoRoomException()
                // Their server has these.
                for (upload in waiting.values.filter { it.url != null }) FileUploads.restore(uploads, upload)
            } else {
                val upload = waiting[name.removePrefix(ExportFile.UPLOADS)]?.takeIf { it.url == null } ?: return@read
                if (content.copyUpload(upload, FileUploads.contentIn(uploads, upload.id))) FileUploads.restore(uploads, upload)
            }
        }
        return checkNotNull(ready)
    }

    /** False if it isn't as long as it was when it was added to the draft, so that the export couldn't read all of it. */
    private suspend fun InputStream.copyUpload(upload: ExportedUpload, target: File): Boolean {
        checkNotNull(target.parentFile).mkdirs()
        var size = 0L
        target.outputStream().use { output ->
            val piece = ByteArray(DEFAULT_BUFFER_SIZE)
            while (size <= upload.size) {
                currentCoroutineContext().ensureActive()
                val count = read(piece)
                if (count < 0) break
                output.write(piece, 0, count)
                size += count
            }
            output.fd.sync()
        }
        return (size == upload.size).also { if (!it) target.delete() }
    }

    /** Writes everything but the uploads to [folder], as the app has it. */
    private suspend fun prepare(folder: File, data: ExportedData, wasEncrypted: Boolean): ReadyImport {
        val all = data.accounts.distinctBy { it.key }
        if (all.size > MOST_ACCOUNTS || !all.all { isAddress(it.realmUrl) }) throw FileProblemException(FileProblem.DAMAGED)

        // The registration of a login that's here already still holds.
        val here = accounts.all().filter { it.push != null }.associateBy { it.key }
        val restored = all.map { account ->
            account.copy(push = here[account.key]?.takeIf { it.credentials == account.credentials }?.push, news = emptySet())
        }
        val open = (restored.find { it.key == data.openKey } ?: restored.maxByOrNull { it.openedAt })?.key
        val state = ByteArrayOutputStream().also { StoredStateSerializer(cipher).writeTo(StoredState(restored, open), it) }
        val names = all.mapTo(HashSet()) { it.key.name }
        val drafts = StoredDrafts(data.drafts.accounts.filterKeys { it in names }.mapValues { (_, those) -> those.distinctBy { it.id } })

        File(folder, AccountStore.file(context).name).replaceWith(state.toByteArray())
        File(folder, DraftStore.file(context).name).replaceWith(DraftStore.encode(drafts))
        for (name in ExportedData.PREFERENCE_FILES) {
            writePreferences(File(folder, preferencesFile(context, name).name), fitting(name, data.preferences[name].orEmpty()))
        }
        val changes = File(folder, CHANGES).apply { mkdirs() }
        for (account in all) data.changes[account.key.name]?.let { File(changes, SavedAccounts.changesName(account.key)).replaceWith(it) }
        val icon = LauncherIcon.entries.find { it.name == data.icon } ?: LauncherIcon.entries.first()
        File(folder, ICON).replaceWith(icon.name)
        return ReadyImport(Instant.ofEpochMilli(data.exportedAt), restored, wasEncrypted)
    }

    /** What belongs in the preferences file [name]. An export doesn't have the rest, but the file may be from anywhere. */
    private fun fitting(name: String, saved: Map<String, ExportedValue>): Preferences {
        val file = ChoiceFile.entries.find { it.fileName == name }
        val fitting = saved.filter { (key, value) -> value.fits(name, key) && file?.isOfPhone(key) != true }.toPreferences()
        return if (name == DebugOptions.FILE) DebugOptions.withoutSimulation(fitting) else fitting
    }

    /**
     * Only https, as at a login, so that no key is ever sent in the clear. Reading an address is lenient: it would also take `HTTPS:`,
     * line breaks and backslashes, with which one could look like another.
     */
    private fun isAddress(url: String): Boolean {
        if (!url.startsWith("https://") ||
            url.any { it == '\\' || it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }
        ) {
            return false
        }
        val address = url.takeIf { it.length <= LONGEST_ADDRESS }?.toHttpUrlOrNull() ?: return false
        return address.isHttps && address.username.isEmpty() && address.password.isEmpty() && address.query == null &&
            address.fragment == null
    }

    /** What [read] got ready isn't wanted after all. */
    fun discard() {
        scope.launch(Dispatchers.IO) { working.withLock { readied(context).deleteRecursively() } }
    }

    /**
     * Puts what [read] got ready last in place of everything here, and starts Zulix again. It can't be stopped any more once it's called,
     * and doesn't return, except by an [IOException] if nothing has changed.
     */
    suspend fun replaceAll(ready: ReadyImport): Nothing = withContext(NonCancellable + Dispatchers.IO) {
        val old = accounts.all()
        delete(waiting(context)) // of an import whose files couldn't be moved
        if (!readied(context).renameTo(waiting(context))) throw IOException("The import can't be started")
        // The servers would go on sending pushes for logins that aren't here any more, as after logging out.
        val kept = ready.accounts.filter { it.push != null }.map { it.key }
        withTimeoutOrNull(5.seconds) {
            old.filter { it.push != null && it.key !in kept }.map { async { pushRegistrar.unregister(it) } }.forEach { it.await() }
        }
        restart()
    }

    private fun restart(): Nothing {
        context.startActivity(Intent.makeRestartActivityTask(ComponentName(context, ZulixActivity::class.java)))
        Runtime.getRuntime().exit(0)
        error("The app goes on")
    }

    /** Does the rest of an import after [apply], for what needs the app to run. */
    suspend fun finish() = withContext(Dispatchers.IO) {
        val folder = waiting(context)
        val icon = try {
            File(folder, ICON).readText()
        } catch (_: IOException) {
            return@withContext // there was no import
        }
        LauncherIcon.entries.find { it.name == icon }?.let { icons.set(it) }
        try {
            pushRegistrar.requestRegistrations()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't ask for the registrations: ${e::class.simpleName}") // the open account's check does too
        }
        folder.deleteRecursively()
        withContext(Dispatchers.Main) { Toast.makeText(context, R.string.import_done, Toast.LENGTH_LONG).show() }
    }

    companion object {
        private const val TAG = "DataImport"
        private const val UPLOADS = "uploads"
        private const val CHANGES = "changes"
        private const val ICON = "icon"

        // Far more than anyone has. A file could have anything.
        private const val MOST_ACCOUNTS = 100
        private const val LONGEST_ADDRESS = 500

        /** An import isn't to fill the phone to the last byte. */
        private const val LEFT_FREE = 50L * 1024 * 1024

        private fun readied(context: Context) = File(context.noBackupFilesDir, "import.new")

        private fun waiting(context: Context) = File(context.noBackupFilesDir, "import")

        /**
         * Moves the files of an import to their places. Call it at the app's start, before anything reads one of them. Each move is done
         * at once or not at all, and what's moved already is no longer here, so it can end at any point and go on at the next start.
         *
         * If a move fails, this throws, and the app ends. With only some of the files, it would delete those that don't fit the old
         * ones, such as the files of drafts that aren't there yet.
         */
        fun apply(context: Context) {
            // It wasn't confirmed, or not read to its end.
            readied(context).let { if (it.exists()) it.deleteRecursively() }
            val folder = waiting(context)
            if (!folder.exists()) return
            // It could belong to other logins, and loads again.
            for (cached in listOf(MessageDatabases.folder(context), SavedAccounts.folder(context), StripCopies.folder(context))) {
                if (!cached.deleteRecursively()) Log.w(TAG, "Couldn't delete ${cached.name}")
            }
            ChoiceStores.forgetReset(context)
            move(File(folder, UPLOADS), FileUploads.folder(context))
            move(File(folder, CHANGES), SavedAccounts.unsentFolder(context))
            for (name in ExportedData.PREFERENCE_FILES) preferencesFile(context, name).let { move(File(folder, it.name), it) }
            for (file in listOf(DraftStore.file(context), AccountStore.file(context))) move(File(folder, file.name), file)
        }

        private fun move(from: File, to: File) {
            if (!from.exists()) return
            // Only a file can take the place of another at once.
            if (from.isDirectory) delete(to)
            to.parentFile?.mkdirs()
            if (!from.renameTo(to)) throw IOException("Couldn't move ${to.name}")
        }

        private fun delete(file: File) {
            if (!file.deleteRecursively()) throw IOException("Couldn't delete ${file.name}")
        }

        private fun IOException.isFull() = generateSequence<Throwable>(this) { it.cause }
            .any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
    }
}

/** The phone has too little free storage. */
class NoRoomException : IOException()
