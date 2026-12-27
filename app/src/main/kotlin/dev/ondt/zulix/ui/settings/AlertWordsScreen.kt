package dev.ondt.zulix.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.UnseenFailures
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.components.EmptyMessage
import dev.ondt.zulix.ui.components.FormField
import dev.ondt.zulix.ui.components.GroupMargin
import dev.ondt.zulix.ui.components.GroupNote
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.MainButton
import dev.ondt.zulix.ui.components.ServerRequest
import dev.ondt.zulix.ui.components.emptyItem
import dev.ondt.zulix.ui.components.errorMessage
import dev.ondt.zulix.ui.components.groupItems
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** The server's limit (AlertWord.MAX_LENGTH). */
private const val MAX_WORD_LENGTH = 100

@HiltViewModel
class AlertWordsViewModel @Inject constructor(shown: ShownLogin, failures: UnseenFailures) : ViewModel() {
    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state
    val adding = failures.request(viewModelScope, session, R.string.unseen_alert_word)
    val removing = failures.request(viewModelScope, session, R.string.unseen_alert_word_remove)

    /** The one being removed, and until the event that says so. */
    var removed by mutableStateOf<String?>(null)
        private set

    fun add(word: String) = adding.start { session.api.addAlertWord(word) }

    fun remove(word: String) {
        if (removing.isRunning) return
        removed = word
        removing.reset()
        removing.start { session.api.removeAlertWord(word) }
    }
}

/** Words that notify you as if you were mentioned, wherever someone writes them. */
@Composable
fun AlertWordsScreen(onBack: () -> Unit, viewModel: AlertWordsViewModel = hiltViewModel()) {
    val realm by viewModel.realm.collectAsStateWithLifecycle()
    AlertWordsContent(realm, onBack, viewModel.adding, viewModel.removing, viewModel.removed, viewModel::add, viewModel::remove)
}

@Composable
fun AlertWordsContent(
    realm: RealmState?,
    onBack: () -> Unit,
    adding: ServerRequest,
    removing: ServerRequest,
    removed: String?,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val field = rememberTextFieldState()
    val word = field.text.trim().toString()
    val words = remember(realm?.alertWords) { realm?.alertWords.orEmpty().sortedWith(String.CASE_INSENSITIVE_ORDER) }
    val isKnown = remember(words, word) { words.any { it.equals(word, ignoreCase = true) } }
    val canAdd = realm != null && word.isNotEmpty() && !isKnown
    LaunchedEffect(adding.isDone) {
        if (adding.isDone) {
            field.clearText()
            adding.reset()
        }
    }
    ListPage(stringResource(R.string.alert_words), onBack) {
        item(key = "note") { GroupNote(stringResource(R.string.alert_words_note)) }
        item(key = "add") {
            Row(
                Modifier.fillMaxWidth().padding(start = GroupMargin, end = GroupMargin, bottom = GroupMargin),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                FormField(
                    field,
                    stringResource(R.string.alert_words_new),
                    Modifier.weight(1f),
                    enabled = !adding.isRunning,
                    isError = isKnown && !adding.isRunning,
                    inputTransformation = InputTransformation.maxLength(MAX_WORD_LENGTH),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, imeAction = ImeAction.Done),
                    onKeyboardAction = { if (canAdd) onAdd(word) },
                )
                MainButton(stringResource(R.string.alert_words_add), { onAdd(word) }, enabled = canAdd, isBusy = adding.isRunning)
            }
        }
        val problem = adding.error ?: removing.error
        // The event with the new word may come before the answer that empties the field.
        if (isKnown && !adding.isRunning) {
            item(key = "known") { GroupNote(stringResource(R.string.alert_words_known), color = MaterialTheme.colorScheme.error) }
        }
        if (problem != null) item(key = "problem") { ChangeError(problem) }
        groupItems(words, key = { it }, contentType = { "word" }, modifier = { Modifier.animateItem() }) { shown, shapes ->
            GroupRow(
                shown,
                shapes = shapes,
                buttons = {
                    AppIconButton(
                        R.drawable.ic_symbol_delete,
                        stringResource(R.string.alert_words_remove, shown),
                        { onRemove(shown) },
                        enabled = !(removing.isRunning && removed == shown),
                    )
                },
            )
        }
        if (realm != null && words.isEmpty()) {
            emptyItem { EmptyMessage(R.drawable.ic_symbol_campaign, stringResource(R.string.alert_words_none)) }
        }
    }
}
