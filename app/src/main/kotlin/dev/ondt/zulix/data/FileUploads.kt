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
import dev.ondt.zulix.BuildConfig
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipApi
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.FileLink
import dev.ondt.zulix.core.compose.isPictureType
import dev.ondt.zulix.core.compose.linkText
import dev.ondt.zulix.core.compose.uploadedLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.EOFException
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

    /** [size] is null when the other app didn't say, and Zulix stopped reading it at the limit. */
    data class TooBig(val size: Long?) : UploadProblem

    /** No connection, or the server refused. */
    data class Request(val error: Exception) : UploadProblem
}

/** A file in a message being written. */
@Stable
class AttachedFile internal constructor(
    /** For one that isn't on the server yet, or null for a link that the text had. */
    val id: String?,
    type: String?,
    name: String,
    state: UploadState,
    link: FileLink? = null,
    text: String? = null,
    /** Taken for this message, so it's nowhere else on the phone. */
    val isPhoto: Boolean = false,
) {
    /** What it's called on the phone. While it's only being read in, that may not be known yet. */
    var name by mutableStateOf(name)
        internal set

    var type by mutableStateOf(type)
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

    /**
     * Pasted, dropped, from the keyboard or shared from another app. Zulix may read it only for a while, and never again
     * later. The [permission] is what it came with: Android may take the right to read it back once nothing refers to that
     * any more.
     */
    class Pasted(val uri: Uri, val type: String?, internal val permission: Any) : FileSource
    class Text(val name: String, val text: String) : FileSource
    data class Taken(val photo: Photo) : FileSource
}

/** Where a camera app puts the photo it takes. */
data class Photo(val id: String, val uri: Uri)

/** What's kept about a file. */
@Serializable
private data class UploadInfo(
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
    val isPhoto: Boolean = false,
) {
    /** Keeps names out of logs. */
    override fun toString() = "UploadInfo"
}

/** An [UploadInfo] in an export: without where the file was on the phone, and without the upload to go on with. */
@Serializable
internal data class ExportedUpload(
    val id: String,
    val account: String,
    val name: String,
    val type: String? = null,
    val size: Long = -1,
    val text: String? = null,
    val url: String? = null,
    val isPhoto: Boolean = false,
) {
    /** Keeps names out of logs. */
    override fun toString() = "ExportedUpload($id)"
}

/** Where files are kept until they're on the server: a folder for each, those of all accounts together. */
private class UploadFolders(private val context: Context) {
    fun all(): List<File> = FileUploads.folder(context).listFiles().orEmpty().asList()

    fun readInfo(id: String): UploadInfo? = try {
        UPLOAD_JSON.decodeFromString(infoOf(id).readText())
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    fun saveInfo(id: String, info: UploadInfo) {
        try {
            infoOf(id).replaceWith(UPLOAD_JSON.encodeToString(info))
        } catch (e: IOException) {
            Log.w("FileUploads", "Couldn't save an upload", e) // it only won't go on if Android stops the app
        }
    }

    fun delete(id: String, info: UploadInfo?) {
        // Once it's on the server, that's done already.
        if (info?.url == null) deleteContent(id, info)
        File(FileUploads.folder(context), id).deleteRecursively()
    }

    fun deleteContent(id: String, info: UploadInfo?) {
        contentOf(id).delete()
        if (info?.uri != null) release(id, info.uri)
    }

    /** Gives up the permission to read [uri], unless another upload than [id] needs it, of whichever account. */
    fun release(id: String, uri: String) {
        val others = all().mapNotNull { if (it.name == id) null else readInfo(it.name) }
        if (others.any { it.uri == uri && it.url == null }) return
        try {
            context.contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Android let go of it already.
        }
    }

    /** The file as a whole, wherever it is. */
    fun open(id: String, info: UploadInfo): InputStream = try {
        info.uri?.let { context.contentResolver.openInputStream(it.toUri()) } ?: contentOf(id).inputStream()
    } catch (e: RuntimeException) {
        throw FileNotFoundException(e.javaClass.simpleName)
    }

    fun contentOf(id: String) = FileUploads.contentIn(FileUploads.folder(context), id)
    private fun infoOf(id: String) = FileUploads.infoIn(FileUploads.folder(context), id)
}

private val UPLOAD_JSON = Json { ignoreUnknownKeys = true }

/**
 * Files of one account on their way to its server, which go there as soon as they're added to a message. They belong to
 * the login rather than to a screen, so leaving the conversation doesn't stop them.
 *
 * Each has a folder of the app's own until then. It holds what's needed to go on after Android has stopped the app,
 * which happens when the draft with the file opens, and a copy of the file if Zulix couldn't read it later: a photo
 * just taken, or something pasted. The copy goes once the server has the file, or once the file has left the message.
 */
class FileUploads(
    private val context: Context,
    /** For tidying up, which goes on after the login ends. */
    private val appScope: CoroutineScope,
    private val account: AccountKey,
    private val api: ZulipApi,
    /** For reading and writing files. */
    private val io: CoroutineDispatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val kept = UploadFolders(context)

    private class Upload(val file: AttachedFile, @Volatile var info: UploadInfo) {
        var job: Job? = null

        /** Finds out what it is, and copies it if Zulix can't read it later. That goes on even while it's not in the text. */
        var reading: Job? = null

        /** Only the [Clip] still has it. */
        var isForgotten = false

        /** One message has it now, on screen or in a draft. */
        var isInText = true

        /** There's something to send. */
        val isRead get() = info.size >= 0
    }

    /** Text that was cut or copied with files in it that aren't on the server yet: by their characters in the [text]. */
    class Clip(val id: String, val text: String, val files: Map<Char, AttachedFile>)

    private val uploads = ConcurrentHashMap<String, Upload>()

    /** From before the app started, for drafts that open. */
    private val left = ConcurrentHashMap<String, UploadInfo>()

    /** As many at once as in the web app (upload.ts). */
    private val turns = Semaphore(5)

    /** Files that can still be pasted belong to the login too, and stay until something else is copied. */
    private var clip: Clip? = null

    /** Not too many big ones at once. */
    private val readers = Semaphore(3)

    private val _finished = MutableSharedFlow<AttachedFile>(extraBufferCapacity = 64)

    /** Files that the server has got just now. */
    val finished: SharedFlow<AttachedFile> = _finished.asSharedFlow()

    private val _underWay = MutableStateFlow(0)

    /** How many are being sent, or wait for their turn. */
    val underWay: StateFlow<Int> = _underWay.asStateFlow()

    val realmUrl: String get() = account.realmUrl

    /** Finds those from before the app started. [used] are the ones that drafts wait for, or null if that isn't known. */
    suspend fun load(used: Set<String>?) {
        withContext(io) {
            val all = kept.all().associateWith { kept.readInfo(it.name) }
            for ((folder, info) in all) {
                if (info?.account == account.name && (used == null || folder.name in used)) left[folder.name] = info
            }
            for ((folder, info) in all) {
                val isUnused = when {
                    // A camera may still be taking it.
                    info == null -> folder.lastModified() < System.currentTimeMillis() - HOUR

                    // Another account still has its drafts.
                    else -> info.account == account.name && !left.containsKey(folder.name)
                }
                if (isUnused) kept.delete(folder.name, info)
            }
        }
    }

    fun close() {
        scope.cancel()
        clip = null
        uploads.clear()
        left.clear()
    }

    /**
     * Starts uploading [sources]. Each is there at once, before it's read in, which can take a while if it's from the
     * internet. One with more than [limit] bytes fails.
     */
    fun add(sources: List<FileSource>, limit: Long): List<AttachedFile> {
        if (!scope.isActive) return emptyList()
        return sources.map { source ->
            val id = (source as? FileSource.Taken)?.photo?.id ?: UUID.randomUUID().toString()
            val (name, type) = when (source) {
                is FileSource.Picked -> null to null
                is FileSource.Pasted -> null to source.type
                is FileSource.Text -> source.name to "text/plain"
                is FileSource.Taken -> "IMG_${LocalDateTime.now().format(PHOTO_TIME)}.jpg" to "image/jpeg"
            }
            val isPhoto = source is FileSource.Taken
            val file = AttachedFile(id, type, name ?: context.getString(R.string.file_unnamed), UploadState.Waiting, isPhoto = isPhoto)
            val upload = Upload(file, UploadInfo(account.name, file.name, type, isPhoto = isPhoto))
            uploads[id] = upload
            upload.reading = scope.launch(io) { read(upload, id, source, limit) }
            start(file, limit)
            file
        }
    }

    private suspend fun read(upload: Upload, id: String, source: FileSource, limit: Long) {
        val file = upload.file
        var opened: AssetFileDescriptor? = null
        try {
            var saidSize = -1L
            if (source is FileSource.Pasted) {
                // Before it waits for its turn, while Zulix may.
                val type = source.type?.takeUnless { '*' in it } ?: context.contentResolver.getType(source.uri)
                saidSize = describe(file, source.uri, type)
                opened = open(source.uri)
            }
            readers.withPermit {
                val size = when (source) {
                    is FileSource.Picked -> readPicked(upload, id, source.uri, limit)

                    is FileSource.Pasted -> checkNotNull(opened).let {
                        copy(id, if (it.length >= 0) it.length else saidSize, limit, it::createInputStream)
                    }

                    is FileSource.Text -> source.text.encodeToByteArray().let { copy(id, it.size.toLong(), limit, it::inputStream) }

                    is FileSource.Taken -> kept.contentOf(id).length().also {
                        if (it == 0L) throw FileNotFoundException()
                        if (it > limit) throw TooBigException(it)
                    }
                }
                currentCoroutineContext().ensureActive()
                change(upload, id) { it.copy(name = file.name, type = file.type, size = size) }
            }
            scope.launch { loadThumbnail(file, upload.info) }
        } catch (e: IOException) {
            val uri = upload.info.uri
            // Without a size, it stays the failed one it is.
            change(upload, id) { it.copy(name = file.name, type = file.type, uri = null) }
            if (uri != null) kept.release(id, uri)
            file.state = UploadState.Failed(
                when {
                    e is TooBigException -> UploadProblem.TooBig(e.size)
                    e.isFull() -> UploadProblem.PhoneFull
                    else -> UploadProblem.Unreadable
                },
            )
        } finally {
            opened?.close()
        }
    }

    /** Returns its size. It's copied only if Zulix may not read it later. */
    private suspend fun readPicked(upload: Upload, id: String, uri: Uri, limit: Long): Long {
        // First, as the permission that comes with picking it ends with the screen.
        val isKept = try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        }
        if (isKept) synchronized(upload) { upload.info = upload.info.copy(uri = uri.toString()) }
        val saidSize = describe(upload.file, uri, context.contentResolver.getType(uri))
        if (saidSize > limit) throw TooBigException(saidSize)
        val copied = open(uri).use { opened ->
            // What another app says may not be what it gives.
            val size = opened.length
            if (size > limit) throw TooBigException(size)
            // Without a size, only a copy tells it.
            if (isKept && size >= 0) return size
            copy(id, if (size >= 0) size else saidSize, limit) { opened.createInputStream() }
        }
        if (isKept) {
            synchronized(upload) { upload.info = upload.info.copy(uri = null) }
            kept.release(id, uri.toString())
        }
        return copied
    }

    /** Fills in what's known of [file] before it's read, and returns how big it's said to be, or -1. */
    private fun describe(file: AttachedFile, uri: Uri, type: String?): Long {
        val (name, size) = nameAndSize(uri)
        file.type = type
        file.name = name?.let(::cleanName) ?: nameFor(type)
        return size
    }

    private class TooBigException(val size: Long?) : IOException()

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

    private fun open(uri: Uri): AssetFileDescriptor = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r") ?: throw FileNotFoundException()
    } catch (e: RuntimeException) {
        throw FileNotFoundException(e.javaClass.simpleName)
    }

    /**
     * Other apps can call a file anything: a path, several lines, or something that turns the text around it. Null if nothing
     * is left.
     */
    private fun cleanName(name: String): String? {
        val clean = name.substringAfterLast('/').filterNot { it.isISOControl() || it in TEXT_DIRECTIONS }.trim()
        if (clean.length <= LONGEST_NAME) return clean.ifEmpty { null }
        val ending = clean.substringAfterLast('.', "").takeIf { it.length in 1..LONGEST_ENDING }?.let { ".$it" }.orEmpty()
        return clean.take(LONGEST_NAME - ending.length) + ending
    }

    /** As browsers name pasted pictures. */
    private fun nameFor(type: String?): String {
        val extension = type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        return type.orEmpty().substringBefore('/').ifEmpty { "file" } + extension?.let { ".$it" }.orEmpty()
    }

    /**
     * Copies what [open] gives and returns its size. It stops at [limit], whatever [saidSize] was, which is -1 if unknown. With
     * less than that it fails, as a pipe also ends when Android stops the app that writes to it.
     */
    private suspend fun copy(id: String, saidSize: Long, limit: Long, open: () -> InputStream): Long {
        if (saidSize > limit) throw TooBigException(saidSize)
        val copy = kept.contentOf(id)
        var size = 0L
        try {
            Files.createDirectories(checkNotNull(copy.parentFile).toPath())
            open().use { from ->
                copy.outputStream().use { to ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = from.read(buffer)
                        if (count < 0) break
                        currentCoroutineContext().ensureActive()
                        size += count
                        if (size > limit) throw TooBigException(null)
                        to.write(buffer, 0, count)
                    }
                    to.fd.sync() // before what's kept about it says that it's whole
                }
            }
            if (size < saidSize) throw EOFException()
            return size
        } catch (e: Exception) {
            // What there is of it only takes up space.
            copy.delete()
            throw if (e is RuntimeException && e !is CancellationException) FileNotFoundException(e.javaClass.simpleName) else e
        }
    }

    /** Making a folder says so only in words. */
    private fun IOException.isFull() = (cause as? ErrnoException)?.errno == OsConstants.ENOSPC ||
        (this is FileSystemException && reason == Os.strerror(OsConstants.ENOSPC))

    /** A place for a photo about to be taken. */
    suspend fun newPhoto(): Photo = withContext(io) {
        val id = UUID.randomUUID().toString()
        val file = kept.contentOf(id)
        checkNotNull(file.parentFile).mkdirs()
        photo(id)
    }

    /** The one that [newPhoto] made as [id]. */
    fun photo(id: String) = Photo(id, FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".files", kept.contentOf(id)))

    /** The camera closed without a photo. */
    fun discard(photo: Photo) {
        appScope.launch(io) { kept.delete(photo.id, null) }
    }

    /** The file that a draft waits for as [id], to go on uploading it. One that's nowhere any more is there as failed. */
    fun find(id: String, name: String): AttachedFile {
        uploads[id]?.let { return it.file }
        val info = left.remove(id) ?: return AttachedFile(id, null, name, UploadState.Failed(UploadProblem.Unreadable))
        val link = info.url?.let { uploadedLink(info.text ?: info.name, it, info.type) }
        val state = when {
            link != null -> UploadState.Done
            info.size < 0 -> UploadState.Failed(UploadProblem.Unreadable)
            else -> UploadState.Waiting
        }
        val file = AttachedFile(id, info.type, info.name, state, link, info.text, info.isPhoto)
        uploads[id] = Upload(file, info)
        scope.launch { loadThumbnail(file, info) }
        return file
    }

    /** Uploads [file], or goes on with that. [limit] is the most bytes it can have. */
    fun start(file: AttachedFile, limit: Long) {
        if (!scope.isActive) return
        val upload = file.id?.let(uploads::get)
        if (upload == null) {
            // It was given up already.
            if (file.link == null) file.state = UploadState.Failed(UploadProblem.Unreadable)
            return
        }
        upload.isInText = true
        upload.isForgotten = false
        if (file.link != null || upload.job?.isActive == true) return
        val reading = upload.reading?.takeIf { it.isActive }
        if (reading == null && !upload.isRead) {
            // Trying again can't help.
            if (file.state !is UploadState.Failed) file.state = UploadState.Failed(UploadProblem.Unreadable)
            return
        }
        file.state = UploadState.Waiting
        upload.job = scope.launch {
            reading?.join()
            if (!upload.isRead) return@launch
            turns.withPermit {
                file.state = UploadState.Running(0f)
                file.state = try {
                    if (upload.info.size > limit) {
                        UploadState.Failed(UploadProblem.TooBig(upload.info.size))
                    } else {
                        send(upload, api)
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
        _underWay.update { it + 1 }
        upload.job?.invokeOnCompletion { _underWay.update { it - 1 } }
    }

    /** The file left the message, for now or for good. */
    fun pause(file: AttachedFile) {
        val upload = file.id?.let(uploads::get) ?: return
        upload.job?.cancel()
        upload.job = null
        upload.isInText = false
        if (file.link == null && (upload.isRead || upload.reading?.isActive == true)) file.state = UploadState.Waiting
    }

    fun pause(id: String) {
        uploads[id]?.file?.let(::pause)
    }

    /** The file doesn't come back to the message. */
    fun forget(file: AttachedFile) {
        if (file.link == null) file.id?.let(::forget)
    }

    fun forget(id: String) {
        val upload = uploads[id]
        if (upload != null) {
            pause(upload.file)
            if (clip?.files?.values?.contains(upload.file) == true) {
                upload.isForgotten = true
                return
            }
            uploads -= id
        }
        val info = upload?.info ?: left.remove(id) ?: return
        appScope.launch(io) {
            upload?.reading?.cancelAndJoin()
            // As it is once nothing changes it any more.
            val last = upload?.info ?: info
            kept.delete(id, last)
            if (last.upload != null && last.url == null) cancel(api, last.upload)
        }
    }

    private suspend fun cancel(api: ZulipApi, path: String) {
        try {
            api.cancelUpload(path)
        } catch (_: IOException) {
            // The server drops unfinished uploads itself after a while.
        }
    }

    /** Keeps [files] for pasting, in place of those before, and returns the clip's ID. */
    fun keepClip(text: String, files: Map<Char, AttachedFile>): String =
        Clip(UUID.randomUUID().toString(), text, files).also(::replaceClip).id

    /** Something else was copied. */
    fun dropClip() = replaceClip(null)

    private fun replaceClip(new: Clip?) {
        val old = clip
        clip = new
        for (file in old?.files?.values.orEmpty()) if (file.id?.let(uploads::get)?.isForgotten == true) forget(file)
    }

    fun findClip(id: String?): Clip? = clip?.takeIf { it.id == id }

    /** Whether [file] can go into a text: it's in no other one, as only one can wait for it. */
    fun isFree(file: AttachedFile): Boolean = file.link != null || file.id?.let(uploads::get)?.isInText == false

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
                kept.deleteContent(id, upload.info)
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

    private fun openAt(id: String, info: UploadInfo, from: Long): InputStream {
        val stream = kept.open(id, info)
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
    private suspend fun loadThumbnail(file: AttachedFile, info: UploadInfo) {
        val data: Any = when {
            !file.isPicture -> return
            info.url != null -> return
            info.uri != null -> info.uri.toUri()
            else -> kept.contentOf(checkNotNull(file.id))
        }
        val request = ImageRequest.Builder(context).data(data).size(THUMBNAIL_SIZE).allowHardware(false).crossfade(false).build()
        val bitmap = SingletonImageLoader.get(context).execute(request).image?.toBitmap() ?: return
        file.thumbnail = bitmap.asImageBitmap()
    }

    private fun change(upload: Upload, id: String, change: (UploadInfo) -> UploadInfo) {
        synchronized(upload) { upload.info = change(upload.info) }
        // As it is by then, as these may run in another order.
        appScope.launch(io) { synchronized(upload) { if (uploads[id] === upload) kept.saveInfo(id, upload.info) } }
    }

    companion object {
        /** Where they're kept. [FileProvider] gives cameras access to the same one (file_paths.xml). */
        fun folder(context: Context) = File(context.filesDir, "uploads")

        /** Deletes all of [account], whose drafts are gone. */
        fun deleteAll(context: Context, account: AccountKey) {
            val kept = UploadFolders(context)
            for (folder in kept.all()) {
                kept.readInfo(folder.name)?.takeIf { it.account == account.name }?.let {
                    kept.delete(folder.name, it)
                    if (folder.exists()) throw IOException("An upload can't be deleted")
                }
            }
        }

        /** Those of [ids] that are here and belong to the account named [account]. */
        internal fun toExport(context: Context, account: String, ids: Set<String>): List<ExportedUpload> {
            val kept = UploadFolders(context)
            return ids.mapNotNull { id ->
                val info = kept.readInfo(id)?.takeIf { it.account == account && it.size >= 0 } ?: return@mapNotNull null
                ExportedUpload(id, account, info.name, info.type, info.size, info.text, info.url, info.isPhoto)
            }
        }

        /** The content of the file [id], or null if the server has it already. */
        internal fun openToExport(context: Context, id: String): InputStream? {
            val kept = UploadFolders(context)
            val info = kept.readInfo(id)?.takeIf { it.url == null } ?: return null
            return kept.open(id, info)
        }

        /** Whether [id] is one that a file can have here. */
        internal fun isId(id: String) = ID.matches(id)

        /** Where the content of the file [id] is in [folder]. */
        internal fun contentIn(folder: File, id: String) = File(File(folder, id), "content")

        /** Adds [upload] to [folder], where its content is already, unless the server has that. */
        internal fun restore(folder: File, upload: ExportedUpload) {
            val info = with(upload) { UploadInfo(account, name, type, size, text = text, url = url, isPhoto = isPhoto) }
            infoIn(folder, upload.id).replaceWith(UPLOAD_JSON.encodeToString(info))
        }

        internal fun infoIn(folder: File, id: String) = File(File(folder, id), "info.json")

        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        private const val HOUR = 3_600_000L
        private const val THUMBNAIL_SIZE = 144
        private const val LONGEST_NAME = 200
        private const val LONGEST_ENDING = 10

        /** Marks that change which way the text after them runs. */
        private val TEXT_DIRECTIONS = setOf('\u200E', '\u200F', '\u061C') + ('\u202A'..'\u202E') + ('\u2066'..'\u2069')

        private val PHOTO_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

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

        /** A draft's [text] for copying: only one message can wait for a file. */
        fun withoutPending(text: String): String = PENDING.replace(text, "")
    }
}
