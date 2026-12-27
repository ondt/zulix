package dev.ondt.zulix.ui.person

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.compose.characterCount
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.UserStatus
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.components.AppBottomSheet
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ButtonsContentPadding
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.Group
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.GroupSwitch
import dev.ondt.zulix.ui.components.SheetMargin
import dev.ondt.zulix.ui.components.UnfinishedForms
import dev.ondt.zulix.ui.components.joinedShape
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.putBack
import dev.ondt.zulix.ui.components.rememberFullSheetState
import dev.ondt.zulix.ui.compose.FormButtons
import dev.ondt.zulix.ui.compose.SheetForm
import dev.ondt.zulix.ui.feed.EmojiChoices
import dev.ondt.zulix.ui.feed.EmojiPickerSheet
import dev.ondt.zulix.ui.feed.EmojiView
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The web app's suggestions (user_status_ui.ts default_status_messages_and_emoji_info). */
private val suggestions = listOf(
    R.string.status_busy to Emoji(Emoji.UNICODE, "1f6e0", "working_on_it"),
    R.string.status_meeting to Emoji(Emoji.UNICODE, "1f4c5", "calendar"),
    R.string.status_commuting to Emoji(Emoji.UNICODE, "1f68c", "bus"),
    R.string.status_sick to Emoji(Emoji.UNICODE, "1f915", "hurt"),
    R.string.status_vacationing to Emoji(Emoji.UNICODE, "1f334", "palm_tree"),
    R.string.status_remote to Emoji(Emoji.UNICODE, "1f3e0", "house"),
    R.string.status_office to Emoji(Emoji.UNICODE, "1f3e2", "office"),
)

/** Your status being changed from [old]. What was picked and typed before and left is still there. */
@Stable
class StatusForm(val old: UserStatus, val emojiChoices: EmojiChoices, forms: UnfinishedForms.OfAccount) {
    val text = TextFieldState(old.text)
    var emoji by mutableStateOf(old.emoji)

    private fun written() = listOf(text.text.toString()) + emoji.saved()
    private val unfinished = written().let { start -> forms.open("status", start) { written().takeIf { it != start } } }

    init {
        unfinished.before?.let { (text, type, code, name) ->
            this.text.putBack(text)
            emoji = if (type.isEmpty()) null else Emoji(type, code, name)
        }
    }

    val writtenText get() = text.text.trim().toString()
    val isEmpty get() = text.text.isEmpty() && emoji == null
    val isTooLong get() = writtenText.characterCount() > UserStatus.MAX_LENGTH
    val canSave get() = !isTooLong && (writtenText != old.text || emoji != old.emoji)

    fun write(text: String, emoji: Emoji?) {
        this.text.setTextAndPlaceCursorAtEnd(text)
        this.emoji = emoji
    }

    /** Once it's [isDone], saved or cancelled, what's written isn't there the next time. */
    fun close(isDone: Boolean) {
        emojiChoices.sections.close()
        if (isDone) unfinished.done() else unfinished.leave()
    }

    private companion object {
        fun Emoji?.saved() = listOf(this?.type.orEmpty(), this?.code.orEmpty(), this?.name.orEmpty())
    }
}

@HiltViewModel
class StatusViewModel @Inject constructor(shown: ShownLogin, unfinished: UnfinishedForms) : ViewModel() {
    private val login = shown.get()
    private val session = login.session
    private val forms = unfinished.of(login.account)

    /** While your status is being changed. */
    var form by mutableStateOf<StatusForm?>(null)
        private set

    fun open(realm: RealmState) {
        val old = realm.userStatus[realm.selfUserId] ?: UserStatus()
        form = StatusForm(old, EmojiChoices(session, viewModelScope), forms)
    }

    fun close(isDone: Boolean) {
        form?.close(isDone)
        form = null
    }

    /** It shows at once, and if the server refuses, a message says so. */
    fun save(form: StatusForm) {
        if (!form.canSave) return
        set(form.writtenText, form.emoji)
        close(isDone = true)
    }

    fun clear() = set("", null)

    private fun set(text: String, emoji: Emoji?) {
        viewModelScope.launch { session.setStatus(text, emoji) }
    }

    fun setInvisible(isInvisible: Boolean) {
        viewModelScope.launch { session.setPresenceShared(!isInvisible) }
    }

    override fun onCleared() {
        form?.close(isDone = false)
    }
}

/** On your own card: your status, or that you can set one. A tap opens the form for it, and the cross clears it. */
@Composable
internal fun YourStatusRow(realm: RealmState, viewModel: StatusViewModel) {
    val text = realm.statusText(realm.selfUserId)
    val emoji = realm.statusEmoji(realm.selfUserId)
    val hasStatus = text.isNotEmpty() || emoji != null
    val action = stringResource(if (hasStatus) R.string.status_edit else R.string.status_set)
    // The status itself is the row's text where there's one, and what a tap does is only said.
    val status = text.ifEmpty { stringResource(R.string.person_no_status_text) }.takeIf { hasStatus }
    // As far below the picture as the buttons on someone else's card.
    Spacer(Modifier.height(16.dp))
    Group {
        GroupRow(
            onClick = { viewModel.open(realm) },
            onClickLabel = action.takeIf { hasStatus },
            lead = { StatusEmojiOrFace(emoji, realm) },
            buttons = if (hasStatus) {
                { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.status_clear), viewModel::clear) }
            } else {
                null
            },
        ) {
            val isQuiet = hasStatus && text.isEmpty()
            Text(
                status ?: action,
                if (hasStatus) Modifier.padding(ButtonsContentPadding) else Modifier,
                color = if (isQuiet) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                fontStyle = if (isQuiet) FontStyle.Italic else null,
            )
        }
    }
    StatusSheet(realm, viewModel)
}

/** The form for your status, while it's open. */
@Composable
internal fun StatusSheet(realm: RealmState, viewModel: StatusViewModel) {
    viewModel.form?.let { StatusSheet(it, realm, onSave = { viewModel.save(it) }, viewModel::close) }
}

/** The web app's "Go invisible": others don't see when you're active, on any device of yours. */
@Composable
internal fun InvisibleSwitch(realm: RealmState, viewModel: StatusViewModel) = GroupSwitch(
    stringResource(R.string.status_invisible),
    !realm.settings.isPresenceShared,
    viewModel::setInvisible,
    summary = stringResource(R.string.status_invisible_text),
    icon = R.drawable.ic_symbol_visibility_off,
)

@Composable
internal fun StatusEmojiOrFace(emoji: Emoji?, realm: RealmState) {
    if (emoji == null) {
        AppIcon(R.drawable.ic_symbol_sentiment_satisfied)
    } else {
        EmojiView(emoji, realm, 24.dp)
    }
}

/** The form for your status, with the web app's suggestions below it. The emoji picker is the step after it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusSheet(form: StatusForm, realm: RealmState, onSave: () -> Unit, onClose: (isDone: Boolean) -> Unit) {
    val hadStatus = form.old.text.isNotEmpty() || form.old.emoji != null
    val title = stringResource(if (hadStatus) R.string.status_edit else R.string.status_set)
    var isPicking by rememberSaveable { mutableStateOf(false) }
    AppBottomSheet({ onClose(false) }, rememberFullSheetState(), title) {
        SheetForm(
            title,
            buttons = { FormButtons(stringResource(R.string.save), onSave, isEnabled = form.canSave, onCancel = { onClose(true) }) },
        ) {
            StatusFields(form, realm, onSave) { isPicking = true }
            GroupHeading(stringResource(R.string.status_suggestions), Modifier.padding(top = 8.dp))
            Group {
                suggestions.forEach { (name, emoji) ->
                    val text = stringResource(name)
                    GroupRow(onClick = { form.write(text, emoji) }, lead = { StatusEmojiOrFace(emoji, realm) }) { Text(text) }
                }
            }
        }
        if (isPicking) {
            EmojiPickerSheet(realm, setOfNotNull(form.emoji), form.emojiChoices, { form.emoji = it }, { isPicking = false }, isStep = true)
        }
    }
}

/** Emoji and text belong together, so they're joined: each has the color of a field, and small corners where they meet. */
@Composable
private fun StatusFields(form: StatusForm, realm: RealmState, onSave: () -> Unit, onPickEmoji: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = SheetMargin),
) {
    val emoji = form.emoji
    val label = stringResource(R.string.status_emoji)
    // The emoji's part is as high as the field, whatever the size of text.
    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        Surface(
            onPickEmoji,
            Modifier.width(EmojiWidth).fillMaxHeight().semantics {
                role = Role.Button
                contentDescription = if (emoji == null) label else "$label, ${emoji.name}"
            },
            shape = joinedShape(joinsStart = false, joinsEnd = true),
            color = pillFieldColor(isActive = false),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) { Box(contentAlignment = Alignment.Center) { StatusEmojiOrFace(emoji, realm) } }
        FormField(
            form.text,
            stringResource(R.string.status_text),
            Modifier.weight(1f),
            trailingIcon = if (form.isEmpty) {
                null
            } else {
                { AppIconButton(R.drawable.ic_symbol_close, stringResource(R.string.status_clear), { form.write("", null) }) }
            },
            isError = form.isTooLong,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            onKeyboardAction = { closeKeyboard -> if (form.canSave) onSave() else closeKeyboard() },
            shape = joinedShape(joinsStart = true, joinsEnd = false),
        )
    }
    // Below the pair and not the field's own, which would count as its height.
    Text(
        stringResource(R.string.status_length, form.writtenText.characterCount(), UserStatus.MAX_LENGTH),
        Modifier.padding(start = EmojiWidth + ListItemDefaults.SegmentedGap).padding(horizontal = 16.dp).padding(top = 4.dp),
        color = if (form.isTooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

private val EmojiWidth = 64.dp
