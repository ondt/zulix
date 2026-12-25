package dev.ondt.zulix.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.R
import dev.ondt.zulix.data.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The questions that "Don't ask again" turns off, each by itself. They're saved by their names. */
enum class Question(
    /**
     * Whether "Don't ask again" is ticked at first: for what's worth explaining once, not for what loses something for good
     * or reaches many people.
     */
    val isOffAtFirst: Boolean,
) {
    /** From the unread count of a topic or direct conversation, in any list. */
    MARK_CONVERSATION_READ(isOffAtFirst = true),

    /** From the unread count of a whole channel, in any list. */
    MARK_CHANNEL_READ(isOffAtFirst = true),

    /** From the Inbox tab, also what's muted. */
    MARK_ALL_READ(isOffAtFirst = true),
    MARK_COMBINED_FEED_READ(isOffAtFirst = true),
    RESOLVE_TOPIC(isOffAtFirst = true),

    /** One that you can subscribe to again. */
    LEAVE_CHANNEL(isOffAtFirst = true),
    LEAVE_CHANNEL_FOR_GOOD(isOffAtFirst = false),
    MUTE_PERSON(isOffAtFirst = true),
    MENTION_CHANNEL(isOffAtFirst = false),
    MENTION_TOPIC(isOffAtFirst = false),
    CANCEL_EDIT(isOffAtFirst = false),
    DELETE_MESSAGE(isOffAtFirst = false),
    DELETE_SCHEDULED_MESSAGE(isOffAtFirst = false),
    DELETE_REMINDER(isOffAtFirst = true),

    /** Those that were selected, or a single one. */
    DELETE_DRAFTS(isOffAtFirst = false),
    DELETE_ALL_DRAFTS(isOffAtFirst = false),
    DELETE_SNIPPET(isOffAtFirst = false),
    CLEAR_RECENT_SEARCHES(isOffAtFirst = true),
    LOG_OUT(isOffAtFirst = false),
    RESET_SAVED_DATA(isOffAtFirst = false),
    DELETE_CRASH_REPORT(isOffAtFirst = false),
    DELETE_ALL_CRASH_REPORTS(isOffAtFirst = false),
}

/** The questions that were turned off. Kept on this phone, whichever account you use. */
@Singleton
class QuestionsOff @Inject constructor(@ApplicationContext context: Context, @AppScope private val scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("questions") }

    private val _all = MutableStateFlow<Set<Question>?>(null)

    /** Null for a moment at startup. */
    val all: StateFlow<Set<Question>?> = _all.asStateFlow()

    private val loading = scope.launch {
        _all.value = try {
            val names = store.data.first()[OFF].orEmpty()
            Question.entries.filterTo(mutableSetOf()) { it.name in names }
        } catch (_: IOException) {
            emptySet()
        }
    }

    fun turnOff(question: Question) = change { it + question }

    fun askAllAgain() = change { emptySet() }

    /** Counts at once and is saved in the background. */
    private fun change(change: (Set<Question>) -> Set<Question>) {
        scope.launch {
            loading.join()
            val off = change(_all.value.orEmpty())
            _all.value = off
            store.edit { saved -> saved[OFF] = off.mapTo(mutableSetOf()) { it.name } }
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun questionsOff(): QuestionsOff
    }

    companion object {
        private val OFF = stringSetPreferencesKey("off")

        fun get(context: Context): QuestionsOff =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).questionsOff()
    }
}

@HiltViewModel
class QuestionsViewModel @Inject constructor(private val questions: QuestionsOff) : ViewModel() {
    val off = questions.all

    fun askAllAgain() = questions.askAllAgain()
}

/**
 * A [ConfirmDialog] with "Don't ask again". Once that was ticked and confirmed, this shows nothing and calls [onConfirm] at
 * once. So it's shown the same way whether the question is off or not, and goes away with [onConfirm] and [onDismiss], or
 * once what [isBusy] waits for is done.
 */
@Composable
fun QuestionDialog(
    question: Question,
    title: String,
    action: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isDestructive: Boolean = false,
    isBusy: Boolean = false,
    /** What was confirmed didn't work, which [text] says. It shows then even if the question is off. */
    hasFailed: Boolean = false,
    text: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val context = LocalContext.current
    val questions = remember(context) { QuestionsOff.get(context) }
    val off by questions.all.collectAsStateWithLifecycle()
    // As it was when this opened, so that confirming doesn't count twice.
    val isOff = remember(question, off != null) { off?.contains(question) } ?: return
    if (isOff) {
        LaunchedEffect(question) { if (!hasFailed) onConfirm() }
        if (!hasFailed) return
    }
    var isTicked by rememberSaveable(question) { mutableStateOf(isOff || question.isOffAtFirst) }
    ConfirmDialog(
        title,
        action,
        onConfirm = {
            if (isTicked) questions.turnOff(question)
            onConfirm()
        },
        onDismiss,
        isDestructive,
        isBusy,
        below = {
            Row(
                Modifier.fillMaxWidth().toggleable(isTicked, enabled = !isBusy, role = Role.Checkbox) { isTicked = it }
                    .heightIn(min = 48.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Checkbox(isTicked, onCheckedChange = null, enabled = !isBusy)
                Text(stringResource(R.string.question_off))
            }
        },
        text = text,
    )
}
