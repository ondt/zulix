package dev.ondt.zulix.data

import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.FileLink
import dev.ondt.zulix.core.compose.isPictureType
import dev.ondt.zulix.core.compose.linkText
import dev.ondt.zulix.core.compose.uploadedLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/** How far a file is on its way to the server. */
sealed interface UploadState {
    /** Before its turn, or while it's not in the text. */
    data object Waiting : UploadState

    /** With this [part] of it there. */
    data class Running(val part: Float) : UploadState
    data class Failed(val problem: UploadProblem) : UploadState
    data object Done : UploadState
}

sealed interface UploadProblem {
    /** The phone doesn't have the file any more, or doesn't let Zulix read it. */
    data object Unreadable : UploadProblem

    /** There's no room on the phone to keep a copy of it until it's sent. */
    data object PhoneFull : UploadProblem
    data class TooBig(val size: Long) : UploadProblem

    /** No connection, or the server refused. */
    data class Request(val error: Exception) : UploadProblem
}

/** A file in a message being written. */
@Stable
class AttachedFile internal constructor(
    /** For one that isn't on the server yet, or null for a link that the text had. */
    val id: String?,
    val type: String?,
    name: String,
    state: UploadState,
    link: FileLink? = null,
    text: String? = null,
) {
    /** What it's called on the phone. */
    var name by mutableStateOf(name)
        internal set

    /** What you called it, which for a picture is its description. */
    var text by mutableStateOf(text)
        internal set

    var state by mutableStateOf(state)
        internal set

    /** Where it is on the server, once it's there. */
    var link by mutableStateOf(link)
        internal set

    var thumbnail by mutableStateOf<ImageBitmap?>(null)
        internal set

    val isPicture: Boolean get() = isPictureType(type)

    /** What its link says. */
    val label: String get() = (link?.text ?: text)?.ifBlank { null } ?: name

    /** On its way, and nothing went wrong. */
    val isUnderWay: Boolean get() = state == UploadState.Waiting || state is UploadState.Running

    /** As it is in the message, or while it isn't on the server yet, in a draft: see [FileUploads.pendingIn]. */
    val markdown: String get() = link?.markdown ?: "[Uploading ${linkText(name)}…](#upload-$id)"

    /** Keeps names out of logs. */
    override fun toString() = "AttachedFile($id)"
}

/** Something to upload. */
sealed interface FileSource {
    /** From one of Android's pickers. */
    data class Picked(val uri: Uri) : FileSource

    /** Pasted or from the keyboard, opened already, as the permission for it may be gone in a moment. */
    class Opened(val name: String, val type: String?, val file: AssetFileDescriptor) : FileSource
    class Text(val name: String, val text: String) : FileSource
    data class Taken(val photo: Photo) : FileSource
}

/** Where a camera app puts the photo it takes. */
data class Photo(val id: String, val uri: Uri)

/**
 * Files on their way to the server, which go there as soon as they're added to a message. They belong to the app
 * rather than to a screen, so leaving the conversation doesn't stop them.
 *
 * Each has a folder of the app's own until then. It holds what's needed to go on after Android has stopped the app,
 * which happens when the draft with the file opens, and a copy of the file if Zulix couldn't read it later: a photo
 * just taken, or something pasted. The copy goes once the server has the file, or once the file has left the message.
 */
@Singleton
class FileUploads @Inject constructor(@ApplicationContext private val context: Context, @AppScope private val appScope: CoroutineScope) {
    /** What's kept about a file. */
    @Serializable
    private data class Info(
        val account: String,
        val name: String,
        val type: String? = null,
        val size: Long = -1,
        /** Where it is on the phone, or null for the copy. */
        val uri: String? = null,
        val text: String? = null,
        /** The upload on the server, to go on with. */
        val upload: String? = null,
        /** The file on the server. */
        val url: String? = null,
    ) {
        /** Keeps names out of logs. */
        override fun toString() = "Info"
    }

    private class Login(val account: String, val api: ZulipApi) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    private class Upload(val file: AttachedFile, @Volatile var info: Info) {
        var job: Job? = null
    }

    @Volatile private var login: Login? = null
    private val uploads = ConcurrentHashMap<String, Upload>()

    /** From before the app started, for drafts that open. */
    private val left = ConcurrentHashMap<String, Info>()

    /** As many at once as in the web app (upload.ts). */
    private val turns = Semaphore(5)

    private val _finished = MutableSharedFlow<AttachedFile>(extraBufferCapacity = 64)

    /** Files that the server has got just now. */
    val finished: SharedFlow<AttachedFile> = _finished.asSharedFlow()

    val realmUrl: String get() = login?.api?.credentials?.realmUrl.orEmpty()

    /** Uploads belong to the login. [used] are the ones its drafts wait for, or null if that isn't known. */
    suspend fun open(account: String, api: ZulipApi, used: Set<String>?) {
        login = Login(account, api)
        withContext(Dispatchers.IO) {
            val all = folder(context).listFiles().orEmpty().associateWith { readInfo(it.name) }
            for ((folder, info) in all) {
                if (info?.account == account && (used == null || folder.name in used)) left[folder.name] = info
            }
            for ((folder, info) in all) {
                val isUnused = when {
                    // A camera may still be taking it.
                    info == null -> folder.lastModified() < System.currentTimeMillis() - HOUR

                    // Another account still has its drafts.
                    else -> info.account == account && !left.containsKey(folder.name)
                }
                if (isUnused) delete(folder.name, info)
            }
        }
    }

    fun close() {
        login?.scope?.cancel()
        login = null
        uploads.clear()
        left.clear()
    }

    /** Deletes everything of the login, whose drafts are gone. */
    suspend fun clear() {
        val account = login?.account ?: return
        close()
        withContext(Dispatchers.IO) {
            for (folder in folder(context).listFiles().orEmpty()) {
                val info = readInfo(folder.name)
                if (info == null || info.account == account) delete(folder.name, info)
            }
        }
    }

    /** What [add] made of its sources: the [files], and the names and sizes of those over the limit. */
    class Added(val files: List<AttachedFile>, val tooBig: List<Pair<String, Long>>)

    /** Starts uploading [sources], but for those with more than [limit] bytes. */
    suspend fun add(sources: List<FileSource>, limit: Long): Added = withContext(Dispatchers.IO) {
        val login = login ?: return@withContext Added(emptyList(), emptyList())
        val tooBig = ArrayList<Pair<String, Long>>()
        val files = sources.mapNotNull { source ->
            val id = (source as? FileSource.Taken)?.photo?.id ?: UUID.randomUUID().toString()
            var problem: UploadProblem? = null
            val info = try {
                describe(source, id, login.account, limit)
            } catch (e: IOException) {
                problem = if (e.isFull()) UploadProblem.PhoneFull else UploadProblem.Unreadable
                val name = when (source) {
                    is FileSource.Picked -> nameAndSize(source.uri).first
                    is FileSource.Opened -> source.name
                    is FileSource.Text -> source.name
                    is FileSource.Taken -> null
                }
                Info(login.account, name ?: context.getString(R.string.file_unnamed))
            }
            if (info.size > limit) {
                tooBig += info.name to info.size
                delete(id, info)
                return@mapNotNull null
            }
            val state = problem?.let(UploadState::Failed) ?: UploadState.Waiting
            val file = AttachedFile(id, info.type, info.name, state)
            uploads[id] = Upload(file, info)
            saveInfo(id, info)
            login.scope.launch { loadThumbnail(file, info) }
            if (problem == null) start(file, limit)
            file
        }
        Added(files, tooBig)
    }

    private fun describe(source: FileSource, id: String, account: String, limit: Long): Info = when (source) {
        is FileSource.Picked -> {
            val type = context.contentResolver.getType(source.uri)
            val (knownName, saidSize) = nameAndSize(source.uri)
            val name = knownName ?: nameFor(type)
            if (saidSize > limit) return Info(account, name, type, saidSize)
            // What another app says may not be what it gives.
            val size = sizeOf(source.uri)
            val isKept = try {
                context.contentResolver.takePersistableUriPermission(source.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (_: SecurityException) {
                false
            }
            // Without a size, only a copy tells it.
            if (!isKept || size < 0) {
                val copy = copy(id) { context.contentResolver.openInputStream(source.uri) ?: throw FileNotFoundException() }
                Info(account, name, type, copy.length())
            } else {
                Info(account, name, type, size, source.uri.toString())
            }
        }

        is FileSource.Opened -> {
            val copy = copy(id) { source.file.createInputStream() }
            Info(account, source.name, source.type, copy.length())
        }

        is FileSource.Text -> {
            val copy = copy(id) { source.text.encodeToByteArray().inputStream() }
            Info(account, source.name, "text/plain", copy.length())
        }

        is FileSource.Taken -> {
            val photo = contentOf(id)
            if (photo.length() == 0L) throw FileNotFoundException()
            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
            Info(account, "IMG_$time.jpg", "image/jpeg", photo.length())
        }
    }

    private fun nameAndSize(uri: Uri): Pair<String?, Long> = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val size = cursor.getColumnIndex(OpenableColumns.SIZE)
            (if (name >= 0) cursor.getString(name) else null) to (if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size) else -1)
        } ?: (null to -1L)
    } catch (_: RuntimeException) {
        // Whatever the other app's provider throws.
        null to -1L
    }

    private fun sizeOf(uri: Uri): Long = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: throw FileNotFoundException()
    } catch (e: RuntimeException) {
        throw FileNotFoundException(e.javaClass.simpleName)
    }

    /** Opens a pasted file, while Zulix may read it. Null if it can't. */
    fun openPasted(uri: Uri, type: String?): FileSource.Opened? = try {
        val known = type?.takeUnless { '*' in it } ?: context.contentResolver.getType(uri)
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.let {
            FileSource.Opened(nameAndSize(uri).first ?: nameFor(known), known, it)
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** As browsers name pasted pictures. */
    private fun nameFor(type: String?): String {
        val extension = type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        return type.orEmpty().substringBefore('/').ifEmpty { "file" } + extension?.let { ".$it" }.orEmpty()
    }

    private fun copy(id: String, open: () -> InputStream): File = contentOf(id).also { copy ->
        try {
            Files.createDirectories(checkNotNull(copy.parentFile).toPath())
            open().use { from -> copy.outputStream().use { from.copyTo(it) } }
        } catch (e: RuntimeException) {
            throw FileNotFoundException(e.javaClass.simpleName)
        } catch (e: IOException) {
            // What there is of it only takes up space.
            copy.delete()
            throw e
        }
    }

    /** Making a folder says so only in words. */
    private fun IOException.isFull() = (cause as? ErrnoException)?.errno == OsConstants.ENOSPC ||
        (this is FileSystemException && reason == Os.strerror(OsConstants.ENOSPC))

    /** A place for a photo about to be taken. */
    suspend fun newPhoto(): Photo = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val file = contentOf(id)
        checkNotNull(file.parentFile).mkdirs()
        photo(id)
    }

    /** The one that [newPhoto] made as [id]. */
    fun photo(id: String) = Photo(id, FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".files", contentOf(id)))

    /** The camera closed without a photo. */
    fun discard(photo: Photo) {
        appScope.launch(Dispatchers.IO) { delete(photo.id, null) }
    }

    /** The file that a draft waits for as [id], to go on uploading it. One that's nowhere any more is there as failed. */
    fun find(id: String, name: String): AttachedFile {
        uploads[id]?.let { return it.file }
        val info = left.remove(id) ?: return AttachedFile(id, null, name, UploadState.Failed(UploadProblem.Unreadable))
        val link = info.url?.let { uploadedLink(info.text ?: info.name, it, info.type) }
        val state = if (link == null) UploadState.Waiting else UploadState.Done
        val file = AttachedFile(id, info.type, info.name, state, link, info.text)
        uploads[id] = Upload(file, info)
        login?.scope?.launch { loadThumbnail(file, info) }
        return file
    }

    /** Uploads [file], or goes on with that. [limit] is the most bytes it can have. */
    fun start(file: AttachedFile, limit: Long) {
        val login = login ?: return
        val upload = file.id?.let(uploads::get)
        if (upload == null) {
            // It was given up already.
            if (file.link == null) file.state = UploadState.Failed(UploadProblem.Unreadable)
            return
        }
        if (file.link != null || upload.job?.isActive == true) return
        file.state = UploadState.Waiting
        upload.job = login.scope.launch {
            turns.withPermit {
                file.state = UploadState.Running(0f)
                file.state = try {
                    if (upload.info.size > limit) {
                        UploadState.Failed(UploadProblem.TooBig(upload.info.size))
                    } else {
                        send(upload, login.api)
                        UploadState.Done
                    }
                } catch (_: UnreadableFileException) {
                    UploadState.Failed(UploadProblem.Unreadable)
                } catch (e: IOException) {
                    UploadState.Failed(UploadProblem.Request(e))
                } catch (e: ZulipException) {
                    UploadState.Failed(UploadProblem.Request(e))
                }
            }
            if (file.link != null) _finished.emit(file)
        }
    }

    /** The file left the message, for now or for good. */
    fun pause(file: AttachedFile) {
        val upload = file.id?.let(uploads::get) ?: return
        upload.job?.cancel()
        upload.job = null
        if (file.link == null) file.state = UploadState.Waiting
    }

    fun pause(id: String) {
        uploads[id]?.file?.let(::pause)
    }

    /** The file doesn't come back to the message. */
    fun forget(file: AttachedFile) {
        val id = file.id ?: return
        if (file.link != null) return
        pause(file)
        val upload = uploads.remove(id)
        val login = login
        appScope.launch(Dispatchers.IO) {
            val path = upload?.info?.upload
            delete(id, upload?.info)
            if (path != null && login != null) cancel(login.api, path)
        }
    }

    private suspend fun cancel(api: ZulipApi, path: String) {
        try {
            api.cancelUpload(path)
        } catch (_: IOException) {
            // The server drops unfinished uploads itself after a while.
        }
    }

    /** Gives [file] another name, or a picture another description. */
    fun rename(file: AttachedFile, text: String) {
        val clean = linkText(text)
        file.text = clean
        file.link = file.link?.copy(text = clean)
        val id = file.id ?: return
        val upload = uploads[id] ?: return
        change(upload, id) { it.copy(text = clean) }
    }

    /** Sends the file, or the rest of it, and tries again when the connection breaks off. */
    private suspend fun send(upload: Upload, api: ZulipApi) {
        val file = upload.file
        val id = checkNotNull(file.id)
        val size = upload.info.size
        var tries = 0
        // It counts as getting on only past this, so that starting over again and again ends too.
        var reached = 0L
        var refusal: ZulipException? = null
        while (true) {
            var isUnreadable = false
            try {
                val known = upload.info.upload
                val path = known ?: api.startUpload(upload.info.name, upload.info.type, size)
                if (known == null) change(upload, id) { it.copy(upload = path) }
                val from = if (known == null) 0 else api.uploadedBytes(path)
                val done = if (known != null && from == size) {
                    // The answer to the last part got lost, or was that the server couldn't make a file of it.
                    api.finishedUpload(path) ?: run {
                        change(upload, id) { it.copy(upload = null) }
                        cancel(api, path)
                        // What it said when it couldn't is more use than that it hasn't.
                        throw refusal ?: UnfinishedFileException()
                    }
                } else {
                    api.continueUpload(path, from, size, open = {
                        try {
                            openAt(id, upload.info, from)
                        } catch (e: IOException) {
                            isUnreadable = true
                            throw e
                        }
                    }) { sent ->
                        file.state = UploadState.Running(sent.toFloat() / size)
                        if (sent > reached) {
                            reached = sent
                            tries = 0
                        }
                    }
                }
                // What you called it meanwhile, too.
                file.link = uploadedLink(file.text ?: done.filename ?: upload.info.name, done.url, upload.info.type)
                change(upload, id) { it.copy(url = done.url, name = done.filename ?: it.name) }
                deleteContent(id, upload.info)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ZulipException) refusal = e
                when {
                    isUnreadable -> throw UnreadableFileException()

                    e is ZulipException && e.httpStatus in GONE && upload.info.upload != null -> {
                        change(upload, id) { it.copy(upload = null) }
                    }

                    // Busy ones still have the last try's connection.
                    e is IOException || (e is ZulipException && (e.httpStatus >= 500 || e.httpStatus in BUSY)) -> Unit

                    else -> throw e
                }
                if (tries == RETRY_AFTER.size) throw e
                delay(RETRY_AFTER[tries])
                tries++
            }
        }
    }

    private class UnreadableFileException : IOException()
    private class UnfinishedFileException : IOException()

    private fun openAt(id: String, info: Info, from: Long): InputStream {
        val stream = try {
            info.uri?.let { context.contentResolver.openInputStream(it.toUri()) } ?: contentOf(id).inputStream()
        } catch (e: RuntimeException) {
            throw FileNotFoundException(e.javaClass.simpleName)
        }
        var left = from
        while (left > 0) {
            val skipped = stream.skip(left)
            if (skipped <= 0) {
                stream.close()
                throw FileNotFoundException()
            }
            left -= skipped
        }
        return stream
    }

    /** A small picture of it, for its place in the text. */
    private suspend fun loadThumbnail(file: AttachedFile, info: Info) {
        val data: Any = when {
            !file.isPicture -> return
            info.url != null -> return
            info.uri != null -> info.uri.toUri()
            else -> contentOf(checkNotNull(file.id))
        }
        val request = ImageRequest.Builder(context).data(data).size(THUMBNAIL_SIZE).allowHardware(false).crossfade(false).build()
        val bitmap = SingletonImageLoader.get(context).execute(request).image?.toBitmap() ?: return
        file.thumbnail = bitmap.asImageBitmap()
    }

    private fun change(upload: Upload, id: String, change: (Info) -> Info) {
        synchronized(upload) { upload.info = change(upload.info) }
        // As it is by then, as these may run in another order.
        appScope.launch(Dispatchers.IO) { synchronized(upload) { if (uploads[id] === upload) saveInfo(id, upload.info) } }
    }

    private fun readInfo(id: String): Info? = try {
        json.decodeFromString(infoOf(id).readText())
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    private fun saveInfo(id: String, info: Info) {
        try {
            val file = infoOf(id)
            checkNotNull(file.parentFile).mkdirs()
            file.writeText(json.encodeToString(info))
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't save an upload", e) // it only won't go on if Android stops the app
        }
    }

    private fun delete(id: String, info: Info?) {
        // Once it's on the server, that's done already.
        if (info?.url == null) deleteContent(id, info)
        File(folder(context), id).deleteRecursively()
    }

    private fun deleteContent(id: String, info: Info?) {
        contentOf(id).delete()
        val uri = info?.uri ?: return
        // Not while another upload needs the same one.
        val others = left.filterKeys { it != id }.values + uploads.filterKeys { it != id }.values.map { it.info }
        if (others.any { it.uri == uri && it.url == null }) return
        try {
            context.contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Android let go of it already.
        }
    }

    private fun contentOf(id: String) = File(File(folder(context), id), "content")
    private fun infoOf(id: String) = File(File(folder(context), id), "info.json")

    companion object {
        /** Where they're kept. [FileProvider] gives cameras access to the same one (file_paths.xml). */
        fun folder(context: Context) = File(context.filesDir, "uploads")

        private const val TAG = "FileUploads"
        private const val HOUR = 3_600_000L
        private const val THUMBNAIL_SIZE = 144
        private val json = Json { ignoreUnknownKeys = true }

        /** The server doesn't know the upload any more. */
        private val GONE = setOf(404, 410)
        private val BUSY = setOf(409, 423, 429)
        private val RETRY_AFTER = listOf(1.seconds, 3.seconds, 5.seconds)

        /** By a name's ending, or null. */
        fun typeOf(name: String): String? =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

        private val PENDING = Regex("""\[Uploading ([^\[\]\n]*)…]\(#upload-([0-9a-f-]{36})\)""")

        /** The files in a draft's [text] that weren't on the server when it was saved: where, the ID and the name. */
        fun pendingIn(text: String): List<Triple<IntRange, String, String>> =
            PENDING.findAll(text).map { Triple(it.range, it.groupValues[2], it.groupValues[1]) }.toList()
    }
}
