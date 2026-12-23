package dev.ondt.zulix.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.AppMenu
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.MenuAction
import dev.ondt.zulix.ui.components.MenuGroup
import dev.ondt.zulix.ui.components.TextAction
import dev.ondt.zulix.ui.components.UnreadCount
import dev.ondt.zulix.ui.components.menuColor
import dev.ondt.zulix.ui.components.pillFieldColors
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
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
    /** At the end of the field: [SendOptions]. */
    options: (@Composable () -> Unit)? = null,
) = ComposeArea(state, placeholder.text, placeholder, realm, modifier, focus = focus, header = {
    if (isQuoting) QuotingNotice()
}, end = options) { isTooLong ->
    ComposeButton(
        onClick = {
            onSend(state.text.toString().trim())
            state.clearText()
        },
        enabled = state.text.isNotBlank() && !isTooLong,
    ) { AppIcon(R.drawable.ic_symbol_send_filled, contentDescription = stringResource(R.string.send)) }
}

/**
 * In place of the compose box where you may not post, such as in an archived channel: the web app's
 * disabled reply button, with the [reason] it gives in a tooltip. What you wrote before is still in
 * the drafts, and in the compose box once you may post again.
 */
@Composable
fun NoPostingNotice(reason: String, draftCount: Int, onViewDrafts: () -> Unit) = Row(
    // As tall as the compose box with a line of text.
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .heightIn(min = TextFieldDefaults.MinHeight + AreaPadding * 2).padding(horizontal = 16.dp),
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

/**
 * The menu by the send button, as the web app's on a narrow window (send_later_popover.hbs), where
 * the button for the drafts moves into it too.
 */
@Composable
fun SendOptions(draftCount: Int, canStartNew: () -> Boolean, onViewDrafts: () -> Unit, onStartNew: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        AppIconButton(R.drawable.ic_symbol_more_vert, stringResource(R.string.send_options), { isOpen = true })
        val startNew = MenuAction(stringResource(R.string.draft_save_and_start_new), R.drawable.ic_symbol_task, onClick = onStartNew)
        val viewDrafts = MenuAction(
            stringResource(R.string.view_drafts),
            R.drawable.ic_symbol_description,
            end = { UnreadCount(draftCount, background = menuColor, description = R.plurals.drafts_for_conversation) },
            onClick = onViewDrafts,
        )
        // Asked only once it's open.
        AppMenu(isOpen, { isOpen = false }, if (isOpen && canStartNew()) listOf(startNew, viewDrafts) else listOf(viewDrafts))
    }
}

@Composable
private fun QuotingNotice() = Text(
    stringResource(R.string.quoting),
    Modifier.padding(start = AreaTextStart, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

/** The button beside the text, in the violet of [dev.ondt.zulix.ui.components.MainButton]. */
@Composable
internal fun ComposeButton(onClick: () -> Unit, enabled: Boolean, content: @Composable () -> Unit) = FilledIconButton(
    onClick,
    IconButtonDefaults.shapes(),
    enabled = enabled,
    colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ),
    content = content,
)

/** Around the field. */
internal val AreaPadding = 8.dp

/** From the field's end to its text. */
private val TextInset = 20.dp

/** Where the text in the field starts, and what's written above and below it. */
internal val AreaTextStart = AreaPadding + TextInset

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
    /** An icon button in the field, at its end. */
    end: (@Composable () -> Unit)? = null,
    button: @Composable (isTooLong: Boolean) -> Unit,
) {
    val latestRealm by rememberUpdatedState(realm)
    val query by remember { derivedStateOf { state.selection.takeIf { it.collapsed }?.let { findQuery(state.text, it.start) } } }
    val suggestions by remember { derivedStateOf { query?.let(latestRealm::suggest).orEmpty() } }
    val excess = state.text.codePointCount() - realm.maxMessageLength

    // Kept while the list goes away.
    var shown by remember { mutableStateOf(suggestions) }
    if (suggestions.isNotEmpty()) shown = suggestions

    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        AnimatedVisibility(suggestions.isNotEmpty() && !readOnly) {
            Box(Modifier.padding(start = AreaPadding, end = AreaPadding, top = AreaPadding).heightIn(max = 220.dp)) {
                MenuGroup(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    shown.forEachIndexed { index, suggestion ->
                        SuggestionItem(suggestion, realm, MenuDefaults.itemShape(index, shown.size).shape) {
                            query?.let { state.complete(it, suggestion) }
                        }
                    }
                }
            }
        }
        header()
        Row(Modifier.padding(AreaPadding), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f)) {
                TextField(
                    state,
                    Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
                    readOnly = readOnly,
                    placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    isError = excess > 0,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 8),
                    // With one line it's a pill like the fields that find something, and it stays this round with more.
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = pillFieldColors(),
                    contentPadding = PaddingValues(TextInset, 16.dp, if (end == null) TextInset else ButtonRoom, 16.dp),
                )
                // Not the field's own trailing icon, which is in the middle of all lines instead of by the last one.
                if (end != null) Box(Modifier.align(Alignment.BottomEnd).padding(ButtonInset)) { end() }
            }
            Box(Modifier.padding(start = ButtonInset, top = ButtonInset, bottom = ButtonInset)) { button(excess > 0) }
        }
        if (excess > 0) {
            Text(
                pluralStringResource(R.plurals.message_too_long, excess, excess),
                Modifier.padding(start = AreaTextStart, end = AreaTextStart, bottom = 8.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Centers a button's 48dp in a field with one line. */
private val ButtonInset = 4.dp
private val ButtonRoom = 48.dp + ButtonInset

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
private fun SuggestionItem(suggestion: Suggestion, realm: RealmState, shape: Shape, onClick: () -> Unit) = when (suggestion) {
    is Suggestion.Person -> DropdownMenuItem(
        onClick,
        {
            // As the web app's typeahead_list_item.hbs: the status emoji, then the bot icon.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(suggestion.user.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                realm.statusEmojiOf(suggestion.user.id)?.let { StatusEmojiView(it) }
                if (suggestion.user.isBot) {
                    AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), size = 16.dp, tint = ZulixTheme.colors.botIcon)
                }
            }
        },
        shape,
        leadingIcon = { Avatar(suggestion.user.avatarUrl?.let { absoluteUrl(it) }, PictureSize) },
    )

    is Suggestion.InChannel -> DropdownMenuItem(
        onClick,
        { Text(suggestion.channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape,
        leadingIcon = { ChannelSquare(suggestion.channel, PictureSize) },
    )
}

/** Larger than a menu's icons, to tell people apart. */
private val PictureSize = 28.dp
