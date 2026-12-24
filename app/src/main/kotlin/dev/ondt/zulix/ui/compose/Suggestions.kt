package dev.ondt.zulix.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.core.api.ZulipException
import dev.ondt.zulix.core.compose.SPOILER
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.User
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.ui.absoluteUrl
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.Avatar
import dev.ondt.zulix.ui.components.ChannelSquare
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PresenceDot
import dev.ondt.zulix.ui.components.pillFieldColor
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.feed.StatusEmojiView
import dev.ondt.zulix.ui.feed.statusEmojiOf
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * What suggestions need from the server or the saved messages, fetched once they do. A view model holds it.
 * [recentSenders] are those who wrote in the conversation, the last first.
 */
@Stable
class SuggestionData(
    private val session: ZulipSession,
    /** Where the message goes at the moment. */
    private val conversation: () -> Conversation?,
    private val scope: CoroutineScope,
    private val recentSenders: () -> List<Int>,
) {
    internal val presence = session.presence
    private val subscribers = mutableStateMapOf<Int, Set<Int>>()
    private val topics = mutableStateMapOf<Int, List<String>>()
    private var sections by mutableStateOf<List<EmojiSection>?>(session.lastEmojiSections)
    private val fetched = HashSet<Any>()

    /** Starts to fetch what [query] needs and isn't there yet. */
    internal fun prepare(query: Query, realm: RealmState) = when (query.kind) {
        Query.Kind.MENTION, Query.Kind.SILENT_MENTION -> {
            (conversation() as? Conversation.Topic)?.let {
                fetch("subscribers ${it.channelId}") { subscribers[it.channelId] = session.api.subscribers(it.channelId).toSet() }
            }
        }

        Query.Kind.TOPIC -> realm.topicChannel(query, conversation())?.let { channel ->
            if (fetched.add(channel.id)) {
                scope.launch {
                    session.shownTopics(channel.id).map { shown -> shown.topics.map { it.name } }.flowOn(Dispatchers.Default)
                        .collect { topics[channel.id] = it }
                }
            }
            fetch("topics ${channel.id}") { session.refreshTopicList(channel.id) }
        }

        Query.Kind.EMOJI -> fetch("emoji") { sections = session.emojiSections() }

        Query.Kind.CHANNEL, Query.Kind.COMMAND, Query.Kind.LANGUAGE, Query.Kind.TIME -> Unit
    }

    /** Without an answer it's asked for again the next time, as suggestions work without it. */
    private fun fetch(what: String, request: suspend () -> Unit) {
        if (!fetched.add(what)) return
        scope.launch {
            try {
                request()
            } catch (_: IOException) {
                fetched -= what
            } catch (_: ZulipException) {
                fetched -= what
            }
        }
    }

    internal fun source(kind: Query.Kind, directory: ContentDirectory): SuggestionSource {
        val isMention = kind == Query.Kind.MENTION || kind == Query.Kind.SILENT_MENTION
        val emoji = sections.orEmpty().takeIf { kind == Query.Kind.EMOJI }.orEmpty()
        val conversation = conversation()
        return SuggestionSource(
            conversation,
            recentSenders = if (isMention) recentSenders() else emptyList(),
            subscribers = (conversation as? Conversation.Topic)?.let { subscribers[it.channelId] }.orEmpty(),
            topics = topics.toMap()::get.let { known -> { known(it).orEmpty() } },
            emoji = emoji.allChoices(),
            frequentEmoji = emoji.find { it.category == EmojiCategory.FREQUENT }?.choices.orEmpty().mapTo(HashSet()) { it.emoji },
            groupName = directory::groupName,
        )
    }
}

/** What there is to suggest for [query]. */
internal class Suggested(val query: Query, val list: List<Suggestion>)

/** The suggestions for what's being typed in [text], or null while there are none. */
@Composable
internal fun rememberSuggested(text: TextFieldState, state: MessageBoxState, realm: RealmState, data: SuggestionData): Suggested? {
    var suggested by remember(text) { mutableStateOf<Suggested?>(null) }
    val latestRealm by rememberUpdatedState(realm)
    val directory by rememberUpdatedState(LocalContentEnvironment.current.directory)
    LaunchedEffect(text, data) {
        snapshotFlow {
            val query = text.selection.takeIf { it.collapsed }?.let { findQuery(text.text, it.start, state.asksToGoOn) }
            query?.let { Triple(it, latestRealm, data.source(it.kind, directory)) }
        }.collectLatest { current ->
            if (current == null) {
                state.asksToGoOn = false
                suggested = null
                return@collectLatest
            }
            val (query, now, source) = current
            data.prepare(query, now)
            // There may be thousands of people.
            val list = withContext(Dispatchers.Default) { now.suggest(query, source) }
            suggested = Suggested(query, list).takeIf { list.isNotEmpty() }
        }
    }
    return suggested
}

/** A group of rows above the message box. */
@Composable
internal fun SuggestionList(
    suggested: Suggested,
    realm: RealmState,
    data: SuggestionData,
    onPick: (Suggestion) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier) {
    val count = pluralStringResource(R.plurals.suggestion_count, suggested.list.size, suggested.list.size)
    Column(
        Modifier.weight(1f, fill = false).fillMaxWidth().clip(MaterialTheme.shapes.large).verticalScroll(rememberScrollState())
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = count
            },
        Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        for (suggestion in suggested.list) SuggestionRow(suggestion, suggested.query.text, realm, data) { onPick(suggestion) }
    }
    if (suggested.query.kind == Query.Kind.SILENT_MENTION) {
        Text(
            stringResource(R.string.suggest_silent),
            Modifier.padding(start = 8.dp, top = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SuggestionRow(suggestion: Suggestion, typed: String, realm: RealmState, data: SuggestionData, onClick: () -> Unit) {
    when (suggestion) {
        is Suggestion.Person -> {
            val user = suggestion.user
            val presence = data.presence.collectAsStateWithLifecycle(null)
            Item(
                onClick,
                below = suggestion.detail?.let { { Line(it.marked(typed)) } },
                end = { PresenceDot(remember(user) { { presence.value?.of(user) } }, pillFieldColor(isActive = true)) },
                lead = { Avatar(user.avatarUrl?.let { absoluteUrl(it) }, PictureSize) },
            ) {
                PersonLine(user, typed, realm)
            }
        }

        is Suggestion.Group -> Item(
            onClick,
            icon = R.drawable.ic_symbol_group,
            below = { Line(AnnotatedString(pluralStringResource(R.plurals.suggest_group, suggestion.size, suggestion.size))) },
        ) { Line(suggestion.name.marked(typed)) }

        is Suggestion.Everyone -> {
            val about = when {
                suggestion.isDirect -> R.string.suggest_everyone_direct
                suggestion.isTopic -> R.string.suggest_everyone_topic
                else -> R.string.suggest_everyone_channel
            }
            Item(onClick, icon = R.drawable.ic_symbol_campaign, below = { Line(AnnotatedString(stringResource(about))) }) {
                Line(suggestion.word.marked(typed))
            }
        }

        is Suggestion.InChannel -> {
            val channel = suggestion.channel
            val about = listOfNotNull(
                stringResource(R.string.suggest_archived).takeIf { channel.isArchived },
                channel.description.lineSequence().first().ifBlank { null },
            ).joinToString(" · ")
            Item(
                onClick,
                below = if (about.isEmpty()) null else ({ Line(about.marked(typed)) }),
                lead = { ChannelSquare(channel, PictureSize) },
            ) { Line(channel.name.marked(typed)) }
        }

        is Suggestion.InTopic -> Item(
            onClick,
            icon = R.drawable.ic_symbol_topic,
            end = if (suggestion.isNew) ({ Note(stringResource(R.string.suggest_new)) }) else null,
        ) {
            val topic = suggestion.topic
            val name = topic?.let { topicNameText(it, realm) }?.let { if (topic.isEmpty()) it else it.marked(typed) }
            Line(AnnotatedString(suggestion.channel.name) + if (name == null) AnnotatedString("") else AnnotatedString(" > ") + name)
        }

        is Suggestion.AnEmoji -> EmojiRow(suggestion.emoji, typed, realm, onClick)

        is Suggestion.Do -> {
            val (icon, about) = when (suggestion.command) {
                Command.ME -> R.drawable.ic_symbol_waving_hand to R.string.suggest_me
                Command.POLL -> R.drawable.ic_symbol_bar_chart to R.string.suggest_poll
                Command.TODO -> R.drawable.ic_symbol_checklist to R.string.suggest_todo
            }
            Item(onClick, icon = icon, below = { Line(AnnotatedString(stringResource(about))) }) {
                Line(AnnotatedString(suggestion.insertion))
            }
        }

        is Suggestion.Language -> Item(
            onClick,
            icon = if (suggestion.name == SPOILER) R.drawable.ic_symbol_top_panel_open else R.drawable.ic_symbol_code,
            below = if (suggestion.name ==
                PLAIN_TEXT
            ) {
                ({ Line(AnnotatedString(stringResource(R.string.suggest_no_highlighting))) })
            } else {
                null
            },
            end = if (suggestion.isDefault) ({ Note(stringResource(R.string.suggest_default)) }) else null,
        ) { Line(suggestion.name.marked(typed)) }

        Suggestion.Time -> Item(onClick, icon = R.drawable.ic_symbol_schedule) {
            Line(AnnotatedString(stringResource(R.string.suggest_time)))
        }
    }
}

/** An emoji with its name, which has [typed] in bold. Enter takes one that [takesEnter]. */
@Composable
internal fun EmojiRow(emoji: Emoji, typed: String, realm: RealmState, onClick: () -> Unit, takesEnter: Boolean = false) = Item(
    onClick,
    end = if (takesEnter) {
        { AppIcon(R.drawable.ic_symbol_keyboard_return, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
    } else {
        null
    },
    lead = { EmojiView(emoji, realm, EmojiSize) },
    isMarked = takesEnter,
) { Line(emoji.name.marked(typed.trim().replace(' ', '_'))) }

/** A person's name with [typed] in bold, and as in the web app's typeahead_list_item.hbs, the status emoji, then the bot icon. */
@Composable
internal fun PersonLine(user: User, typed: String, realm: RealmState) = Row(verticalAlignment = Alignment.CenterVertically) {
    val isGuest = realm.guestIndicator && user.isGuest
    val name = user.name.marked(typed)
    Line(if (isGuest) name + AnnotatedString(" " + stringResource(R.string.guest_marker)) else name, Modifier.weight(1f, fill = false))
    realm.statusEmojiOf(user.id)?.let { StatusEmojiView(it) }
    if (user.isBot) AppIcon(R.drawable.ic_bot, Modifier.padding(start = 6.dp), size = 16.dp, tint = ZulixTheme.colors.botIcon)
}

/** Zulip's name for code without colors. */
private const val PLAIN_TEXT = "text"

@Composable
private fun Item(
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    below: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    lead: (@Composable () -> Unit)? = icon?.let { { AppIcon(it) } },
    isMarked: Boolean = false,
    content: @Composable () -> Unit,
) = GroupRow(
    onClick = onClick,
    // The field it belongs to.
    container = if (isMarked) MaterialTheme.colorScheme.secondaryContainer else pillFieldColor(isActive = true),
    color = if (isMarked) MaterialTheme.colorScheme.onSecondaryContainer else Color.Unspecified,
    // There's little room between the messages and the keyboard.
    contentPadding = ItemPadding,
    lead = lead,
    below = below,
    end = end,
    content = content,
)

private val ItemPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)

@Composable
internal fun Line(text: AnnotatedString, modifier: Modifier = Modifier) =
    Text(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.labelMedium)

/** With the first place that has [typed] in bold. */
internal fun String.marked(typed: String) = AnnotatedString(this).marked(typed)

internal fun AnnotatedString.marked(typed: String): AnnotatedString {
    val start = if (typed.isBlank()) -1 else text.indexOf(typed.trim(), ignoreCase = true)
    if (start < 0) return this
    return buildAnnotatedString {
        append(this@marked)
        addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + typed.trim().length)
    }
}

/** Larger than an icon, to tell people apart. */
private val PictureSize = 32.dp
private val EmojiSize = 28.dp
