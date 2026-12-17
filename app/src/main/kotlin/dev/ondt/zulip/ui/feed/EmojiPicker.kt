package dev.ondt.zulip.ui.feed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.ondt.zulip.R
import dev.ondt.zulip.core.api.ZulipException
import dev.ondt.zulip.core.model.Emoji
import dev.ondt.zulip.core.model.EmojiChoice
import dev.ondt.zulip.core.model.search
import dev.ondt.zulip.core.session.RealmState
import dev.ondt.zulip.ui.components.AppIcon
import dev.ondt.zulip.ui.components.EmptyState
import dev.ondt.zulip.ui.components.errorMessage
import dev.ondt.zulip.ui.theme.ZulipTheme
import kotlinx.coroutines.launch
import java.io.IOException

private sealed interface Choices {
    data object Loading : Choices
    data class Loaded(val all: List<EmojiChoice>) : Choices
    data class Failed(val error: Throwable) : Choices
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPickerSheet(realm: RealmState, load: suspend () -> List<EmojiChoice>, onPick: (Emoji) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismiss, sheetState = sheet, containerColor = ZulipTheme.colors.navigation) {
        EmojiPicker(realm, load) { emoji ->
            onPick(emoji)
            scope.launch { sheet.hide(); onDismiss() }
        }
    }
}

@Composable
private fun EmojiPicker(realm: RealmState, load: suspend () -> List<EmojiChoice>, onPick: (Emoji) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val choices by produceState<Choices>(Choices.Loading, attempt) {
        value = Choices.Loading
        value = try {
            Choices.Loaded(load())
        } catch (e: IOException) {
            Choices.Failed(e)
        } catch (e: ZulipException) {
            Choices.Failed(e)
        }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.8f)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text(stringResource(R.string.emoji_search)) },
            leadingIcon = { AppIcon(R.drawable.ic_search) }, singleLine = true)
        when (val current = choices) {
            Choices.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Choices.Failed -> EmptyState(R.drawable.ic_exclamation_circle, errorMessage(current.error), Modifier.weight(1f),
                action = stringResource(R.string.retry), onAction = { attempt++ })
            is Choices.Loaded -> {
                val found = remember(current, query) { current.all.search(query) }
                if (found.isEmpty()) EmptyState(R.drawable.ic_search, stringResource(R.string.no_matches), Modifier.weight(1f))
                else EmojiGrid(found, realm, onPick, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun EmojiGrid(choices: List<EmojiChoice>, realm: RealmState, onPick: (Emoji) -> Unit, modifier: Modifier) {
    val grid = rememberLazyGridState()
    LaunchedEffect(choices) { grid.scrollToItem(0) }
    LazyVerticalGrid(GridCells.Adaptive(48.dp), modifier.fillMaxWidth(), grid, PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        items(choices, key = { "${it.emoji.type}${it.emoji.code}" }) { choice -> EmojiButton(choice.emoji, realm, onClick = { onPick(choice.emoji) }) }
    }
}

@Composable
fun EmojiButton(emoji: Emoji, realm: RealmState, onClick: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = emoji.name },
    contentAlignment = Alignment.Center,
) { EmojiView(emoji, realm.emojiUrl(emoji), 28.dp) }
