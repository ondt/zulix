package dev.ondt.zulix.ui.emoji

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.canAddEmoji
import dev.ondt.zulix.core.session.canDeactivate
import dev.ondt.zulix.data.EmojiImages
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.ButtonsContentPadding
import dev.ondt.zulix.ui.components.EmojiImage
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.GroupHeading
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.NoMatches
import dev.ondt.zulix.ui.components.Question
import dev.ondt.zulix.ui.components.QuestionDialog
import dev.ondt.zulix.ui.components.animatedRow
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.groupItems
import dev.ondt.zulix.ui.compose.folded
import dev.ondt.zulix.ui.home.CreateButton
import dev.ondt.zulix.ui.home.FilteredPage
import dev.ondt.zulix.ui.home.ListFilter
import dev.ondt.zulix.ui.newconversation.Choice
import dev.ondt.zulix.ui.newconversation.filterWords
import dev.ondt.zulix.ui.newconversation.matches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The custom emoji of the organization (the web app's settings_emoji.ts), and takes away those you may. */
@HiltViewModel
class CustomEmojiViewModel @Inject constructor(shown: ShownLogin, private val unseenFailures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val filter = ListFilter()

    /** By name, with what the filter finds them by: that and who added them. Sorting many takes too long for a frame. */
    val emoji: StateFlow<List<Choice<CustomEmoji>>> = realm
        .distinctUntilChanged { old, new -> old?.customEmoji === new?.customEmoji && old?.users === new?.users }
        .map { it.choices() }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, realm.value.choices())

    /** The names of the standard emoji, once they're there. */
    var standardNames by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The names of those that the server is asked to deactivate, until it has answered. */
    var deactivating by mutableStateOf<Set<String>>(emptySet())
        private set

    init {
        viewModelScope.launch { session.standardEmojiNamesOrNull()?.let { standardNames = it } }
    }

    /** The list changes once the server says so in an event, so only a failure has to be told. */
    fun deactivate(name: String) {
        if (name in deactivating) return
        deactivating += name
        val request = unseenFailures.request(viewModelScope, session, R.string.unseen_deactivate_emoji)
        request.close()
        request.start {
            try {
                session.api.deactivateCustomEmoji(name)
            } finally {
                deactivating -= name
            }
        }
    }
}

private fun RealmState?.choices(): List<Choice<CustomEmoji>> {
    if (this == null) return emptyList()
    return customEmoji.values.filter { it.isActive }.sortedBy { it.name }.map {
        val author = it.authorId?.let(users::get)?.name.orEmpty()
        Choice(it, "${it.name} ${it.name.replace('_', ' ')} $author".folded())
    }
}

@Composable
fun CustomEmojiScreen(onBack: () -> Unit, onNavigate: (Screen) -> Unit, viewModel: CustomEmojiViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val filter = viewModel.filter
    val all by viewModel.emoji.collectAsStateWithLifecycle()
    val words = remember(filter.text) { filterWords(filter.text) }
    val found = remember(all, words) { all.filter { it.matches(words) }.map { it.value } }
    val (yours, others) = remember(found, realm.selfUserId) { found.partition { it.authorId == realm.selfUserId } }
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    FilteredPage(
        filter,
        stringResource(R.string.custom_emoji),
        stringResource(R.string.emoji_filter_label),
        onBack,
        action = if (realm.canAddEmoji) {
            {
                CreateButton(stringResource(R.string.custom_emoji_add), stringResource(R.string.custom_emoji_add_action)) {
                    onNavigate(Screen.AddEmoji)
                }
            }
        } else {
            null
        },
    ) {
        val row = @Composable { emoji: CustomEmoji, shapes: ListItemShapes ->
            EmojiRow(
                emoji,
                realm,
                overrides = emoji.name in viewModel.standardNames,
                shapes,
                onDeactivate = if (realm.canDeactivate(emoji)) ({ asked = emoji.name }) else null,
                isDeactivating = emoji.name in viewModel.deactivating,
            )
        }
        section(R.string.custom_emoji_yours, yours, row)
        section(R.string.custom_emoji_others, others, row)
        if (found.isEmpty()) {
            emptyItem(isAtTop = words.isNotEmpty()) {
                if (words.isEmpty()) {
                    EmptyMessage(R.drawable.ic_symbol_sentiment_satisfied, stringResource(R.string.custom_emoji_none))
                } else {
                    NoMatches()
                }
            }
        }
    }
    asked?.let { name ->
        // Someone else may have been faster.
        if (all.none { it.value.name == name }) {
            LaunchedEffect(Unit) { asked = null }
            return@let
        }
        QuestionDialog(
            Question.DEACTIVATE_EMOJI,
            stringResource(R.string.custom_emoji_deactivate_title, name),
            stringResource(R.string.custom_emoji_deactivate_action),
            onConfirm = {
                asked = null
                viewModel.deactivate(name)
            },
            onDismiss = { asked = null },
            isDestructive = true,
        ) { Text(stringResource(R.string.custom_emoji_deactivate_text)) }
    }
}

private fun LazyListScope.section(title: Int, emoji: List<CustomEmoji>, row: @Composable (CustomEmoji, ListItemShapes) -> Unit) {
    if (emoji.isEmpty()) return
    item(key = title, contentType = "heading") { GroupHeading(stringResource(title, emoji.size), Modifier.animateItem()) }
    groupItems(emoji, key = { it.id }, contentType = { "emoji" }, modifier = { animatedRow() }, row = row)
}

/** Your own say nothing about who added them, as the heading above them does. */
@Composable
private fun EmojiRow(
    emoji: CustomEmoji,
    realm: RealmState,
    overrides: Boolean,
    shapes: ListItemShapes,
    onDeactivate: (() -> Unit)?,
    isDeactivating: Boolean,
) {
    val author = when (emoji.authorId) {
        realm.selfUserId -> null
        null -> stringResource(R.string.custom_emoji_author_unknown)
        else -> stringResource(R.string.custom_emoji_author, realm.userName(emoji.authorId!!))
    }
    val details = listOfNotNull(author, if (overrides) stringResource(R.string.custom_emoji_overrides) else null)
        .takeIf { it.isNotEmpty() }?.joinToString("\n")
    val beside = if (onDeactivate == null) PaddingValues() else ButtonsContentPadding
    GroupRow(
        shapes = shapes,
        lead = { ListedEmoji(emoji) },
        below = details?.let { { Text(it, Modifier.padding(bottom = beside.calculateBottomPadding())) } },
        buttons = onDeactivate?.let {
            {
                AppIconButton(
                    R.drawable.ic_symbol_close,
                    stringResource(R.string.custom_emoji_deactivate, emoji.name),
                    it,
                    enabled = !isDeactivating,
                )
            }
        },
    ) {
        Text(
            emoji.name,
            Modifier.padding(
                top = beside.calculateTopPadding(),
                bottom = if (details == null) beside.calculateBottomPadding() else 0.dp,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ListedEmoji(emoji: CustomEmoji) {
    val url = absoluteUrl(emoji.url)
    val size = EmojiImages.PICKER_DP.dp
    EmojiImage(remember(url) { listOf(url) }, size, Modifier.size(size), isCustom = true)
}
