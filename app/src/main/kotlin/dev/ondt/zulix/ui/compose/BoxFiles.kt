package dev.ondt.zulix.ui.compose

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.nativeClipboardManager
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.HUGE_PASTE
import dev.ondt.zulix.core.compose.LONG_PASTE
import dev.ondt.zulix.core.compose.Writing
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.AttachedFile
import dev.ondt.zulix.data.FileSource
import dev.ondt.zulix.data.UploadProblem
import dev.ondt.zulix.data.UploadState
import dev.ondt.zulix.ui.ViewerImage
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.ConfirmDialog
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.content.ContentEnvironment
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The most bytes a file can have. 0 when the server doesn't take any. */
internal val RealmState.uploadLimit: Long get() = maxUploadSize * 1024L * 1024

/** Android's own screens to choose files with. [camera] is null on a phone without one. */
@Stable
internal class FilePickers(val photos: () -> Unit, val files: () -> Unit, val camera: (() -> Unit)?)

@Composable
internal fun rememberFilePickers(message: MessageText, onPicked: (List<FileSource>) -> Unit): FilePickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onPicked)
    fun add(uris: List<Uri>) {
        if (uris.isNotEmpty()) pick(uris.map(FileSource::Picked))
    }
    val photos = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { add(it) }
    val files = rememberLauncherForActivityResult(OpenMultipleDocuments()) { add(it) }
    // Android may stop Zulix while the camera is open.
    var photoId by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(TakePicture()) { isTaken ->
        val photo = photoId?.let(message.uploads::photo) ?: return@rememberLauncherForActivityResult
        photoId = null
        if (isTaken) pick(listOf(FileSource.Taken(photo))) else message.uploads.discard(photo)
    }
    val hasCamera = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    return remember(message, photos, files, camera) {
        fun open(launch: () -> Unit) = try {
            launch()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.file_no_app, Toast.LENGTH_SHORT).show()
        }
        FilePickers(
            photos = { open { photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) } },
            files = { open { files.launch(arrayOf("*/*")) } },
            camera = {
                scope.launch {
                    val photo = message.uploads.newPhoto()
                    photoId = photo.id
                    open { camera.launch(photo.uri) }
                }
                Unit
            }.takeIf { hasCamera },
        )
    }
}

/** In milliseconds. */
private const val DELETING_GOES_ON = 1000L

/** Uploads the files of [message], and tells [onRemoved] when some leave it other than by sending or for another message. */
@Composable
internal fun FollowFiles(message: MessageText, limit: Long, onRemoved: (RemovedFiles) -> Unit) {
    val tell by rememberUpdatedState(onRemoved)
    LaunchedEffect(message) {
        snapshotFlow { message.tooBig }.collect { message.dropTooBig() }
    }
    LaunchedEffect(message, limit) {
        var turn = message.turn
        var writing = message.field.writing
        var files = message.shownFiles.toMap()
        var deletedAt = 0L
        snapshotFlow { Triple(message.turn, message.field.writing, message.shownFiles.toMap()) }.collect { (newTurn, now, shown) ->
            if (now != writing) message.marked = null
            if (now.text != writing.text) message.leaveNotice(now.text)
            // Those too big say so themselves.
            val gone = (files - shown.keys).filterValues { !it.isTooBig }
            // Held down, backspace takes one after another, which come back together.
            val time = SystemClock.uptimeMillis()
            if (newTurn != turn || now.text.length > writing.text.length || time - deletedAt > DELETING_GOES_ON) message.removed = null
            if (now.text.length < writing.text.length) deletedAt = time
            if (newTurn == turn && gone.isNotEmpty()) {
                gone.values.forEach(message.uploads::pause)
                val earlier = message.removed
                val removed = RemovedFiles(earlier?.files.orEmpty() - shown.keys + gone, earlier?.before ?: writing, now.text)
                message.removed = removed
                tell(removed)
            }
            for (file in shown.values) if (file.state !is UploadState.Failed) message.uploads.start(file, limit)
            turn = newTurn
            writing = now
            files = shown
        }
    }
}

/** Scrolls to files just added to [message]. The field does that itself only while it has the focus. */
@Composable
internal fun ShowAddedFiles(message: MessageText, layout: () -> TextLayoutResult?, scroll: ScrollState) {
    val added = message.added
    LaunchedEffect(message, added) {
        if (added == 0) return@LaunchedEffect
        val result = snapshotFlow { layout()?.takeIf { it.layoutInput.text.text == message.field.text.toString() } }.filterNotNull().first()
        withFrameNanos { }
        val cursor = result.getCursorRect(message.field.selection.max)
        val top = scroll.value
        val bottom = top + scroll.viewportSize
        if (cursor.bottom > bottom) scroll.animateScrollTo(cursor.bottom.toInt() - scroll.viewportSize)
        if (cursor.top < top) scroll.animateScrollTo(cursor.top.toInt())
    }
}

/** What's pasted, dropped or comes from the keyboard: files become files, and text what the web app makes of it. */
@OptIn(ExperimentalFoundationApi::class)
internal class PasteReceiver(
    private val message: MessageText,
    private val help: WritingHelp,
    private val realm: () -> RealmState,
    private val scope: CoroutineScope,
    private val onFiles: (List<FileSource>) -> Unit,
) : ReceiveContentListener {
    override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
        val description = transferableContent.clipMetadata.clipDescription
        message.uploads.findClip(description.extras?.getString(CLIP_ID))?.let { clip ->
            message.field.write(message.field.writing.replaceSelected(message.textOf(clip)))
            return null
        }
        val canUpload = realm().uploadLimit > 0
        val files = ArrayList<FileSource>()
        val rest = transferableContent.consume { item ->
            val uri = item.uri?.takeIf { it.scheme == "content" } ?: return@consume false
            val type = if (description.mimeTypeCount == 1) description.getMimeType(0) else null
            if (canUpload) {
                files += FileSource.Pasted(uri, type, permission = transferableContent)
            } else {
                message.notice = BoxNotice.Problem(R.string.file_uploads_off)
            }
            true
        }
        if (files.isNotEmpty()) onFiles(files)
        val clip = rest?.clipEntry?.clipData ?: return rest
        val items = (0 until clip.itemCount).map(clip::getItemAt)
        val pasted = items.mapNotNull { it.text }.joinToString("\n").ifEmpty { return rest }
        val before = message.field.writing
        // The characters that stand for files mean nothing outside this box.
        val text = pasted.filter { it !in FILE_CHARACTERS }
        val html = items.singleOrNull()?.htmlText
        if (canUpload && text.length >= HUGE_PASTE) {
            message.notice = BoxNotice.HugePaste(text, html)
            return null
        }
        val conversion = PasteConversion(realm(), text, html, before, message.uploads.realmUrl)
        val isQuick = conversion.ifQuick { converted ->
            val written = message.withFiles(converted ?: text)
            offerFile(text, before, before.replaceSelected(written).text)
            // The field puts it in itself, so that it can be undone.
            help.pasting = if (written == pasted) null else pasted to written
        }
        if (isQuick) return rest
        val turn = message.turn
        scope.launch {
            val converted = conversion.await()
            if (message.turn != turn) return@launch
            val now = message.field.writing
            message.paste(converted ?: text)
            offerFile(text, now, message.field.text.toString())
        }
        return null
    }

    private fun offerFile(pasted: String, before: Writing, after: String) {
        if (realm().uploadLimit > 0 && pasted.length >= LONG_PASTE) message.notice = BoxNotice.LongPaste(pasted, before, after)
    }
}

/** What marks a clip in this app's own clipboard entries: the ID of a [dev.ondt.zulix.data.FileUploads.Clip]. */
private const val CLIP_ID = "dev.ondt.zulix.clip"

/**
 * Copies files as their Markdown, which can be pasted anywhere. It has to be an [AndroidClipboard], as selecting text
 * in a field crashes with any other kind.
 */
@SuppressLint("VisibleForTests")
internal class MessageClipboard(private val clipboard: Clipboard, private val message: MessageText) : AndroidClipboard {
    override val clipboardManager: ClipboardManager get() = clipboard.nativeClipboardManager

    override suspend fun getClipEntry(): ClipEntry? = clipboard.getClipEntry()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val clip = clipEntry?.clipData
        val text = clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
        val files = (text ?: "").mapNotNull { character -> message.file(character)?.let { character to it } }.toMap()
        // Where they're pasted, those on their way go on if they were cut here.
        val id = if (files.values.any { it.link == null }) message.uploads.keepClip(text.toString(), files) else null
        if (id == null) message.uploads.dropClip()
        val copied = if (text != null && files.isNotEmpty()) {
            val copy = ClipData.newPlainText(clip.description.label, message.copied(text))
            if (id != null) copy.description.extras = PersistableBundle().apply { putString(CLIP_ID, id) }
            copy.toClipEntry()
        } else {
            clipEntry
        }
        clipboard.setClipEntry(copied)
    }
}

/** What can be done with a file in the text. */
@Composable
internal fun FileMenu(
    message: MessageText,
    character: Char,
    file: AttachedFile,
    hasKeyboard: Boolean,
    onDescribe: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val environment = LocalContentEnvironment.current
    val up = message.moveByLine(character, up = true)
    val down = message.moveByLine(character, up = false)
    val link = file.link
    val problem = (file.state as? UploadState.Failed)?.problem
    val actions = listOfNotNull(
        link?.let {
            val icon = if (file.isPicture) R.drawable.ic_symbol_image else R.drawable.ic_symbol_open_in_new
            MenuAction(stringResource(R.string.file_view), icon) { environment.open(file, it.url) }
        },
        if (problem is UploadProblem.Request) {
            MenuAction(stringResource(R.string.retry), R.drawable.ic_symbol_refresh, onClick = onRetry)
        } else {
            null
        },
        MenuAction(
            stringResource(if (file.isPicture) R.string.file_description else R.string.file_rename),
            R.drawable.ic_symbol_edit,
            onClick = onDescribe,
        ),
        // Where a file comes first, there's no place to put the cursor above it.
        if (message.isFirst(character)) {
            MenuAction(stringResource(R.string.file_write_above), R.drawable.ic_symbol_keyboard_return) { message.writeAbove() }
        } else {
            null
        },
        up?.let { MenuAction(stringResource(R.string.file_move_up), R.drawable.ic_symbol_arrow_upward, onClick = it) },
        down?.let { MenuAction(stringResource(R.string.file_move_down), R.drawable.ic_symbol_arrow_downward, onClick = it) },
        MenuAction(
            stringResource(if (link == null && problem == null) R.string.file_cancel else R.string.file_remove),
            if (link == null && problem == null) R.drawable.ic_symbol_close else R.drawable.ic_symbol_delete,
        ) { message.remove(character) },
    )
    BoxMenu(isOpen = true, hasKeyboard, onDismiss, actions)
}

/** A menu in the message box, which leaves the keyboard open where that's possible. */
@Composable
internal fun BoxMenu(isOpen: Boolean, hasKeyboard: Boolean, onDismiss: () -> Unit, actions: List<MenuAction>, isAbove: Boolean = false) {
    // TalkBack only finds a menu that has the focus, and beside a keyboard on a phone on its side there's no room for one.
    val context = LocalContext.current
    val isShort = isShortWindow()
    val keepsKeyboard = remember(context, isShort, isOpen) {
        hasKeyboard && !isShort && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
    }
    BackHandler(isOpen && keepsKeyboard, onDismiss)
    AppMenu(isOpen, onDismiss, actions, keepsKeyboard, isAbove)
}

private fun ContentEnvironment.open(file: AttachedFile, url: String) {
    val address = absolute(url)
    when {
        file.isPicture -> onOpenInGallery(ViewerImage(address, file.label, thumbnail = absolute(thumbnailUrl(url))))
        file.type?.startsWith("video/") == true -> onOpenVideo(address, true)
        else -> onOpenLink(address)
    }
}

/** Changes what a file's link says. */
@Composable
internal fun FileNameForm(file: AttachedFile, onSave: (String) -> Unit, onDone: () -> Unit) {
    val text = rememberTextFieldState(file.label)
    val focus = remember { FocusRequester() }
    fun save() {
        if (text.text.isBlank()) return
        onSave(text.text.trim().toString())
        onDone()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val title = stringResource(if (file.isPicture) R.string.file_description else R.string.file_rename)
    ConfirmDialog(title, stringResource(R.string.save), ::save, onDone) {
        FormField(
            text,
            stringResource(if (file.isPicture) R.string.file_description_label else R.string.file_name_label),
            Modifier.fillMaxWidth().focusRequester(focus),
            keyboardOptions = KeyboardOptions(
                if (file.isPicture) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { save() },
        )
    }
}
