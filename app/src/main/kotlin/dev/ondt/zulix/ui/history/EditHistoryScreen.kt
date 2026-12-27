package dev.ondt.zulix.ui.history

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.ondt.zulix.R
import dev.ondt.zulix.core.content.Inline
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.EditHistoryVisibility
import dev.ondt.zulix.core.model.Message
import dev.ondt.zulix.core.session.MessageVersion
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.messageVersions
import dev.ondt.zulix.data.ShownLogin
import dev.ondt.zulix.ui.Screen
import dev.ondt.zulix.ui.Times
import dev.ondt.zulix.ui.components.NAME
import dev.ondt.zulix.ui.components.NameInText
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.components.ServerContent
import dev.ondt.zulix.ui.components.ServerContentView
import dev.ondt.zulix.ui.components.TextWithNames
import dev.ondt.zulix.ui.components.appendSymbol
import dev.ondt.zulix.ui.components.behindGestureBar
import dev.ondt.zulix.ui.components.bottomBehind
import dev.ondt.zulix.ui.components.channelSymbols
import dev.ondt.zulix.ui.components.personInText
import dev.ondt.zulix.ui.components.rowDetailsColor
import dev.ondt.zulix.ui.components.withTopicCheck
import dev.ondt.zulix.ui.content.InterelementSpace
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.content.MessageContentView
import dev.ondt.zulix.ui.content.changedText
import dev.ondt.zulix.ui.feed.topicBar
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.opensHeld
import dev.ondt.zulix.ui.person.sheet
import dev.ondt.zulix.ui.theme.MessageFont
import dev.ondt.zulix.ui.theme.ZulixTheme
import dev.ondt.zulix.ui.theme.messageTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Message.editHistory() = Screen.EditHistory(id, conversation, isEdited, isMoved)

/** What the label by a message and its menu call its history (message_edit_notice_tooltip.hbs). */
@StringRes
fun editHistoryAction(message: Message, realm: RealmState): Int = when {
    realm.showsMovesOnly || !message.isEdited -> R.string.action_move_history
    message.isMoved -> R.string.action_edit_and_move_history
    else -> R.string.action_edit_history
}

private val RealmState.showsMovesOnly get() = messageRules.editHistory == EditHistoryVisibility.MOVES

@HiltViewModel(assistedFactory = EditHistoryViewModel.Factory::class)
class EditHistoryViewModel @AssistedInject constructor(@Assisted private val screen: Screen.EditHistory, shown: ShownLogin) :
    ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(screen: Screen.EditHistory): EditHistoryViewModel
    }

    private val session = shown.get().session
    val realm: StateFlow<RealmState?> = session.state

    /** Whether the message was edited and whether it was moved, as of now. */
    var isEdited by mutableStateOf(screen.isEdited)
        private set
    var isMoved by mutableStateOf(screen.isMoved)
        private set

    private var conversation = screen.conversation

    /** Newest first. */
    val versions = ServerContent(viewModelScope, session.status) {
        val movesOnly = session.state.filterNotNull().first().showsMovesOnly
        val history = session.api.messageHistory(screen.messageId)
        val channelId = (conversation as? Conversation.Topic)?.channelId
        withContext(Dispatchers.Default) { messageVersions(history, channelId, movesOnly).reversed() }
    }

    init {
        // Like the web app, an open history follows further edits and moves (message_events.ts update_messages).
        viewModelScope.launch {
            var last = session.store.message(screen.messageId)?.let { it.editedAt to it.movedAt }
            session.store.changes.collect { change ->
                // Also when it went somewhere you can't read it.
                if (screen.messageId in change.deleted) return@collect versions.startOver()
                if (screen.messageId !in change.updated) return@collect
                val message = session.store.message(screen.messageId) ?: return@collect
                val now = message.editedAt to message.movedAt
                if (now == last && message.conversation == conversation) return@collect
                last = now
                conversation = message.conversation
                isEdited = message.editedAt != null
                isMoved = message.movedAt != null
                versions.load()
            }
        }
    }
}

/**
 * The edits and moves of a message, the newest first, with what each one changed marked, as the web
 * app's message_edit_history.ts shows them. The web app starts with the oldest.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditHistoryScreen(
    screen: Screen.EditHistory,
    onBack: () -> Unit,
    viewModel: EditHistoryViewModel = hiltViewModel<EditHistoryViewModel, EditHistoryViewModel.Factory> { it.create(screen) },
) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value
    Scaffold(
        topBar = {
            val title = when {
                realm?.showsMovesOnly == true || !viewModel.isEdited -> R.string.move_history
                viewModel.isMoved -> R.string.edit_and_move_history
                else -> R.string.edit_history
            }
            PageTopBar(stringResource(title), onBack)
        },
        containerColor = ZulixTheme.colors.feedBackground,
    ) { padding ->
        val history = viewModel.versions
        val bars = padding.behindGestureBar()
        ServerContentView(
            history,
            (if (history.value == null) padding else bars).let { Modifier.padding(it).consumeWindowInsets(it) }.fillMaxSize(),
            failure = stringResource(R.string.edit_history_failed),
        ) { versions ->
            if (realm == null) return@ServerContentView
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = VersionGap, bottom = padding.bottomBehind(bars) + VersionGap),
                verticalArrangement = Arrangement.spacedBy(VersionGap),
            ) {
                // From the oldest, so that what's on screen stays as newer ones come in above it.
                items(versions.size, key = { versions.size - it }) { Version(versions[it], realm) }
            }
        }
    }
}

private val VersionGap = 10.dp
private val SidePadding = 12.dp

/** Who did what and when, on a bar like the one over a conversation's messages, and the message after it. */
@Composable
private fun Version(version: MessageVersion, realm: RealmState) = Column(Modifier.fillMaxWidth()) {
    val colors = ZulixTheme.colors
    VersionHeader(
        version,
        realm,
        Modifier.topicBar().opensHeld(realm.users[version.userId]?.sheet()),
    )
    CompositionLocalProvider(LocalTextStyle provides MessageFont.ROBOTO.text.copy(color = MaterialTheme.colorScheme.onSurface)) {
        Column(
            Modifier.fillMaxWidth()
                .background(colors.messageBackground)
                .padding(horizontal = SidePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(InterelementSpace),
        ) {
            val unknown = stringResource(R.string.unknown_channel)
            version.channel?.let { move ->
                Place(R.string.edit_history_channel, move, channelOf = realm::channel) { realm.channel(it)?.name ?: unknown }
            }
            version.topic?.let { move ->
                Place(R.string.edit_history_topic, move, isItalic = String::isEmpty, topicOf = { it }, name = realm::topicName)
            }
            version.content?.let {
                CompositionLocalProvider(LocalTextStyle provides messageTextStyle.copy(color = MaterialTheme.colorScheme.onSurface)) {
                    MessageContentView(it.content)
                }
            }
        }
    }
}

@Composable
private fun VersionHeader(version: MessageVersion, realm: RealmState, modifier: Modifier) {
    val by = when (version.kind) {
        MessageVersion.Kind.POSTED -> R.string.posted_by
        MessageVersion.Kind.EDITED -> R.string.edited_by
        MessageVersion.Kind.MOVED -> R.string.moved_by
    }
    val person = version.userId?.takeIf(realm.users::containsKey)?.let { personInText(it, realm) }
        ?: NameInText(AnnotatedString(stringResource(R.string.widget_unknown_user)))
    val title = stringResource(by, person.text)
    val time = Times.dateAndTime(version.at, LocalContentEnvironment.current.use24HourTime)
    // The marks' colors say nothing to a screen reader.
    val inserted = version.content?.inserted.orEmpty().takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.edit_history_added, it.joinToString()) }
    val deleted = version.content?.deleted.orEmpty().takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.edit_history_removed, it.joinToString()) }
    val description = listOfNotNull("$title, $time", inserted, deleted).joinToString(". ")
    // The time goes below the name where they don't fit beside each other.
    FlowRow(
        modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = SidePadding, vertical = 6.dp).clearAndSetSemantics {
            contentDescription = description
            heading()
        },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        TextWithNames(
            AnnotatedString(stringResource(by, NAME)),
            listOf(person),
            Modifier.padding(end = 8.dp),
            color = ZulixTheme.colors.textStrong,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        )
        Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** "Topic: new old", the old one struck through. */
@Composable
private fun <T> Place(
    @StringRes label: Int,
    move: MessageVersion.Move<T>,
    isItalic: (T) -> Boolean = { false },
    topicOf: (T) -> String? = { null },
    channelOf: (T) -> Channel? = { null },
    name: (T) -> String,
) {
    val colors = ZulixTheme.colors
    val from = move.from
    fun marked(place: T, change: Inline.Style) =
        changedText(name(place), change, colors, SpanStyle(fontStyle = if (isItalic(place)) FontStyle.Italic else null)).withTopicCheck(
            topicOf(place),
        )
    val labelText = stringResource(label)
    val archived = " " + stringResource(R.string.archived_mark)
    val archivedStyle = SpanStyle(rowDetailsColor)
    fun mark(place: T) = if (channelOf(place)?.isArchived == true) archived else ""
    val spoken = if (from == null) {
        stringResource(R.string.edit_history_place, labelText, name(move.to) + mark(move.to))
    } else {
        stringResource(R.string.edit_history_place_from, labelText, name(move.to) + mark(move.to), name(from) + mark(from))
    }
    Text(
        buildAnnotatedString {
            append("$labelText: ")
            // The symbol and the mark are outside the colors, which are the names'.
            channelOf(move.to)?.let(::appendSymbol)
            append(marked(move.to, Inline.Style.INSERTED))
            withStyle(archivedStyle) { append(mark(move.to)) }
            if (from != null) {
                append(" ")
                channelOf(from)?.let(::appendSymbol)
                append(marked(from, Inline.Style.DELETED))
                withStyle(archivedStyle) { append(mark(from)) }
            }
        },
        Modifier.opensHeld(channelOf(move.to)?.let { HasSheet.InChannel(it.id) }).clearAndSetSemantics { contentDescription = spoken },
        inlineContent = channelSymbols(listOfNotNull(move.to, from).mapNotNull(channelOf)),
    )
}
