package dev.ondt.zulix.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.theme.MessageFont
import dev.ondt.zulix.ui.theme.ZulixTheme

@Composable
fun ComposeBox(
    state: TextFieldState,
    placeholder: AnnotatedString,
    realm: RealmState,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** A message is being fetched to quote here. */
    isQuoting: Boolean = false,
    focus: FocusRequester = remember { FocusRequester() },
    /** Beside the send button: [SendOptions]. */
    options: @Composable () -> Unit = {},
) = ComposeArea(state, placeholder.text, placeholder, realm, modifier, focus = focus, header = {
    if (isQuoting) QuotingNotice()
}) { isTooLong ->
    Row {
        ComposeButton(
            onClick = {
                onSend(state.text.toString().trim())
                state.clearText()
            },
            enabled = state.text.isNotBlank() && !isTooLong,
        ) { AppIcon(R.drawable.ic_symbol_send, contentDescription = stringResource(R.string.send)) }
        options()
    }
}

/**
 * In place of the compose box where you may not post, such as in an archived channel: the web app's
 * disabled reply button, with the [reason] it gives in a tooltip. What you wrote before is still in
 * the drafts, and in the compose box once you may post again.
 */
@Composable
fun NoPostingNotice(reason: String, draftCount: Int, onViewDrafts: () -> Unit) =
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider()
        Row(
            // As tall as the compose box with a line of text.
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                reason,
                Modifier.weight(1f).padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (draftCount > 0) TextAction(stringResource(R.string.view_drafts), onViewDrafts)
        }
    }

/**
 * The menu by the send button, as the web app's on a narrow window (send_later_popover.hbs), where
 * the button for the drafts moves into it too.
 */
@Composable
fun SendOptions(draftCount: Int, canStartNew: () -> Boolean, onViewDrafts: () -> Unit, onStartNew: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        val label = stringResource(R.string.send_options)
        Box(
            // Narrower than an icon button, to leave the room to the text.
            Modifier.size(width = 28.dp, height = 44.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClickLabel = null, role = Role.Button) { isOpen = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { AppIcon(R.drawable.ic_symbol_more_vert, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        DropdownMenu(isOpen, { isOpen = false }) {
            if (canStartNew()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.draft_save_and_start_new)) },
                    leadingIcon = { AppIcon(R.drawable.ic_symbol_edit_square, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = {
                        isOpen = false
                        onStartNew()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.view_drafts)) },
                leadingIcon = { AppIcon(R.drawable.ic_symbol_edit_note, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingIcon = { UnreadCount(draftCount, description = R.plurals.drafts_for_conversation) },
                onClick = {
                    isOpen = false
                    onViewDrafts()
                },
            )
        }
    }
}

@Composable
private fun QuotingNotice() = Text(
    stringResource(R.string.quoting),
    Modifier.padding(start = 16.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

/** The square button beside the text. */
@Composable
internal fun ComposeButton(onClick: () -> Unit, enabled: Boolean, content: @Composable () -> Unit) = FilledIconButton(
    onClick = onClick,
    modifier = Modifier.size(44.dp),
    enabled = enabled,
    shape = RoundedCornerShape(6.dp),
    colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ),
    content = content,
)

/** What writing a message and editing one share: the text with its suggestions and length limit. */
@Composable
internal fun ComposeArea(
    state: TextFieldState,
    /** For TalkBack. */
    label: String,
    placeholder: AnnotatedString,
    realm: RealmState,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    focus: FocusRequester = remember { FocusRequester() },
    header: @Composable () -> Unit = {},
    button: @Composable (isTooLong: Boolean) -> Unit,
) {
    val latestRealm by rememberUpdatedState(realm)
    val query by remember { derivedStateOf { state.selection.takeIf { it.collapsed }?.let { findQuery(state.text, it.start) } } }
    val suggestions by remember { derivedStateOf { query?.let(latestRealm::suggest).orEmpty() } }
    val excess = state.text.codePointCount() - realm.maxMessageLength

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        AnimatedVisibility(suggestions.isNotEmpty() && !readOnly) {
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                HorizontalDivider()
                suggestions.forEach { suggestion ->
                    SuggestionRow(suggestion, realm) { query?.let { state.complete(it, suggestion) } }
                }
            }
        }
        HorizontalDivider()
        header()
        if (excess > 0) {
            Text(
                pluralStringResource(R.plurals.message_too_long, excess, excess),
                Modifier.padding(start = 16.dp, top = 8.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            BasicTextField(
                state = state,
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = label },
                readOnly = readOnly,
                textStyle = MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 8),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorator = { field ->
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, if (excess > 0) MaterialTheme.colorScheme.error else Color.Transparent, RoundedCornerShape(6.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (state.text.isEmpty()) {
                            Text(
                                placeholder,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MessageFont.ROBOTO.text,
                            )
                        }
                        field()
                    }
                },
            )
            button(excess > 0)
        }
    }
}

/** The server counts characters, not UTF-16 units. */
private fun CharSequence.codePointCount() = Character.codePointCount(this, 0, length)

private fun TextFieldState.complete(query: Query, suggestion: Suggestion) = edit {
    replace(query.start, query.end, suggestion.insertion)
    selection = TextRange(query.start + suggestion.insertion.length)
}

/** Adds [text] where the cursor is, with a space on either side of it where there's none (compose_ui.ts insert_syntax_and_focus). */
fun TextFieldState.insertWord(text: String) = edit {
    val before = if (selection.min > 0 && !asCharSequence()[selection.min - 1].isWhitespace()) " " else ""
    val after = if (selection.max < length && asCharSequence()[selection.max].isWhitespace()) "" else " "
    val start = selection.min
    replace(start, selection.max, before + text + after)
    // Past the space after it.
    selection = TextRange((start + before.length + text.length + 1).coerceAtMost(length))
}

/** Adds a block of text on its own lines, with the cursor after it. */
fun TextFieldState.insertBlock(block: String) = edit {
    val before = if (length > 0 && asCharSequence().last() != '\n') "\n" else ""
    append(before + block)
    selection = TextRange(length)
}

@Composable
private fun SuggestionRow(suggestion: Suggestion, realm: RealmState, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    when (suggestion) {
        is Suggestion.Person -> {
            Avatar(suggestion.user.avatarUrl?.let { absoluteUrl(it) }, 26.dp)
            // As the web app's typeahead_list_item.hbs: the status emoji, then the bot icon.
            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
                Text(suggestion.user.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                realm.statusEmojiOf(suggestion.user.id)?.let { StatusEmojiView(it) }
            }
            if (suggestion.user.isBot) AppIcon(R.drawable.ic_bot, size = 16.dp, tint = ZulixTheme.colors.botIcon)
        }

        is Suggestion.InChannel -> {
            ChannelSquare(suggestion.channel, 26.dp)
            Text(suggestion.channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
