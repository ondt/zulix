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
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.R
import dev.ondt.zulix.data.ChoiceFile
import dev.ondt.zulix.data.ChoiceStores
import kotlinx.coroutines.flow.StateFlow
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

    /** From holding the button over the messages of a topic or direct conversation, which goes to the newest one too. */
    MARK_CONVERSATION_READ_ON_HOLD(isOffAtFirst = true),

    /** From the unread count of a whole channel, in any list, and from below its feed. */
    MARK_CHANNEL_READ(isOffAtFirst = true),

    /** From the sheet of a folder of channels. */
    MARK_FOLDER_READ(isOffAtFirst = true),

    /** From the Inbox tab, also what's muted. */
    MARK_ALL_READ(isOffAtFirst = true),
    MARK_MUTED_READ(isOffAtFirst = true),
    MARK_NOT_FOLLOWED_READ(isOffAtFirst = true),
    MARK_COMBINED_FEED_READ(isOffAtFirst = true),

    /** From the feed of all direct messages. */
    MARK_DIRECT_MESSAGES_READ(isOffAtFirst = true),

    /** From a message on, in a feed that mixes conversations. */
    MARK_UNREAD(isOffAtFirst = true),
    RESOLVE_TOPIC(isOffAtFirst = true),
    UNSTAR_TOPIC(isOffAtFirst = false),
    UNSTAR_ALL(isOffAtFirst = false),

    /** One that you can subscribe to again. */
    LEAVE_CHANNEL(isOffAtFirst = true),
    LEAVE_CHANNEL_FOR_GOOD(isOffAtFirst = false),

    /** One that you can join again. */
    LEAVE_GROUP(isOffAtFirst = true),
    LEAVE_GROUP_FOR_GOOD(isOffAtFirst = false),

    /** Someone else, or a bot of yours, from a channel. */
    UNSUBSCRIBE_PERSON(isOffAtFirst = true),

    /** The same where they may not get back in by themselves. */
    UNSUBSCRIBE_PERSON_FOR_GOOD(isOffAtFirst = false),
    REMOVE_FROM_GROUP(isOffAtFirst = true),
    REMOVE_SUBGROUP(isOffAtFirst = true),

    /** One that you're in already through another group. */
    JOIN_GROUP_DIRECTLY(isOffAtFirst = true),

    /** Taking a permission from a group. */
    REMOVE_GROUP_PERMISSION(isOffAtFirst = true),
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

    /** Leaving the form for a new channel with something in it. */
    DISCARD_CHANNEL(isOffAtFirst = false),

    /** Leaving a channel's settings with changes that aren't saved. */
    DISCARD_CHANNEL_SETTINGS(isOffAtFirst = false),

    /** Leaving the form for a new group with something in it. */
    DISCARD_GROUP(isOffAtFirst = false),

    /** Leaving a group's settings with changes that aren't saved. */
    DISCARD_GROUP_SETTINGS(isOffAtFirst = false),
    DEACTIVATE_GROUP(isOffAtFirst = false),
    DEACTIVATE_EMOJI(isOffAtFirst = false),

    /** Giving a custom emoji the name of a standard one, for everyone. */
    OVERRIDE_EMOJI(isOffAtFirst = false),

    /** Leaving the form for a new emoji with something in it. */
    DISCARD_EMOJI(isOffAtFirst = false),

    /** Making a private channel public, with all its messages. */
    OPEN_PRIVATE_CHANNEL(isOffAtFirst = false),
    ARCHIVE_CHANNEL(isOffAtFirst = false),
    UNARCHIVE_CHANNEL(isOffAtFirst = false),

    /** Creating a channel for many people. */
    SUBSCRIBE_MANY(isOffAtFirst = false),

    /** Leaving the form for inviting people with something in it. */
    DISCARD_INVITATION(isOffAtFirst = false),
    SEND_INVITATION_AGAIN(isOffAtFirst = true),
    REVOKE_INVITATION(isOffAtFirst = false),
    REVOKE_INVITE_LINK(isOffAtFirst = false),

    /** Turning off the last thing that notifies of direct messages and mentions. */
    SILENCE_DIRECT(isOffAtFirst = false),
    RESET_CHANNEL_NOTIFICATIONS(isOffAtFirst = true),
    REMOVE_PICTURE(isOffAtFirst = false),
    DELETE_UPLOAD(isOffAtFirst = false),
    RENEW_API_KEY(isOffAtFirst = false),
    RENEW_BOT_KEY(isOffAtFirst = false),
    DEACTIVATE_BOT(isOffAtFirst = false),
    REACTIVATE_BOT(isOffAtFirst = true),
    RESET_SAVED_DATA(isOffAtFirst = false),
    DELETE_CRASH_REPORT(isOffAtFirst = false),
    DELETE_ALL_CRASH_REPORTS(isOffAtFirst = false),
}

/** The questions that were turned off. Kept on this phone, whichever account you use. */
@Singleton
class QuestionsOff @Inject constructor(stores: ChoiceStores) {
    private val store = stores[ChoiceFile.QUESTIONS_OFF]

    /** Null for a moment at startup. */
    val all: StateFlow<Set<Question>?> = store.stateOnceRead { saved ->
        val names = saved[OFF].orEmpty()
        Question.entries.filterTo(mutableSetOf()) { it.name in names }
    }

    fun turnOff(question: Question) = store.change { it[OFF] = it[OFF].orEmpty() + question.name }

    fun askAllAgain() = store.change { it.remove(OFF) }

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
    /** Those that the [title] names, as in [TextWithNames]. */
    titleNames: List<NameInText> = emptyList(),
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
        titleNames = titleNames,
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
