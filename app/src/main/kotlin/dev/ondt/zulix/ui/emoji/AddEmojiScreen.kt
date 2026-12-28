package dev.ondt.zulix.ui.emoji

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.model.EmojiNameProblem
import dev.ondt.zulix.core.model.emojiNameOf
import dev.ondt.zulix.core.model.emojiNameProblem
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.session.canAddEmoji
import dev.ondt.zulix.core.session.canOverrideEmoji
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ButtonsContentPadding
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.FormPage
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.RequestError
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.settings.rememberPicturePicker
import dev.ondt.zulix.ui.whocan.rememberOpeningFocus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** Null if they aren't there yet and the server can't be asked. */
internal suspend fun ZulipSession.standardEmojiNamesOrNull(): Set<String>? = try {
    standardEmojiNames()
} catch (_: IOException) {
    null
} catch (_: ZulipException) {
    null
}

@HiltViewModel
class AddEmojiViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val saved: SavedStateHandle,
    shown: ShownLogin,
    failures: UnseenFailures,
) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val adding = failures.request(viewModelScope, session, R.string.unseen_add_emoji)

    /** Null until they're there. */
    var standardNames by mutableStateOf<Set<String>?>(null)
        private set

    var picture by mutableStateOf<NewEmojiPicture?>(null)
        private set
    var pictureProblem by mutableStateOf<PictureProblem?>(null)
        private set

    /** From 0 to 1. */
    var sent by mutableStateOf(0f)
        private set
    var isAdded by mutableStateOf(false)
        private set

    /** The name is a standard emoji's, and you may override that. */
    var asksToOverride by mutableStateOf(false)
        private set
    private var reading: Job? = null

    init {
        viewModelScope.launch { standardNames = session.standardEmojiNamesOrNull() }
        saved.get<String>(PICTURE)?.let { choose(it.toUri()) }
    }

    fun choose(uri: Uri) {
        saved[PICTURE] = uri.toString()
        pictureProblem = null
        reading?.cancel()
        reading = viewModelScope.launch {
            try {
                picture = readEmojiPicture(context, uri)
            } catch (e: PictureProblemException) {
                saved[PICTURE] = null
                pictureProblem = e.problem
            }
        }
    }

    fun removePicture() {
        reading?.cancel()
        saved[PICTURE] = null
        picture = null
        pictureProblem = null
        adding.reset()
    }

    fun add(name: String, overrides: Boolean = false) {
        val picture = picture?.picture ?: return
        asksToOverride = false
        adding.reset()
        sent = 0f
        adding.start {
            val names = standardNames ?: session.standardEmojiNames().also { standardNames = it }
            if (name in names && !overrides) {
                // Without the right to do so, the field says that.
                asksToOverride = session.state.value?.canOverrideEmoji == true
                return@start
            }
            session.api.addCustomEmoji(name, picture) { sent = it }
            isAdded = true
        }
    }

    fun dismissOverride() {
        asksToOverride = false
    }

    private companion object {
        const val PICTURE = "picture"
    }
}

/** The form for a new custom emoji (the web app's add_emoji.hbs). */
@Composable
fun AddEmojiScreen(onClose: () -> Unit, viewModel: AddEmojiViewModel = hiltViewModel()) {
    val adding = viewModel.adding
    LaunchedEffect(adding.isDone) {
        if (!adding.isDone) return@LaunchedEffect
        if (viewModel.isAdded) onClose() else adding.reset()
    }
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val isBusy = adding.isRunning || viewModel.isAdded
    if (!realm.canAddEmoji && !isBusy) {
        // From a link, or the permission was taken away.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val field = rememberTextFieldState()
    val name = emojiNameOf(field.text.toString())
    val focus = rememberOpeningFocus()
    val focusManager = LocalFocusManager.current
    var hasTried by rememberSaveable { mutableStateOf(false) }
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    val picture = viewModel.picture
    // While it's being added, leaving doesn't stop that.
    val asksFirst = (name.isNotEmpty() || picture != null) && !isBusy
    BackHandler(asksFirst) { asksToLeave = true }
    // By the time it's there, this one has the name.
    val problem = if (isBusy) null else nameProblem(name, realm, viewModel.standardNames, hasTried)
    FormPage(
        title = stringResource(R.string.custom_emoji_add),
        action = stringResource(R.string.custom_emoji_add_action),
        canConfirm = !isBusy,
        isBusy = isBusy,
        error = adding.error?.let { AnnotatedString(errorMessage(it)) },
        onConfirm = {
            hasTried = true
            if (nameProblem(name, realm, viewModel.standardNames, hasTried = true) != null) {
                focus.requestFocus()
            } else {
                focusManager.clearFocus()
                viewModel.add(name)
            }
        },
        onClose = { if (asksFirst) asksToLeave = true else onClose() },
    ) {
        FormField(
            field,
            stringResource(R.string.custom_emoji_name),
            Modifier.fillMaxWidth().padding(horizontal = GroupMargin).focusRequester(focus),
            enabled = !isBusy,
            supportingText = problem?.let { { RequestError(stringResource(it)) } },
            isError = problem != null,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        )
        Column {
            GroupHeading(stringResource(R.string.custom_emoji_picture))
            if (picture == null) {
                PictureChoice(viewModel, isMissing = hasTried)
            } else {
                ChosenPicture(picture, viewModel, isBusy)
            }
        }
    }
    if (viewModel.asksToOverride && !adding.isRunning) {
        QuestionDialog(
            Question.OVERRIDE_EMOJI,
            stringResource(R.string.custom_emoji_override_title),
            stringResource(R.string.custom_emoji_override_action),
            onConfirm = { viewModel.add(name, overrides = true) },
            onDismiss = viewModel::dismissOverride,
        ) { Text(stringResource(R.string.custom_emoji_override_text, name)) }
    }
    if (asksToLeave) {
        QuestionDialog(
            Question.DISCARD_EMOJI,
            stringResource(R.string.custom_emoji_discard),
            stringResource(R.string.discard),
            onConfirm = {
                asksToLeave = false
                onClose()
            },
            onDismiss = { asksToLeave = false },
            isDestructive = true,
        )
    }
}

/** What's wrong with [name], by the web app's and the server's rules. What isn't wrong until it's finished shows once you [hasTried]. */
@StringRes
private fun nameProblem(name: String, realm: RealmState, standardNames: Set<String>?, hasTried: Boolean): Int? =
    when (emojiNameProblem(name)) {
        EmojiNameProblem.MISSING -> R.string.custom_emoji_name_missing.takeIf { hasTried }

        EmojiNameProblem.CHARACTERS -> R.string.custom_emoji_name_characters

        EmojiNameProblem.END -> R.string.custom_emoji_name_end.takeIf { hasTried }

        null -> when {
            realm.customEmoji.values.any { it.isActive && it.name == name } -> R.string.custom_emoji_name_taken
            !realm.canOverrideEmoji && name in standardNames.orEmpty() -> R.string.custom_emoji_name_default
            else -> null
        }
    }

@Composable
private fun PictureChoice(viewModel: AddEmojiViewModel, isMissing: Boolean) {
    val photos = rememberPicturePicker(viewModel::choose)
    val files = rememberEmojiFilePicker(viewModel::choose)
    Group {
        GroupRow(stringResource(R.string.tool_photos), icon = R.drawable.ic_symbol_image, onClick = photos)
        GroupRow(stringResource(R.string.tool_files), icon = R.drawable.ic_symbol_attach_file, onClick = files)
    }
    val problem = when (viewModel.pictureProblem) {
        PictureProblem.TOO_BIG -> stringResource(R.string.custom_emoji_picture_too_big, MAX_EMOJI_MB)
        PictureProblem.TYPE -> stringResource(R.string.custom_emoji_picture_type)
        PictureProblem.UNREADABLE -> stringResource(R.string.profile_picture_unreadable)
        null -> if (isMissing) stringResource(R.string.custom_emoji_picture_missing) else null
    }
    if (problem == null) {
        GroupNote(stringResource(R.string.custom_emoji_picture_limits, MAX_EMOJI_MB))
    } else {
        GroupNote(problem, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error)
    }
}

/** The cross takes the image away, or stops its upload. */
@Composable
private fun ChosenPicture(picture: NewEmojiPicture, viewModel: AddEmojiViewModel, isBusy: Boolean) = Group {
    val type = EMOJI_TYPES.getValue(picture.picture.type)
    val size = Formatter.formatShortFileSize(LocalContext.current, picture.picture.bytes.size.toLong())
    val details = if (isBusy) stringResource(R.string.file_uploading, (viewModel.sent * 100).toInt()) else size
    GroupRow(
        lead = { ChosenEmoji(picture) },
        below = { Text(details, Modifier.padding(bottom = ButtonsContentPadding.calculateBottomPadding())) },
        buttons = {
            AppIconButton(
                R.drawable.ic_symbol_close,
                stringResource(if (isBusy) R.string.custom_emoji_cancel_upload else R.string.custom_emoji_picture_remove),
                { if (isBusy) viewModel.adding.cancel() else viewModel.removePicture() },
                enabled = !viewModel.isAdded,
            )
        },
    ) {
        // Not the file's name, which from the photo picker is only a number.
        Text(
            if (picture.isAnimated) stringResource(R.string.custom_emoji_picture_animated, type) else type,
            Modifier.padding(top = ButtonsContentPadding.calculateTopPadding()),
        )
    }
}

/** The server crops a still image to its middle square, and fits an animated one into a square. */
@Composable
private fun ChosenEmoji(picture: NewEmojiPicture) = AsyncImage(
    picture.picture.bytes,
    contentDescription = null,
    Modifier.size(EmojiImages.PICKER_DP.dp),
    contentScale = if (picture.isAnimated) ContentScale.Fit else ContentScale.Crop,
)
