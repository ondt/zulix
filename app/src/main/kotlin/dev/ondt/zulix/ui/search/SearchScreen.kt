package dev.ondt.zulix.ui.search

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Narrow
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.SessionManager
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.EmptyState
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.home.annotatedStringResource
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.home.searchDirectNames
import dev.ondt.zulix.ui.theme.ZulixTheme
import javax.inject.Inject

/*
 * One rule across the app: the magnifying glass always means "search all messages", and the
 * funnel (ic_filter_alt) means "narrow the list you're on". So every home tab's top bar has
 * the same magnifier in the same place, first before the tab's own actions, and a conversation's
 * or channel's top bar has it too, opening the same search with the conversation or channel as a
 * removable chip. Fields that only narrow the list on screen (Recent's "Find a conversation", the
 * recipient picker, the emoji picker) use the funnel instead.
 */

/** The top bar button that opens message search, [scope]d to a conversation or channel or not at all. */
@Composable
fun SearchMessagesButton(onClick: () -> Unit) = AppIconButton(R.drawable.ic_search, stringResource(R.string.search_messages), onClick)

/** What a feed's search button starts with: the conversation or channel, or everything for the other feeds. */
val Narrow.searchScope: Narrow?
    get() = when (this) {
        is Narrow.InConversation, is Narrow.InChannel -> this
        else -> null
    }

@HiltViewModel
class SearchViewModel @Inject constructor(sessions: SessionManager) : ViewModel() {
    val realm = sessions.requireLogin().session.state
}

@Composable
fun SearchScreen(scope: Narrow?, onBack: () -> Unit, viewModel: SearchViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    SearchContent(scope, realm, onBack)
}

/**
 * Message search, for now without results: what you type is kept but nothing is searched yet.
 * The real search goes in under the field, where the empty state is.
 *
 * Material 3's full-screen search view: a 72dp header with the back arrow and the field, a
 * divider, then suggestions. Material has the view grow out of a search bar; opened from an icon
 * in a top bar it comes in as any other screen does, with the shared axis of [dev.ondt.zulix.ui.ScreenMotion].
 */
@Composable
fun SearchContent(initialScope: Narrow?, realm: RealmState?, onBack: () -> Unit) {
    val query = rememberTextFieldState()
    // Removing the chip widens the search to every message, and it stays that way.
    var isScoped by rememberSaveable { mutableStateOf(initialScope != null) }
    val scope = initialScope?.takeIf { isScoped }
    val colors = ZulixTheme.colors
    Scaffold(
        topBar = { SearchHeader(query, onBack) },
        containerColor = colors.navigation,
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
            if (scope != null) {
                if (realm != null) ScopeChip(scope, realm, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { isScoped = false }
                ScopeLine(stringResource(scope.onlyThis))
            } else {
                ScopeLine(stringResource(R.string.search_scope_all))
                NarrowingChips()
            }
            EmptyState(R.drawable.ic_search, stringResource(R.string.search_coming_soon), Modifier.weight(1f))
        }
    }
}

@Composable
private fun SearchHeader(query: TextFieldState, onBack: () -> Unit) {
    val colors = ZulixTheme.colors
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    Column(Modifier.background(colors.navigation).windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack)
            val style = MaterialTheme.typography.bodyLarge.copy(color = colors.text)
            val hint = stringResource(R.string.search_messages)
            BasicTextField(
                query,
                Modifier.weight(1f).padding(start = 4.dp, end = 4.dp).focusRequester(focus),
                textStyle = style,
                cursorBrush = SolidColor(colors.brandText),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                // Nothing to search with yet: the keyboard only goes away, so the empty state shows.
                onKeyboardAction = { focusManager.clearFocus() },
                decorator = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.text.isEmpty()) {
                            Text(
                                hint,
                                style = style,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                },
            )
            if (query.text.isNotEmpty()) {
                AppIconButton(
                    R.drawable.ic_close,
                    stringResource(R.string.search_clear),
                    { query.clearText() },
                    tint = colors.textMuted,
                )
            }
        }
        HorizontalDivider(color = colors.divider)
    }
}

@Composable
private fun ScopeLine(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = ZulixTheme.colors.textMuted,
)

/** "in #general › topic", "in #general" or "with Alice": tapping it, or its cross, searches everything instead. */
@Composable
private fun ScopeChip(scope: Narrow, realm: RealmState, modifier: Modifier, onRemove: () -> Unit) {
    val colors = ZulixTheme.colors
    val label = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)
    InputChip(
        selected = true,
        onClick = onRemove,
        modifier = modifier.widthIn(max = 600.dp),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val conversation = (scope as? Narrow.InConversation)?.conversation
                val channelId = (conversation as? Conversation.Topic)?.channelId ?: (scope as? Narrow.InChannel)?.channelId
                if (conversation is Conversation.Direct) {
                    Text(
                        if (conversation.otherUserIds.isEmpty()) {
                            AnnotatedString(stringResource(R.string.search_with_yourself))
                        } else {
                            annotatedStringResource(R.string.search_with, searchDirectNames(conversation, realm))
                        },
                        style = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (channelId != null) {
                    val channel = realm.channels[channelId]
                    Text(stringResource(R.string.search_in), style = label, color = colors.textMuted)
                    ChannelIcon(channel, Modifier.padding(start = 4.dp, end = 2.dp), size = 14.dp)
                    Text(
                        channel?.name ?: stringResource(R.string.unknown_channel),
                        Modifier.weight(1f, fill = false),
                        style = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (conversation is Conversation.Topic) {
                        AppIcon(R.drawable.ic_chevron_right, Modifier.padding(horizontal = 2.dp), size = 14.dp, tint = colors.textMuted)
                        Text(
                            topicNameText(conversation.topic, realm),
                            Modifier.weight(1f, fill = false),
                            style = label,
                            fontStyle = conversation.nameStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        trailingIcon = {
            AppIcon(
                R.drawable.ic_close,
                size = InputChipDefaults.IconSize,
                contentDescription = stringResource(R.string.search_remove_scope),
            )
        },
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = colors.inputPill,
            selectedLabelColor = colors.text,
            selectedTrailingIconColor = colors.text,
        ),
    )
}

/** Ways to narrow a search, as on desktop's search pills. Shown so the screen's shape is clear, but not working yet. */
@Composable
private fun NarrowingChips() = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    NarrowingChip(R.string.search_from, R.drawable.ic_user)
    NarrowingChip(R.string.search_in_channel, R.drawable.ic_hashtag)
    NarrowingChip(R.string.search_has_link, R.drawable.ic_link_alt)
    NarrowingChip(R.string.search_starred, R.drawable.ic_star)
}

@Composable
private fun NarrowingChip(@StringRes label: Int, @DrawableRes icon: Int) = FilterChip(
    selected = false,
    onClick = {},
    enabled = false,
    label = { Text(stringResource(label), style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp)) },
    leadingIcon = { AppIcon(icon, size = FilterChipDefaults.IconSize) },
)

/** The line under a scoped search's chip. */
private val Narrow.onlyThis: Int
    get() = when (this) {
        is Narrow.InChannel -> R.string.search_scope_channel

        is Narrow.InConversation -> when (conversation) {
            is Conversation.Topic -> R.string.search_scope_topic
            is Conversation.Direct -> R.string.search_scope_direct
        }

        else -> R.string.search_scope_all
    }
