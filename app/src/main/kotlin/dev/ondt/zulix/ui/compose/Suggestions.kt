package dev.ondt.zulix.ui.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import dev.ondt.zulix.core.model.Channel
import dev.ondt.zulix.core.model.Conversation
import dev.ondt.zulix.core.model.CustomEmoji
import dev.ondt.zulix.core.model.Emoji
import dev.ondt.zulix.core.model.EmojiCategory
import dev.ondt.zulix.core.model.EmojiSection
import dev.ondt.zulix.core.model.allChoices
import dev.ondt.zulix.core.session.RealmState
import dev.ondt.zulix.core.session.ZulipSession
import dev.ondt.zulix.core.store.ShownTopics
import dev.ondt.zulix.ui.components.AppIcon
import dev.ondt.zulix.ui.components.BackBeforeKeyboard
import dev.ondt.zulix.ui.components.ChannelIcon
import dev.ondt.zulix.ui.components.ChannelName
import dev.ondt.zulix.ui.components.EnterMark
import dev.ondt.zulix.ui.components.FoundList
import dev.ondt.zulix.ui.components.GroupRow
import dev.ondt.zulix.ui.components.PathText
import dev.ondt.zulix.ui.components.PeopleCount
import dev.ondt.zulix.ui.components.PersonName
import dev.ondt.zulix.ui.components.UserPicture
import dev.ondt.zulix.ui.components.WithPresence
import dev.ondt.zulix.ui.components.groupRowColor
import dev.ondt.zulix.ui.components.isPlainEnter
import dev.ondt.zulix.ui.components.shownVisibility
import dev.ondt.zulix.ui.components.topicNameText
import dev.ondt.zulix.ui.content.ContentDirectory
import dev.ondt.zulix.ui.content.LocalContentEnvironment
import dev.ondt.zulix.ui.feed.EmojiView
import dev.ondt.zulix.ui.home.nameStyle
import dev.ondt.zulix.ui.newconversation.lastUse
import dev.ondt.zulix.ui.person.HasSheet
import dev.ondt.zulix.ui.person.rememberHold
import dev.ondt.zulix.ui.person.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/**
 * As [SuggestionData.emojiNames], from what the session has without fetching anything. That's at least each one that the
 * app writes as its name.
 */
internal fun ZulipSession.emojiNames(): Map<String, Emoji> =
    mapOf(Emoji.asteriskKey.name to Emoji.asteriskKey) + lastPickerEmoji.orEmpty().standardByName() + state.value?.customByName().orEmpty()

private fun List<EmojiSection>.standardByName(): Map<String, Emoji> =
    allChoices().filter { it.emoji.type != Emoji.CUSTOM }.flatMap { choice ->
        choice.names.map { it to Emoji(choice.emoji.type, choice.emoji.code, it) }
    }.toMap()

private fun RealmState.customByName(): Map<String, Emoji> =
    customEmoji.values.filter { it.isActive }.associate { it.name to Emoji(Emoji.CUSTOM, it.id, it.name) }

/**
 * What suggestions need from the server or the saved messages, fetched once they do. A view model holds it.
 * [recentSenders] are those who wrote in the conversation, the last first.
 */
@Stable
class SuggestionData(
    private val session: ZulipSession,
    /** Where the message goes at the moment. */
    private val conversation: () -> Conversation?,
    private val isEditing: () -> Boolean,
    private val scope: CoroutineScope,
    private val recentSenders: () -> List<Int>,
) {
    internal val presence = session.presence
    private val subscribers = mutableStateMapOf<Int, Set<Int>>()
    private val topics = mutableStateMapOf<Int, ShownTopics>()
    private var sections by mutableStateOf<List<EmojiSection>?>(session.lastPickerEmoji)
    private val fetched = HashSet<Any>()

    /** The custom emoji as they were when [sections] were last asked for. */
    private var listedCustom: Map<String, CustomEmoji>? = null

    /** The standard emoji by all their names. */
    private val standardEmoji by derivedStateOf { sections.orEmpty().standardByName() }

    internal val hasEmoji get() = sections != null

    /** What the server takes for an emoji, by its name. Your organization's come before others with the same name. */
    internal fun emojiNames(realm: RealmState): Map<String, Emoji> = standardEmoji + realm.customByName()

    /** Fetches the names of standard emoji if they aren't there yet, and lists all again once the custom ones have changed. */
    internal fun loadEmoji() {
        val custom = session.state.value?.customEmoji
        if (custom !== listedCustom) fetched -= EMOJI
        listedCustom = custom
        fetch(EMOJI) { sections = session.emojiSections() }
    }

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
                    session.shownTopics(channel.id).collect { topics[channel.id] = it }
                }
            }
            fetch("topics ${channel.id}") { session.refreshTopicList(channel.id) }
        }

        Query.Kind.EMOJI -> loadEmoji()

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
            isNew = !isEditing(),
            recentSenders = if (isMention) recentSenders() else emptyList(),
            subscribers = (conversation as? Conversation.Topic)?.let { subscribers[it.channelId] }.orEmpty(),
            topics = topics.toMap()::get,
            emoji = emoji.allChoices(),
            channelUse = { it.lastUse(session.store.newest.value.orEmpty(), session.store.senders.value).channels },
            frequentEmoji = emoji.find { it.category == EmojiCategory.FREQUENT }?.choices.orEmpty().mapTo(LinkedHashSet()) { it.emoji },
            groupName = directory::groupName,
        )
    }

    private companion object {
        const val EMOJI = "emoji"
    }
}

/** What there is to suggest for [query], and which of it Enter takes. */
internal class Suggested(val query: Query, val list: List<Suggestion>, val mark: EnterMark)

/** Where in a text the colons are that the emoji picker was closed for. They stay text, and don't open it again. */
internal class ClosedColons {
    private var places = emptySet<Int>()

    /** What they are in. */
    private var text = ""

    fun add(place: Int, now: CharSequence) {
        follow(now)
        text = now.toString()
        places += place
    }

    fun has(place: Int, now: CharSequence): Boolean {
        follow(now)
        return place in places
    }

    fun clear() {
        places = emptySet()
    }

    /** Moves them with what was written before them, and forgets those that were deleted. */
    fun follow(now: CharSequence) {
        if (places.isEmpty() || now.contentEquals(text)) return
        val new = now.toString()
        val start = text.commonPrefixWith(new).length
        val end = text.substring(start).commonSuffixWith(new.substring(start)).length
        places = places.mapNotNullTo(HashSet()) { place ->
            when {
                place < start -> place
                place >= text.length - end -> place + new.length - text.length
                else -> null
            }
        }
        text = new
    }
}

/** The suggestions for what's being typed in a [message]. */
@Stable
internal class Suggesting(
    private val message: MessageText,
    private val state: MessageBoxState,
    /** Asked when emoji are about to show: whether the picker has room for them, which opens then. Otherwise they are a list. */
    private val opensPicker: () -> Boolean,
) {
    private val text get() = message.field

    /** Null while there are none. */
    var shown by mutableStateOf<Suggested?>(null)
        private set

    /** What's [shown], if the emoji picker has it. Changes only when that opens and closes. */
    var inPicker by mutableStateOf<TypedEmoji?>(null)
        private set

    /** What they were closed for. */
    private var closedFor: Query? = null

    /** What finds them. */
    private var find: ((Query) -> List<Suggestion>)? = null

    /** Nothing opens by itself for a text that came as it is, such as a draft. */
    private fun query(): Query? = text.selection.takeIf { it.collapsed && (message.isTouched || state.asksToGoOn) }
        ?.let { findQuery(text.text, it.start, state.asksToGoOn) }

    /** The query to replace with an emoji from the picker. */
    fun emojiQuery(): Query? = query()?.takeIf { it.kind == Query.Kind.EMOJI && !isClosed(it) }

    /** Until more is typed, or for emoji until another colon is. */
    fun close() {
        closedFor = query()
        closedFor?.let { if (it.kind == Query.Kind.EMOJI) message.closedColons.add(it.start, text.text) }
        state.asksToGoOn = false
        show(null)
    }

    /** Shows the emoji that are a list so far in the picker, which has room now. Returns whether there were any. */
    fun moveToPicker(): Boolean {
        val shown = shown?.takeIf { it.query.kind == Query.Kind.EMOJI } ?: return false
        inPicker = TypedEmoji(shown)
        return true
    }

    private fun isClosed(query: Query): Boolean =
        query == closedFor || (query.kind == Query.Kind.EMOJI && message.closedColons.has(query.start, text.text))

    private fun show(new: Suggested?) {
        val hadEmoji = shown?.query?.kind == Query.Kind.EMOJI
        shown = new
        if (new?.query?.kind != Query.Kind.EMOJI) {
            inPicker = null
        } else if (!hadEmoji) {
            inPicker = if (opensPicker()) TypedEmoji(new) else null
        } else {
            inPicker?.now = new
        }
    }

    suspend fun follow(realm: () -> RealmState, data: SuggestionData, directory: () -> ContentDirectory) {
        find = { realm().suggest(it, data.source(it.kind, directory())) }
        snapshotFlow {
            message.closedColons.follow(text.text)
            query()?.let { Triple(it, realm(), data.source(it.kind, directory())) }
        }.collectLatest { current ->
            if (current?.first != closedFor) closedFor = null
            if (current == null || isClosed(current.first)) {
                state.asksToGoOn = false
                show(null)
                return@collectLatest
            }
            val (query, now, source) = current
            data.prepare(query, now)
            // An emoticon typed in one go doesn't make the picker start to open.
            if (query.kind == Query.Kind.EMOJI && query.text.isEmpty() && shown == null) delay(EMOTICON_TAKES)
            // There may be thousands of people.
            val list = withContext(Dispatchers.Default) { now.suggest(query, source) }
            // Otherwise it's from before the last letter, and those for that come next.
            if (query() == query && !isClosed(query)) show(suggested(query, list))
        }
    }

    private fun suggested(query: Query, list: List<Suggestion>): Suggested? {
        val best = list.firstOrNull() ?: return null
        val before = shown?.takeIf { it.query == query }
            ?: return Suggested(query, list, EnterMark(if (isMissing(text.text, query, best)) 0 else EnterMark.NONE))
        // Now that more is known, the rest comes after them: the one about to be picked stays where it is.
        val kept = before.list.filter(list.toSet()::contains)
        return Suggested(query, kept + (list - kept.toSet()), if (before.mark.index < list.size) before.mark else EnterMark())
    }

    /** Whether [event] of a real keyboard was for them, or for the language of a code block. [onEnter] returns whether Enter was. */
    fun takeKey(event: KeyEvent, isAboveField: Boolean, onEnter: () -> Boolean): Boolean {
        val shown = shown
        if (shown != null && event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
            close()
            return true
        }
        // With nothing typed, the picker has all emoji instead of the list.
        val hasRows = inPicker == null || shown?.query?.text?.isNotBlank() == true
        if (hasRows && shown?.mark?.takeKey(event, shown.list.size, isAboveField, onEnter) == true) return true
        return event.isPlainEnter && isAtLanguage && onEnter()
    }

    /** Whether the cursor is where a code block's language goes. */
    val isAtLanguage: Boolean get() = query()?.kind == Query.Kind.LANGUAGE

    /** The one that Enter takes, for what's typed now: the last letter may be newer than what's [shown]. */
    fun marked(): Pair<Query, Suggestion>? {
        val shown = shown ?: return null
        val query = query() ?: return null
        if (isClosed(query)) return null
        val now = if (query == shown.query) shown else find?.let { suggested(query, it(query)) }
        return now?.list?.getOrNull(now.mark.index)?.let { query to it }
    }
}

/** From a colon to what makes it an emoticon, for someone who types fast. */
private val EMOTICON_TAKES = 200.milliseconds

/**
 * Whether Enter takes [best] for the [query] in [text]. It's for the message in a new code block, which can do without a
 * language, and where all of it is typed already. After a link to a channel it takes that as it is, with a space after it.
 */
internal fun isMissing(text: CharSequence, query: Query, best: Suggestion): Boolean {
    val typed = text.substring(query.start, query.end)
    return when (best) {
        is Suggestion.Language -> query.text.isNotBlank() && (typed != best.insertion.trimEnd() || best.closing.isNotEmpty())
        is Suggestion.AnEmoji -> query.text.isNotBlank() && typed != best.insertion.trimEnd()
        Suggestion.Time -> !typed.endsWith('>')
        is Suggestion.Do -> typed != best.insertion.trimEnd()
        else -> true
    }
}

@Composable
internal fun rememberSuggesting(
    message: MessageText,
    state: MessageBoxState,
    realm: RealmState,
    data: SuggestionData,
    opensPicker: () -> Boolean,
): Suggesting {
    val latestOpensPicker by rememberUpdatedState(opensPicker)
    val suggesting = remember(message, state) { Suggesting(message, state) { latestOpensPicker() } }
    val latestRealm by rememberUpdatedState(realm)
    val directory by rememberUpdatedState(LocalContentEnvironment.current.directory)
    LaunchedEffect(suggesting, data) { suggesting.follow({ latestRealm }, data) { directory } }
    return suggesting
}

/** What reads [Suggesting.shown] is composed again with each letter, so it's apart from the message box. */
@Composable
internal fun CloseBeforeKeyboard(suggesting: Suggesting) {
    if (suggesting.shown != null) BackBeforeKeyboard(suggesting::close)
}

/** The suggestions with the best one right at the text: above it, or below it where that takes the whole page. */
@Composable
internal fun SuggestionList(
    suggested: Suggested,
    realm: RealmState,
    data: SuggestionData,
    isAboveField: Boolean,
    onPick: (Suggestion) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier) {
    val (query, list) = suggested.query to suggested.list
    val note = when {
        query.kind == Query.Kind.SILENT_MENTION -> R.string.suggest_silent

        // The list doesn't have them all.
        query.kind == Query.Kind.LANGUAGE && query.text.isBlank() -> R.string.suggest_type_language

        else -> null
    }
    if (note != null && isAboveField) ListNote(note, Modifier.padding(bottom = 8.dp))
    FoundList(
        list,
        query.text,
        suggested.mark,
        pluralStringResource(R.plurals.suggestion_count, list.size, list.size),
        isAboveField,
        Modifier.weight(1f, fill = false),
    ) { suggestion, takesEnter -> SuggestionRow(suggestion, query.text, realm, data, takesEnter) { onPick(suggestion) } }
    if (note != null && !isAboveField) ListNote(note, Modifier.padding(top = 8.dp))
}

@Composable
private fun ListNote(@StringRes text: Int, modifier: Modifier) = Text(
    stringResource(text),
    modifier.padding(start = 8.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun SuggestionRow(
    suggestion: Suggestion,
    typed: String,
    realm: RealmState,
    data: SuggestionData,
    takesEnter: Boolean,
    onClick: () -> Unit,
) {
    when (suggestion) {
        is Suggestion.Person -> {
            val user = suggestion.user
            val presence = data.presence.collectAsStateWithLifecycle()
            Item(
                onClick,
                takesEnter,
                held = user.sheet(),
                below = suggestion.detail?.let { { Line(it.marked(typed)) } },
                end = suggestion.pronouns?.let { { Text(it.marked(typed), maxLines = 1, style = MaterialTheme.typography.bodyMedium) } },
                lead = {
                    WithPresence(remember(user) { { presence.value?.of(user) } }, groupRowColor(takesEnter, itemColor())) {
                        UserPicture(user, PictureSize)
                    }
                },
            ) {
                PersonName(user.id, realm, name = user.name.marked(typed))
            }
        }

        is Suggestion.Group -> Item(
            onClick,
            takesEnter,
            icon = R.drawable.ic_symbol_group,
            held = HasSheet.Group(suggestion.group.id),
            below = { PeopleCount(R.plurals.suggest_group, suggestion.size) },
        ) { Line(suggestion.name.marked(typed)) }

        is Suggestion.Everyone -> {
            val about = when {
                suggestion.isDirect -> R.string.suggest_everyone_direct
                suggestion.isTopic -> R.string.suggest_everyone_topic
                else -> R.string.suggest_everyone_channel
            }
            Item(onClick, takesEnter, icon = R.drawable.ic_symbol_campaign, below = { Line(AnnotatedString(stringResource(about))) }) {
                Line(suggestion.word.marked(typed))
            }
        }

        is Suggestion.InChannel -> ChannelItem(suggestion.channel, takesEnter, HasSheet.InChannel(suggestion.channel.id), onClick) {
            ChannelName(suggestion.channel, name = suggestion.channel.name.marked(typed))
        }

        is Suggestion.InTopic -> {
            val (channel, topic) = suggestion
            ChannelItem(
                channel,
                takesEnter,
                when {
                    suggestion.isNew -> null
                    topic == null -> HasSheet.InChannel(channel.id)
                    else -> HasSheet.Talk(Conversation.Topic(channel.id, topic))
                },
                onClick,
                end = if (suggestion.isNew) ({ Note(stringResource(R.string.suggest_new)) }) else null,
            ) {
                if (topic == null) {
                    // The channel itself, as in the list of channels.
                    ChannelName(channel)
                } else {
                    val name = topicNameText(topic, realm)
                    val conversation = Conversation.Topic(channel.id, topic)
                    PathText(
                        channel,
                        if (topic.isEmpty()) name else name.marked(typed),
                        maxLines = 1,
                        endStyle = conversation.nameStyle,
                        // Leaves room for the topic.
                        maxChannelWidth = 130.dp,
                        hasSymbol = false,
                        state = if (suggestion.isNew) null else shownVisibility(conversation, realm),
                    )
                }
            }
        }

        is Suggestion.AnEmoji -> EmojiRow(suggestion.emoji, typed, realm, takesEnter, onClick = onClick)

        is Suggestion.Do -> {
            val (icon, about) = when (suggestion.command) {
                Command.ME -> R.drawable.ic_symbol_waving_hand to R.string.suggest_me
                Command.POLL -> R.drawable.ic_symbol_bar_chart to R.string.suggest_poll
                Command.TODO -> R.drawable.ic_symbol_checklist to R.string.suggest_todo
                Command.DARK -> R.drawable.ic_symbol_dark_mode to R.string.suggest_dark
                Command.LIGHT -> R.drawable.ic_symbol_light_mode to R.string.suggest_light
                Command.AUTO -> R.drawable.ic_symbol_monitor to R.string.suggest_auto
            }
            Item(onClick, takesEnter, icon = icon, below = { Line(AnnotatedString(stringResource(about))) }) {
                Line(AnnotatedString(suggestion.insertion))
            }
        }

        is Suggestion.Language -> Item(
            onClick,
            takesEnter,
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

        Suggestion.Time -> Item(onClick, takesEnter, icon = R.drawable.ic_symbol_schedule) {
            Line(AnnotatedString(stringResource(R.string.suggest_time)))
        }
    }
}

/** A channel or a topic in it. As in the Channels tab, the symbol has a column of its own and holding it opens a sheet. */
@Composable
private fun ChannelItem(
    channel: Channel,
    takesEnter: Boolean,
    held: HasSheet?,
    onClick: () -> Unit,
    end: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) = Item(onClick, takesEnter, held = held, lead = { Symbol { ChannelIcon(channel, size = 20.dp) } }, end = end, content = content)

/** An emoji with its name, which has [typed] in bold, and spaces for its underscores as in the web app. */
@Composable
internal fun EmojiRow(
    emoji: Emoji,
    typed: String,
    realm: RealmState,
    takesEnter: Boolean,
    container: Color = itemColor(),
    onClick: () -> Unit,
) = Item(onClick, takesEnter, container = container, lead = { EmojiView(emoji, realm, EmojiSize) }) {
    Line(emoji.name.replace('_', ' ').marked(typed.trim().replace('_', ' ')))
}

/** Zulip's name for code without colors. */
private const val PLAIN_TEXT = "text"

@Composable
private fun Item(
    onClick: () -> Unit,
    takesEnter: Boolean,
    @DrawableRes icon: Int? = null,
    below: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
    lead: (@Composable () -> Unit)? = icon?.let { { ItemIcon(it) } },
    container: Color = itemColor(),
    held: HasSheet? = null,
    content: @Composable () -> Unit,
) = GroupRow(
    onClick = onClick,
    hold = rememberHold(held),
    container = container,
    // There's little room between the messages and the keyboard.
    contentPadding = ItemPadding,
    takesEnter = takesEnter,
    lead = lead,
    below = below,
    end = end,
    content = content,
)

/** As wide as a picture, so that what's beside it is in line with the rows that have one. */
@Composable
private fun Symbol(icon: @Composable () -> Unit) = Box(Modifier.width(PictureSize), Alignment.Center) { icon() }

@Composable
private fun ItemIcon(@DrawableRes icon: Int) = Symbol { AppIcon(icon) }

@Composable
private fun itemColor() = MaterialTheme.colorScheme.surfaceContainerHighest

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
